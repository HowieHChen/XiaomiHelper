/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This file is part of XiaomiHelper project
 * Copyright (C) 2025 HowieHChen, howie.dev@outlook.com

 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * any later version.

 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.

 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package dev.lackluster.mihelper.hook.rules.systemui.statusbar

import android.content.Context
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.updateMarginsRelative
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.model.FontSizeConfig
import dev.lackluster.mihelper.data.model.FontWeightConfig
import dev.lackluster.mihelper.data.model.PaddingConfig
import dev.lackluster.mihelper.data.model.PaddingValues
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.big_time
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.clock
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.date_time
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.horizontal_time
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.keyguard_clock
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.normal_control_center_date_view
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.pad_clock
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.status_bar_clock_margin_end
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.status_bar_clock_margin_new
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiClock
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getTypeface
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.extraOf
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.Device
import dev.lackluster.mihelper.utils.factory.dp
import kotlin.math.roundToInt

object MiuiClockFontWeight : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private data class ClockStyleConfig(
        val clock: FontWeightConfig,
        val padClock: FontWeightConfig,
        val bigTime: FontWeightConfig,
        val dateTime: FontWeightConfig,
        val controlCenterDate: FontWeightConfig,
        val horizontalTime: FontWeightConfig,
        val statusBarClockSize: FontSizeConfig,
        val statusBarClockPadding: PaddingConfig,
    ) {
        val modifyFontWeight: Boolean
            get() = clock.enabled || padClock.enabled || bigTime.enabled
                    || dateTime.enabled || controlCenterDate.enabled || horizontalTime.enabled

        val modifyClockSize: Boolean
            get() = statusBarClockSize.enabled

        val modifyClockPadding: Boolean
            get() = statusBarClockPadding.enabled

        val effective: Boolean
            get() = modifyFontWeight || modifyClockSize || modifyClockPadding

        companion object {
            fun getCurrentConfig(): ClockStyleConfig {
                return ClockStyleConfig(
                    clock = FontWeightConfig(
                        enabled =  Preferences.SystemUI.StatusBar.Font.CUSTOM_CLOCK.get(),
                        value = Preferences.SystemUI.StatusBar.Font.CLOCK_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.CLOCK_WEIGHT.default,
                    ),
                    padClock = FontWeightConfig(
                        enabled =  Preferences.SystemUI.StatusBar.Font.CUSTOM_PAD_CLOCK.get(),
                        value = Preferences.SystemUI.StatusBar.Font.PAD_CLOCK_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.PAD_CLOCK_WEIGHT.default,
                    ),
                    bigTime = FontWeightConfig(
                        enabled =  Preferences.SystemUI.StatusBar.Font.CUSTOM_BIG_TIME.get(),
                        value = Preferences.SystemUI.StatusBar.Font.BIG_TIME_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.BIG_TIME_WEIGHT.default,
                    ),
                    dateTime = FontWeightConfig(
                        enabled =  Preferences.SystemUI.StatusBar.Font.CUSTOM_DATE_TIME.get(),
                        value = Preferences.SystemUI.StatusBar.Font.DATE_TIME_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.DATE_TIME_WEIGHT.default,
                    ),
                    controlCenterDate = FontWeightConfig(
                        enabled =  Preferences.SystemUI.StatusBar.Font.CUSTOM_CC_DATE.get(),
                        value = Preferences.SystemUI.StatusBar.Font.CC_DATE_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.CC_DATE_WEIGHT.default,
                    ),
                    horizontalTime = FontWeightConfig(
                        enabled =  Preferences.SystemUI.StatusBar.Font.CUSTOM_HORIZONTAL_TIME.get(),
                        value = Preferences.SystemUI.StatusBar.Font.HORIZONTAL_TIME_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.HORIZONTAL_TIME_WEIGHT.default,
                    ),
                    statusBarClockSize = FontSizeConfig(
                        enabled = Preferences.SystemUI.StatusBar.Clock.CUSTOM_STATUS_BAR_CLOCK_SIZE.get(),
                        value = Preferences.SystemUI.StatusBar.Clock.STATUS_BAR_CLOCK_SIZE_VAL.get(),
                        default = Preferences.SystemUI.StatusBar.Clock.STATUS_BAR_CLOCK_SIZE_VAL.default
                    ),
                    statusBarClockPadding = PaddingConfig(
                        enabled = Preferences.SystemUI.StatusBar.Clock.CUSTOM_HORIZON_PADDING.get(),
                        value = PaddingValues(
                            start = Preferences.SystemUI.StatusBar.Clock.PADDING_START_VAL.get(),
                            end = Preferences.SystemUI.StatusBar.Clock.PADDING_END_VAL.get()
                        ),
                        default = PaddingValues(
                            start = Preferences.SystemUI.StatusBar.Clock.PADDING_START_VAL.default,
                            end = Preferences.SystemUI.StatusBar.Clock.PADDING_END_VAL.default,
                        ),
                    )
                )
            }
        }
    }

    @Volatile
    private var clockStyleConfig: ClockStyleConfig? = null

    private var TextView.originalMargins by extraOf<Pair<Int, Int>>("ORI_CLOCK_MARGINS")

    private val clzNotificationHeaderExpandController by "com.android.systemui.controlcenter.shade.NotificationHeaderExpandController".lazyClassOrNull()

    override fun onInit() {
        listOf(
            Preferences.SystemUI.StatusBar.Font.CUSTOM_CLOCK,
            Preferences.SystemUI.StatusBar.Font.CLOCK_WEIGHT,
            Preferences.SystemUI.StatusBar.Font.CUSTOM_PAD_CLOCK,
            Preferences.SystemUI.StatusBar.Font.PAD_CLOCK_WEIGHT,
            Preferences.SystemUI.StatusBar.Font.CUSTOM_BIG_TIME,
            Preferences.SystemUI.StatusBar.Font.BIG_TIME_WEIGHT,
            Preferences.SystemUI.StatusBar.Font.CUSTOM_DATE_TIME,
            Preferences.SystemUI.StatusBar.Font.DATE_TIME_WEIGHT,
            Preferences.SystemUI.StatusBar.Font.CUSTOM_CC_DATE,
            Preferences.SystemUI.StatusBar.Font.CC_DATE_WEIGHT,
            Preferences.SystemUI.StatusBar.Font.CUSTOM_HORIZONTAL_TIME,
            Preferences.SystemUI.StatusBar.Font.HORIZONTAL_TIME_WEIGHT,
            Preferences.SystemUI.StatusBar.Clock.CUSTOM_STATUS_BAR_CLOCK_SIZE,
            Preferences.SystemUI.StatusBar.Clock.STATUS_BAR_CLOCK_SIZE_VAL,
            Preferences.SystemUI.StatusBar.Clock.CUSTOM_HORIZON_PADDING,
            Preferences.SystemUI.StatusBar.Clock.PADDING_START_VAL,
            Preferences.SystemUI.StatusBar.Clock.PADDING_END_VAL,
        ).forEach {
            registerDisposeCleanup(
                it.observe(false) {
                    checkState()
                }
            )
        }
        checkState()
    }

    private fun TextView.updateClockMargin(
        start: Int? = null,
        end: Int? = null,
        postIfUnavailable: Boolean = true,
    ) {
        d { "updateClockMargin ${this.id} ${this.layoutParams}" }
        val params = layoutParams as? ViewGroup.MarginLayoutParams
        if (params == null) {
            if (postIfUnavailable) {
                post {
                    updateClockMargin(start, end, postIfUnavailable = false)
                }
            }
            return
        }
        params.updateMarginsRelative(
            start = start ?: params.marginStart,
            end = end ?: params.marginEnd,
        )
        layoutParams = params
    }

    private fun FontWeightConfig.getTypeface() = getTypeface(this.effectiveValue)

    override fun onStart() {
        clzMiuiClock?.apply {
            resolve().firstConstructorOrNull {
                parameterCount = 3
            }?.hook {
                val ori = proceed()
                val config = clockStyleConfig ?: return@hook result(ori)
                val textView = thisObject as? TextView ?: return@hook result(ori)
                if (config.modifyFontWeight) {
                    when (textView.id) {
                        clock, keyguard_clock ->
                            if (config.clock.enabled) textView.typeface = config.clock.getTypeface()
                        pad_clock ->
                            if (config.padClock.enabled) textView.typeface = config.padClock.getTypeface()
                        big_time ->
                            if (config.bigTime.enabled) textView.typeface = config.bigTime.getTypeface()
                        date_time ->
                            if (config.dateTime.enabled) textView.typeface = config.dateTime.getTypeface()
                        normal_control_center_date_view ->
                            if (config.controlCenterDate.enabled) textView.typeface = config.controlCenterDate.getTypeface()
                        horizontal_time ->
                            if (config.horizontalTime.enabled) textView.typeface = config.horizontalTime.getTypeface()
                    }
                }
                if (config.modifyClockPadding) {
                    val context = textView.context
                    val paddingValues = config.statusBarClockPadding.value
                    if (Device.isPad) {
                        when (textView.id) {
                            clock, keyguard_clock -> {
                                val originalMargin = if (status_bar_clock_margin_new > 0) {
                                    context.resources.getDimensionPixelSize(status_bar_clock_margin_new)
                                } else {
                                    3.dp(context)
                                }
                                val marginStart = (originalMargin + paddingValues.start.dp(textView.context)).coerceAtLeast(0)
                                textView.updateClockMargin(start = marginStart)
                            }
                            pad_clock -> {
                                val originalMargin = if (status_bar_clock_margin_end > 0) {
                                    context.resources.getDimensionPixelSize(status_bar_clock_margin_end)
                                } else {
                                    4.dp(context)
                                }
                                val marginEnd = (originalMargin + paddingValues.end.dp(textView.context)).coerceAtLeast(0)
                                textView.updateClockMargin(end = marginEnd)
                            }
                        }
                    } else if (textView.id == clock || textView.id == keyguard_clock) {
                        val originalMargin = if (status_bar_clock_margin_new > 0) {
                            context.resources.getDimensionPixelSize(status_bar_clock_margin_new)
                        } else {
                            3.dp(context)
                        }
                        val marginStart = (originalMargin + paddingValues.start.dp(textView.context)).coerceAtLeast(0)
                        val marginEnd = (originalMargin + paddingValues.end.dp(textView.context)).coerceAtLeast(0)
                        textView.updateClockMargin(start = marginStart, end = marginEnd)
                    }
                }
                if (config.modifyClockSize) {
                    if (textView.id == clock || textView.id == pad_clock || textView.id == keyguard_clock) {
                        textView.applyCustomStatusBarClockSize(config.statusBarClockSize)
                    }
                }
                result(ori)
            }
        }
        "com.android.systemui.FontSizeUtils".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "updateFontSize"
                parameterCount = 2
            }?.hook {
                val ori = proceed()
                val config = clockStyleConfig
                if (config == null || !config.modifyClockSize) {
                    return@hook result(ori)
                }
                (getArg(0) as? TextView)?.let { textView ->
                    if (textView.id == clock || textView.id == pad_clock || textView.id == keyguard_clock) {
                        textView.applyCustomStatusBarClockSize(config.statusBarClockSize)
                    }
                }
                result(ori)
            }
        }
        clzNotificationHeaderExpandController?.apply {
            val fldStatusBarClockSize = resolve().firstFieldOrNull {
                name = "statusBarClockSize"
            }?.toTyped<Int>()
            val fldContext = resolve().firstFieldOrNull {
                name = "context"
            }?.toTyped<Context>()
            resolve().firstMethodOrNull {
                name = "updateTranslationY"
            }?.hook {
                val config = clockStyleConfig?.statusBarClockSize
                if (config == null || !config.enabled) return@hook result(proceed())
                val valueStatusBarClockSizePx = fldContext?.get(thisObject)?.let { config.effectiveValue.dp(it) }
                fldStatusBarClockSize?.set(thisObject, valueStatusBarClockSizePx)
                result(proceed())
            }
            resolve().firstConstructor().hook {
                val ori = proceed()
                val config = clockStyleConfig?.statusBarClockSize
                if (config == null || !config.enabled) return@hook result(ori)
                val valueStatusBarClockSizePx = fldContext?.get(thisObject)?.let { config.effectiveValue.dp(it) }
                fldStatusBarClockSize?.set(thisObject, valueStatusBarClockSizePx)
                result(ori)
            }
        }
        "com.android.systemui.controlcenter.shade.ControlCenterHeaderController".toClassOrNull()?.apply {
            val dateView = resolve().firstFieldOrNull {
                name = "dateView"
            }?.toTyped<TextView>()
            resolve().method {
                name {
                    it == "onDensityOrFontScaleChanged" || it.startsWith("onMiuiThemeChanged")
                }
            }.hookAll {
                val ori = proceed()
                val config = clockStyleConfig?.controlCenterDate
                if (config == null || !config.enabled) return@hookAll result(ori)
                dateView?.get(thisObject)?.typeface = config.getTypeface()
                result(ori)
            }
        }
        clzNotificationHeaderExpandController?.apply {
            val fldHeaderControllerLazy = resolve().firstFieldOrNull {
                name = "headerController"
            }?.toTyped<Any>()
            val metGet = "dagger.Lazy".toClassOrNull()?.resolve()?.firstMethodOrNull {
                name = "get"
            }?.toTyped<Any>()
            val fldNotificationBigTime = "com.android.systemui.controlcenter.shade.CombinedHeaderController".toClassOrNull()?.resolve()?.firstFieldOrNull {
                name = "notificationBigTime"
            }?.toTyped<TextView>()
            resolve().firstMethodOrNull {
                name = "updateWeight"
            }?.hook {
                val ori = proceed()
                val progress = (getArg(0) as? Float)?.coerceIn(0.0f, 1.0f)
                val config = clockStyleConfig
                if (progress == null || config == null || !(config.clock.enabled || config.bigTime.enabled)) return@hook result(ori)
                val headerController = fldHeaderControllerLazy?.get(thisObject)?.let {
                    metGet?.invoke(it)
                }
                val notificationBigTime = headerController?.let { fldNotificationBigTime?.get(it) }
                if (notificationBigTime != null) {
                    val start = config.clock.effectiveValue
                    val end = config.bigTime.effectiveValue
                    val fraction = (progress * 2f).coerceIn(0f, 1f)
                    val weight = if (fraction == 1f) {
                        end
                    } else {
                        start + (((end - start) * fraction) / 10).toInt() * 10
                    }
                    notificationBigTime.typeface = getTypeface(weight)
                }
                result(ori)
            }
        }
        "com.android.systemui.statusbar.policy.MiuiStatusBarClockController".toClassOrNull()?.apply {
            val mClockListeners = resolve().firstFieldOrNull {
                name = "mClockListeners"
            }?.toTyped<List<*>>()
            resolve().firstMethodOrNull {
                name {
                    it.startsWith("onMiuiThemeChanged")
                }
            }?.hook {
                val ori = proceed()
                val config = clockStyleConfig?.clock
                if (config == null || !config.enabled) return@hook result(ori)
                mClockListeners?.get(thisObject)?.forEach { listener ->
                    if (listener is TextView) {
                        listener.typeface = config.getTypeface()
                    }
                }
                result(ori)
            }
        }
        "com.android.systemui.qs.MiuiNotificationHeaderView".toClassOrNull()?.apply {
            val mDateView = resolve().firstFieldOrNull {
                name = "mDateView"
            }?.toTyped<TextView>()
//            val usingMiPro = resolve().firstFieldOrNull {
//                name = "usingMiPro"
//            }?.toTyped<Boolean>()
            val mBigTime = resolve().firstFieldOrNull {
                name = "mBigTime"
            }?.toTyped<TextView>()
            resolve().firstMethodOrNull {
                name {
                    it.startsWith("updateResources")
                }
            }?.hook {
                val ori = proceed()
                val config = clockStyleConfig
                if (config == null || !config.modifyFontWeight) return@hook result(ori)
                if (config.dateTime.enabled) {
                    mDateView?.get(thisObject)?.typeface = config.dateTime.getTypeface()
                }
                if (config.clock.enabled || config.bigTime.enabled) {
//                    usingMiPro?.set(thisObject, true)
                    mBigTime?.get(thisObject)?.typeface = config.bigTime.getTypeface()
                }
                result(ori)
            }
        }
    }

    override fun onStop() {

    }

    private fun checkState() {
        val newConfig = ClockStyleConfig.getCurrentConfig()
        clockStyleConfig = newConfig
        updateSelfState(newConfig.effective)
    }

    private fun TextView.applyCustomStatusBarClockSize(clockSize: FontSizeConfig, postIfUnavailable: Boolean = true) {
        if (!clockSize.enabled || (id != clock && id != pad_clock && id != keyguard_clock)) return

        setTextSize(TypedValue.COMPLEX_UNIT_DIP, clockSize.effectiveValue)

        val params = layoutParams as? ViewGroup.MarginLayoutParams
        if (params == null) {
            if (postIfUnavailable) {
                post {
                    applyCustomStatusBarClockSize(clockSize = clockSize, postIfUnavailable = false)
                }
            }
            return
        }

        val fm = paint.fontMetrics
        val verticalOffset = (
                (fm.top + fm.bottom) - (fm.ascent + fm.descent)
                ).div(2f).roundToInt()

        val (originalTopMargin, originalBottomMargin) = this.originalMargins ?: Pair(params.topMargin,params.bottomMargin).also {
            this.originalMargins = it
        }

        d { "verticalOffset $verticalOffset height ${params.height}" }

//        params.height = 20.dp(context)
        params.topMargin = originalTopMargin + verticalOffset
        params.bottomMargin = originalBottomMargin - verticalOffset
        layoutParams = params
    }
}
