package dev.lackluster.mihelper.hook.rules.miuihome

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.utils.Device

class RemoveReport(private val control: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true

    override fun onInit() {
        updateSelfState(false)
        if (Device.isPad) return
        registerDisposeCleanup(Preferences.MiuiHome.REMOVE_REPORT.observe { enabled ->
            updateSelfState(enabled)
        })
    }

    override fun onStart() {
        control.setRemoveReport(true)
    }

    override fun onStop() {
        control.setRemoveReport(false)
    }
}
