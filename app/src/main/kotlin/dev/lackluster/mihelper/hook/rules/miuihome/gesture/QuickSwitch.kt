package dev.lackluster.mihelper.hook.rules.miuihome.gesture

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

internal class QuickSwitch(private val control: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private var left = 0
    private var right = 0

    override fun onInit() {
        registerDisposeCleanup(Preferences.MiuiHome.QUICK_SWITCH_LEFT.observe { action ->
            synchronized(session.lock) {
                if (!isActive) return@synchronized
                left = action.takeIf { it in 0..12 } ?: 0
                publish()
            }
        })
        registerDisposeCleanup(Preferences.MiuiHome.QUICK_SWITCH_RIGHT.observe { action ->
            synchronized(session.lock) {
                if (!isActive) return@synchronized
                right = action.takeIf { it in 0..12 } ?: 0
                publish()
            }
        })
    }

    private fun publish() {
        updateSelfState(left != 0 || right != 0)
        if (isRunning) control.setQuickSwitch(left, right)
    }

    override fun onStart() {
        control.setQuickSwitch(left, right)
    }

    override fun onStop() {
        control.setQuickSwitch(0, 0)
    }
}
