package dev.lackluster.mihelper.hook.rules.systemui.statusbar

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

object HideCarrierLabelHD : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.ControlCenter.HIDE_CARRIER_HD.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "com.android.systemui.controlcenter.shade.ControlCenterCarrierText".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "updateHDText"
            }?.hook {
                val newArgs = args.toTypedArray()
                newArgs[0] = false // hd
                newArgs[1] = false // plus
                result(proceed(newArgs))
            }
        }
    }
}