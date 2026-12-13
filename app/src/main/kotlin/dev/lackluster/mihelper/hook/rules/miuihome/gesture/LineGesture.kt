package dev.lackluster.mihelper.hook.rules.miuihome.gesture

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

internal class LineGesture(private val control: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private var doubleTap = 0
    private var longPress = 0

    override fun onInit() {
        registerDisposeCleanup(Preferences.MiuiHome.LINE_GESTURE_DOUBLE_TAP.observe { action ->
            synchronized(session.lock) {
                if (!isActive) return@synchronized
                doubleTap = action.takeIf { it in 0..12 } ?: 0
                publish()
            }
        })
        registerDisposeCleanup(Preferences.MiuiHome.LINE_GESTURE_LONG_PRESS.observe { action ->
            synchronized(session.lock) {
                if (!isActive) return@synchronized
                longPress = action.takeIf { it in 0..12 } ?: 0
                publish()
            }
        })
    }

    private fun publish() {
        updateSelfState(doubleTap != 0 || longPress != 0)
        if (isRunning) control.setLineGestures(doubleTap, longPress)
    }

    override fun onStart() {
        control.setLineGestures(doubleTap, longPress)
    }

    override fun onStop() {
        control.setLineGestures(0, 0)
    }
}
