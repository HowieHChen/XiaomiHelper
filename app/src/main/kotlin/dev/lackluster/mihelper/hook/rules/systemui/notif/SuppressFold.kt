package dev.lackluster.mihelper.hook.rules.systemui.notif

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.w

object SuppressFold : BaseHooker() {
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
    }
}