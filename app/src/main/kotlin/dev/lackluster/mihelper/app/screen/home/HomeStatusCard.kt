package dev.lackluster.mihelper.app.screen.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Resources
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import dev.lackluster.hyperx.ui.component.Card
import dev.lackluster.hyperx.ui.component.CardDefaults
import dev.lackluster.mihelper.R
import dev.lackluster.mihelper.app.utils.compose.AnimatedColumn
import dev.lackluster.mihelper.data.NativeHomeDiagnostics.Error
import dev.lackluster.mihelper.data.NativeHomeDiagnostics.Feature
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun HomeStatusCard(report: HomeDiagnostics?) {
    Spacer(Modifier.height(6.dp))
    AnimatedColumn(report != null) {
        val context = LocalContext.current
        val resources = LocalResources.current
        val title = stringResource(R.string.home_diagnostic_title)
        val accent = colorResource(dev.lackluster.hyperx.R.color.hyperx_error_fg)
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 6.dp),
            colors = CardDefaults.cardColors(
                containerColor = colorResource(dev.lackluster.hyperx.R.color.hyperx_error_bg)
            ),
            onClick = {
                val text = report?.feedback(describe = resources::describeFailure) ?: ""
                context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(title, text))
            }
        ) {
            BasicComponent(
                title = title,
                summary = stringResource(R.string.home_diagnostic_copy, report?.errors?.size ?: 0),
                startAction = {
                    Image(
                        imageVector = MiuixIcons.Close,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 10.dp),
                        colorFilter = ColorFilter.tint(accent)
                    )
                }
            )
        }
    }
}

// Show one warning for each installer, even when several adjacent preferences share it.
@Composable
internal fun HomeDiagnostics.FeatureError(feature: Feature) {
    val code = errors[feature] ?: return
    Box(
        modifier = Modifier
            .padding(horizontal = 16.dp).padding(bottom = 16.dp)
            .background(
                color = colorResource(dev.lackluster.hyperx.R.color.hyperx_error_bg),
                shape = RoundedCornerShape(8.dp)
            ),
    ) {
        Text(
            text = LocalResources.current.describeFailure(feature, code),
            modifier = Modifier.padding(6.dp),
            fontSize = MiuixTheme.textStyles.footnote2.fontSize,
            color = colorResource(dev.lackluster.hyperx.R.color.hyperx_error_fg)
        )
    }
}

private fun Resources.describeFailure(feature: Feature, code: Int): String {
    val label = when (feature) {
        Feature.BACK_HAPTIC -> R.string.home_gesture_back_haptic
        Feature.PREDICTIVE_BACK -> R.string.home_gesture_fix_predictive_back
        Feature.RECENT_CARD -> R.string.home_recent_dismiss_anim
        Feature.ICON_ANIM -> R.string.home_diagnostic_animations
        Feature.REMOVE_REPORT -> R.string.home_cleaner_remove_report
        Feature.CLEAR_BUTTON -> R.string.home_recent_clear_all
        Feature.HIDE_FAKE_NAV_BAR -> R.string.home_others_hide_fake_navbar
        Feature.HOTSEAT_LIMIT -> R.string.home_others_dock_remove_num_limit
        Feature.COLOR_SCHEME -> R.string.home_diagnostic_colors
        Feature.REAL_MEMORY -> R.string.home_recent_show_real_memory
        Feature.QUICK_SWITCH -> R.string.home_diagnostic_quick_swicth
        Feature.QUICK_SWITCH_ICON -> R.string.home_diagnostic_quick_swicth_icon
        Feature.LINE_GESTURE -> R.string.home_diagnostic_gestures
    }
    val reason = when (code) {
        Error.RESOLVE_FAILED -> getString(R.string.home_diagnostic_resolve)
        Error.INSTALL_FAILED -> getString(R.string.home_diagnostic_install)
        Error.SNAPSHOT_FAILED -> getString(R.string.home_diagnostic_snapshot)
        Error.VALIDATION_FAILED -> getString(R.string.home_diagnostic_validation)
        else -> getString(R.string.home_diagnostic_unknown, code)
    }
    return getString(R.string.home_diagnostic_detail, getString(label), reason)
}
