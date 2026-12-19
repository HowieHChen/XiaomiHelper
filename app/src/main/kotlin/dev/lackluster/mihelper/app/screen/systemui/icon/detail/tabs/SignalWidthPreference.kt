package dev.lackluster.mihelper.app.screen.systemui.icon.detail.tabs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.lackluster.hyperx.ui.preference.EditTextInputType
import dev.lackluster.hyperx.ui.preference.EditTextPreference
import dev.lackluster.hyperx.ui.preference.core.PreferenceKey
import dev.lackluster.hyperx.ui.preference.core.rememberPreferenceState
import dev.lackluster.mihelper.R
import dev.lackluster.mihelper.data.Constants.MAX_SIGNAL_WIDTH_DP

@Composable
internal fun SignalWidthPreference(key: PreferenceKey<Float>, title: String) {
    val saved = rememberPreferenceState(key)
    EditTextPreference(
        title = title,
        text = saved.value.coerceAtMost(MAX_SIGNAL_WIDTH_DP).toString(),
        inputType = EditTextInputType.Decimal,
        dialogMessage = stringResource(R.string.icon_detail_fixed_width_tips, MAX_SIGNAL_WIDTH_DP.toInt()),
        dialogHint = key.default.toString(),
        onTextChange = { text ->
            text.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                saved.value = it.coerceAtMost(MAX_SIGNAL_WIDTH_DP)
            }
        },
    )
}
