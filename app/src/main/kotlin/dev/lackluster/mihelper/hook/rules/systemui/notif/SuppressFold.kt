package dev.lackluster.mihelper.hook.rules.systemui.notif

import android.app.NotificationManager
import android.content.Context
import androidx.core.content.getSystemService
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.toTyped

object SuppressFold : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private const val ENTRANCE_TAG = "UNIMPORTANT"

    override fun onInit() {
        updateSelfState(Preferences.SystemUI.NotifCenter.SUPPRESS_FOLD_NOTIF.get())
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
        }
        "com.android.systemui.statusbar.notification.collection.coordinator.FoldCoordinator".toClassOrNull()?.apply {
            val fldContext = resolve().firstFieldOrNull {
                name = "context"
            }?.toTyped<Context>()
            resolve().firstMethodOrNull {
                name = "attach"
            }?.hook {
                fldContext?.get(thisObject)?.getSystemService<NotificationManager>()?.cancel(ENTRANCE_TAG, ENTRANCE_TAG.hashCode())
                result(proceed())
            }
        }
    }
}
