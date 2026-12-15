package dev.lackluster.mihelper.hook.rules.systemui.lockscreen

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped

object HideZenView: BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.LockScreen.HIDE_DISTURB_NOTIF.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "com.miui.systemui.notification.view.NotificationNumStateView".toClassOrNull()?.apply {
            val fldIsZenModeEnabled = resolve().firstFieldOrNull {
                name = "isZenModeEnabled"
            }?.toTyped<Boolean>()
            resolve().firstMethodOrNull {
                name = "updateZenViewText"
            }?.hook {
                fldIsZenModeEnabled?.set(thisObject, false)
                result(proceed())
            }
        }
        $$"com.miui.systemui.notification.view.NotificationNumStateView$updateZenMode$1".toClassOrNull()?.apply {
            val fldIsZenModeEnabled = resolve().firstFieldOrNull {
                name { it.contains("isZenModeEnabled") }
                type(Boolean::class)
            }?.toTyped<Boolean>()
            val classId = resolve().firstFieldOrNull {
                name { it.contains("classId") }
                type(Int::class)
            }?.toTyped<Int>()
            resolve().firstMethodOrNull {
                name = "run"
            }?.hook {
                if (classId?.get(thisObject) == 0) {
                    fldIsZenModeEnabled?.set(thisObject, false)
                }
                result(proceed())
            }
        }
    }
}
