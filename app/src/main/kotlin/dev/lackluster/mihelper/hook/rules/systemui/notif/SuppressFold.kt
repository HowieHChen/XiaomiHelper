package dev.lackluster.mihelper.hook.rules.systemui.notif

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.Scope
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.hook.utils.w

object SuppressFold : BaseHooker() {
    private const val FOLD_ENTRANCE_TAG = "UNIMPORTANT"

    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.NotifCenter.SUPPRESS_FOLD_NOTIF.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "com.miui.systemui.notification.MiuiBaseNotifUtil".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "shouldSuppressFold"
            }?.hook {
                result(true)
            }
        }
        "com.android.systemui.statusbar.notification.utils.NotificationUtil".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "shouldIgnoreEntry"
            }?.hook {
                result(true)
            }
            resolve().firstMethodOrNull {
                name = "setFold"
            }?.hook {
                if (getArg(1) as? Boolean != false) {
                    w { "setFold isFold ${getArg(1)} ${getArg(0)}" }
                }
                result(proceed())
            }
        }
        // shouldSuppressFold 命中后 checkFoldEntrance 会直接返回，连同取消残留入口通知的分支一起跳过，
        // 且抑制期间上游不会再调度该检查，需要在挂载时主动清理一次，否则之前发出的「更多通知」
        // 入口会一直挂在通知栏且点击无响应。
        cancelStaleEntrance()
        "com.android.systemui.statusbar.notification.history.FoldNotifControllerImpl".toClassOrNull()?.apply {
            val fldContext = resolve().firstFieldOrNull {
                name = "context"
            }?.toTyped<Context>()
            val fldEntranceShowing = resolve().firstFieldOrNull {
                name = "entranceShowing"
            }?.toTyped<Boolean>()
            val fldLastEntrancePackageList = resolve().firstFieldOrNull {
                name = "lastEntrancePackageList"
            }?.toTyped<List<String>>()
            resolve().firstMethodOrNull {
                name = "checkFoldEntrance"
            }?.hook {
                cancelStaleEntrance(fldContext?.get(thisObject))
                fldEntranceShowing?.set(thisObject, false)
                fldLastEntrancePackageList?.set(thisObject, emptyList())
                result(null)
            }
        }
    }

    @SuppressLint("PrivateApi")
    private fun cancelStaleEntrance(context: Context? = null) {
        runCatching {
            val baseContext = context ?: run {
                val activityThreadClass = Class.forName("android.app.ActivityThread")
                activityThreadClass
                    .getMethod("getSystemContext")
                    .invoke(activityThreadClass.getMethod("currentActivityThread").invoke(null)) as? Context
            }
            // cancel 以调用方包名匹配通知 key，系统上下文包名是 android，必须换成 SystemUI 包上下文。
            val targetContext = if (baseContext?.packageName == Scope.SYSTEM_UI) {
                baseContext
            } else {
                baseContext?.createPackageContext(Scope.SYSTEM_UI, 0)
            }
            targetContext?.getSystemService(NotificationManager::class.java)
                ?.cancel(FOLD_ENTRANCE_TAG, FOLD_ENTRANCE_TAG.hashCode())
        }.onFailure {
            w { "SuppressFold cancel stale entrance failed: ${it.message}" }
        }
    }
}