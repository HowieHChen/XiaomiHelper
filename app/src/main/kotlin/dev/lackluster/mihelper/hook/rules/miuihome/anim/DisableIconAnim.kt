package dev.lackluster.mihelper.hook.rules.miuihome.anim

import dev.lackluster.mihelper.data.preference.Preferences.MiuiHome
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeProtocol
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

class DisableIconAnim(private val control: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private var requested = 0

    override fun onInit() {
        val options = listOf(
            MiuiHome.DISABLE_ICON_ZOOM_ANIM to NativeHomeProtocol.ICON_ZOOM,
            MiuiHome.DISABLE_ICON_DARKEN_ANIM to NativeHomeProtocol.ICON_DARKEN,
            MiuiHome.DISABLE_FOLDER_ZOOM_ANIM to NativeHomeProtocol.FOLDER_ZOOM,
            MiuiHome.DISABLE_FOLDER_DARKEN_ANIM to NativeHomeProtocol.FOLDER_DARKEN,
        )
        for ((preference, option) in options) {
            registerDisposeCleanup(preference.observe { enabled ->
                synchronized(session.lock) {
                    if (!isActive) return@synchronized
                    requested = if (enabled) requested or option else requested and option.inv()
                    updateSelfState(requested != 0)
                    control.setIconAnimOptions(if (isRunning) requested else 0)
                }
            })
        }
    }

    override fun onStart() {
        control.setIconAnimOptions(requested)
    }

    override fun onStop() {
        control.setIconAnimOptions(0)
    }
}
