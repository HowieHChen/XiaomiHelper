package dev.lackluster.mihelper.hook.rules.systemui.wifi

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get

data class CustomWifiConfig(
    val enabled: Boolean,
    val style: Int,
    val alphaFg: Float,
    val alphaBg: Float,
    val scale: Float,
    val paddingStart: Float,
    val paddingEnd: Float,
) {
    companion object {
        fun getCurrentConfig(): CustomWifiConfig {
            return CustomWifiConfig(
                enabled = Preferences.SystemUI.StatusBar.CustomWifi.ENABLED.get(),
                style = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_SVG_STYLE.get(),
                alphaFg = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_ALPHA_FG.get().coerceIn(0f, 1f),
                alphaBg = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_ALPHA_BG.get().coerceIn(0f, 1f),
                scale = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_SCALE.get().coerceIn(0.5f, 1.5f),
                paddingStart = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_PADDING_START.get().coerceAtLeast(0f),
                paddingEnd = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_PADDING_END.get().coerceAtLeast(0f),
            )
        }

        val Default = CustomWifiConfig(
            enabled = Preferences.SystemUI.StatusBar.CustomWifi.ENABLED.default,
            style = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_SVG_STYLE.default,
            alphaFg = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_ALPHA_FG.default,
            alphaBg = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_ALPHA_BG.default,
            scale = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_SCALE.default,
            paddingStart = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_PADDING_START.default,
            paddingEnd = Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_PADDING_END.default,
        )
    }
}