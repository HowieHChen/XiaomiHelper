package dev.lackluster.mihelper.hook.rules.systemui.wifi

import dev.lackluster.hyperx.ui.preference.core.PreferenceKey
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.StatusBar.CustomWifi as Pref

internal data class CustomWifiConfig(
    val style: Int,
    val svgName: String,
    val alphaFg: Float,
    val alphaBg: Float,
    val scale: Float,
    val widthDp: Float,
    val paddingStart: Float,
    val paddingEnd: Float,
) {
    companion object {
        val observedPreferences: List<PreferenceKey<*>> = listOf(
            Pref.SIGNAL_SVG_STYLE,
            Pref.SIGNAL_SVG_NAME,
            Pref.SIGNAL_ALPHA_FG,
            Pref.SIGNAL_ALPHA_BG,
            Pref.SIGNAL_SCALE,
            Pref.SIGNAL_WIDTH,
            Pref.SIGNAL_PADDING_START,
            Pref.SIGNAL_PADDING_END,
        )

        fun getCurrentConfig(): CustomWifiConfig {
            return CustomWifiConfig(
                style = Pref.SIGNAL_SVG_STYLE.get(),
                svgName = Pref.SIGNAL_SVG_NAME.get(),
                alphaFg = Pref.SIGNAL_ALPHA_FG.get().coerceIn(0f, 1f),
                alphaBg = Pref.SIGNAL_ALPHA_BG.get().coerceIn(0f, 1f),
                scale = Pref.SIGNAL_SCALE.get().coerceIn(0.5f, 1.5f),
                widthDp = Pref.SIGNAL_WIDTH.get().coerceAtMost(Constants.MAX_SIGNAL_WIDTH_DP),
                paddingStart = Pref.SIGNAL_PADDING_START.get().coerceAtLeast(0f),
                paddingEnd = Pref.SIGNAL_PADDING_END.get().coerceAtLeast(0f),
            )
        }
    }
}
