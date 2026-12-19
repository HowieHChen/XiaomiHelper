package dev.lackluster.mihelper.hook.rules.systemui.mobile

import dev.lackluster.hyperx.ui.preference.core.PreferenceKey
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.StatusBar.StackedMobile as Pref

internal data class StackedMobileConfig(
    val enabled: Boolean,
    val behavior: Behavior,
    val render: Render,
) {
    data class Behavior(
        val showStackedSignal: Boolean,
        val showStandaloneType: Boolean,
        val showSingleSignalSim1: Boolean,
        val showSingleSignalSim2: Boolean,
        val hideStandaloneTypeWhenDisconnect: Boolean,
        val hideStandaloneTypeWhenWifi: Boolean,
        val showTypeOnStackedSignal: Boolean,
        val showTypeOnSingleSignal: Boolean,
        val showRoamingOnSmallType: Boolean,
    )

    data class Render(
        val singleSvgStyle: Int,
        val stackedSvgStyle: Int,
        val singleSvgName: String,
        val stackedSvgName: String,
        val signalAlphaFg: Float,
        val signalAlphaBg: Float,
        val signalAlphaError: Float,
        val signalScale: Float,
        val singleSignalWidthDp: Float,
        val stackedSignalWidthDp: Float,
        val signalPaddingStartDp: Float,
        val signalPaddingEndDp: Float,
        val typeFontMode: Int,
        val fontPath: String,
        val typeWidthCondensed: Int,
        val standaloneTypeSizeDp: Float,
        val standaloneTypeFontWeight: Int,
        val standaloneTypeWidthDp: Float,
        val standaloneTypePaddingStartDp: Float,
        val standaloneTypePaddingEndDp: Float,
        val standaloneTypeVerticalOffsetDp: Float,
        val smallTypeSizeDp: Float,
        val smallTypeFontWeight: Int,
    )

    companion object {
        val observedPreferences: List<PreferenceKey<*>> = listOf(
            Pref.ENABLED,
            Pref.STACKED_MOBILE_ICON,
            Pref.STACKED_MOBILE_TYPE,
            Pref.SINGLE_MOBILE_SIM1,
            Pref.SINGLE_MOBILE_SIM2,
            Pref.LARGE_TYPE_HIDE_WHEN_DISCONNECT,
            Pref.LARGE_TYPE_HIDE_WHEN_WIFI,
            Pref.SMALL_TYPE_SHOW_ON_STACKED,
            Pref.SMALL_TYPE_SHOW_ON_SINGLE,
            Pref.SMALL_TYPE_SHOW_ROAMING,
            Pref.SIGNAL_SVG_SINGLE,
            Pref.SIGNAL_SVG_STACKED,
            Pref.SIGNAL_SVG_SINGLE_NAME,
            Pref.SIGNAL_SVG_STACKED_NAME,
            Pref.SIGNAL_ALPHA_FG,
            Pref.SIGNAL_ALPHA_BG,
            Pref.SIGNAL_ALPHA_ERROR,
            Pref.SIGNAL_SCALE,
            Pref.SINGLE_SIGNAL_WIDTH,
            Pref.STACKED_SIGNAL_WIDTH,
            Pref.SIGNAL_PADDING_START,
            Pref.SIGNAL_PADDING_END,
            Pref.TYPE_FONT_MODE,
            Pref.FONT_PATH_ORIGINAL,
            Pref.TYPE_WIDTH_CONDENSED,
            Pref.LARGE_TYPE_SIZE,
            Pref.LARGE_TYPE_FONT_WEIGHT,
            Pref.LARGE_TYPE_WIDTH,
            Pref.LARGE_TYPE_PADDING_START_VAL,
            Pref.LARGE_TYPE_PADDING_END_VAL,
            Pref.LARGE_TYPE_VERTICAL_OFFSET,
            Pref.SMALL_TYPE_SIZE,
            Pref.SMALL_TYPE_FONT_WEIGHT,
        )

        fun getCurrentConfig(): StackedMobileConfig {
            return StackedMobileConfig(
                enabled = Pref.ENABLED.get(),
                behavior = Behavior(
                    showStackedSignal = Pref.STACKED_MOBILE_ICON.get() != 4,
                    showStandaloneType = Pref.STACKED_MOBILE_TYPE.get() != 4,
                    showSingleSignalSim1 = Pref.SINGLE_MOBILE_SIM1.get() in 1..3,
                    showSingleSignalSim2 = Pref.SINGLE_MOBILE_SIM2.get() in 1..3,
                    hideStandaloneTypeWhenDisconnect = Pref.LARGE_TYPE_HIDE_WHEN_DISCONNECT.get(),
                    hideStandaloneTypeWhenWifi = Pref.LARGE_TYPE_HIDE_WHEN_WIFI.get(),
                    showTypeOnStackedSignal = Pref.SMALL_TYPE_SHOW_ON_STACKED.get(),
                    showTypeOnSingleSignal = Pref.SMALL_TYPE_SHOW_ON_SINGLE.get(),
                    showRoamingOnSmallType = Pref.SMALL_TYPE_SHOW_ROAMING.get(),
                ),
                render = Render(
                    singleSvgStyle = Pref.SIGNAL_SVG_SINGLE.get(),
                    stackedSvgStyle = Pref.SIGNAL_SVG_STACKED.get(),
                    singleSvgName = Pref.SIGNAL_SVG_SINGLE_NAME.get(),
                    stackedSvgName = Pref.SIGNAL_SVG_STACKED_NAME.get(),
                    signalAlphaFg = Pref.SIGNAL_ALPHA_FG.get(),
                    signalAlphaBg = Pref.SIGNAL_ALPHA_BG.get(),
                    signalAlphaError = Pref.SIGNAL_ALPHA_ERROR.get(),
                    signalScale = Pref.SIGNAL_SCALE.get().coerceIn(0.5f, 1.5f),
                    singleSignalWidthDp = Pref.SINGLE_SIGNAL_WIDTH.get().coerceAtMost(Constants.MAX_SIGNAL_WIDTH_DP),
                    stackedSignalWidthDp = Pref.STACKED_SIGNAL_WIDTH.get().coerceAtMost(Constants.MAX_SIGNAL_WIDTH_DP),
                    signalPaddingStartDp = Pref.SIGNAL_PADDING_START.get().coerceAtLeast(0f),
                    signalPaddingEndDp = Pref.SIGNAL_PADDING_END.get().coerceAtLeast(0f),
                    typeFontMode = Pref.TYPE_FONT_MODE.get(),
                    fontPath = Pref.FONT_PATH_ORIGINAL.get(),
                    typeWidthCondensed = Pref.TYPE_WIDTH_CONDENSED.get().coerceIn(10, 200),
                    standaloneTypeSizeDp = Pref.LARGE_TYPE_SIZE.get(),
                    standaloneTypeFontWeight = Pref.LARGE_TYPE_FONT_WEIGHT.get().coerceIn(1..1000),
                    standaloneTypeWidthDp = Pref.LARGE_TYPE_WIDTH.get().coerceAtMost(Constants.MAX_SIGNAL_WIDTH_DP),
                    standaloneTypePaddingStartDp = Pref.LARGE_TYPE_PADDING_START_VAL.get().coerceAtLeast(0f),
                    standaloneTypePaddingEndDp = Pref.LARGE_TYPE_PADDING_END_VAL.get().coerceAtLeast(0f),
                    standaloneTypeVerticalOffsetDp = Pref.LARGE_TYPE_VERTICAL_OFFSET.get(),
                    smallTypeSizeDp = Pref.SMALL_TYPE_SIZE.get(),
                    smallTypeFontWeight = Pref.SMALL_TYPE_FONT_WEIGHT.get().coerceIn(1..1000),
                ),
            )
        }
    }
}
