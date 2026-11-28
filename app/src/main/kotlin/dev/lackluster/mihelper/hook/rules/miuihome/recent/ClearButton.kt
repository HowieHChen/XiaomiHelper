package dev.lackluster.mihelper.hook.rules.miuihome.recent

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

class ClearButton(private val control: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private var requested = 0

    override fun onInit() {
        registerDisposeCleanup(Preferences.MiuiHome.RECENT_CLEAR_BUTTON.observe { mode ->
            synchronized(session.lock) {
                if (!isActive) return@synchronized
                requested = if (mode in 1..2) mode else 0
                updateSelfState(requested != 0)
                control.setClearButtonMode(if (isRunning) requested else 0)
            }
        })
    }

    override fun onStart() {
        control.setClearButtonMode(requested)
    }

    override fun onStop() {
        control.setClearButtonMode(0)
    }
}
