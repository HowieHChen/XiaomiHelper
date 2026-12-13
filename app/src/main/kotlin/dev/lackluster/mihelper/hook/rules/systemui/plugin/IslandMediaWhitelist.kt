package dev.lackluster.mihelper.hook.rules.systemui.plugin

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

object IslandMediaWhitelist : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.Plugin.DISABLE_ISLAND_MEDIA_WHITELIST.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "miui.systemui.notification.NotificationSettingsManager".toClassOrNull()?.apply {
            resolve().optional(true).firstMethodOrNull {
                name = "mediaIslandSupportMiniWindow"
            }?.hook {
                result(true)
            }
        }
    }
}