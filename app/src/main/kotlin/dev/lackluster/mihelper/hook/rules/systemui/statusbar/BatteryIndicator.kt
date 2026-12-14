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

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.view.updatePaddingRelative
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.hyperx.ui.preference.core.PreferenceKey
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.PERCENT_MARK_STYLE_DEFAULT
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.PERCENT_MARK_STYLE_DIGITAL
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.PERCENT_MARK_STYLE_HIDDEN
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.StatusBar.Font
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.StatusBar.IconDetail
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiBatteryMeterView
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getTypeface
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat.collectFlow
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.factory.dp
import dev.lackluster.mihelper.utils.factory.dpFloat
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import androidx.core.view.isGone

object BatteryIndicator : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true

    private data class Config(
        val hideChargeOut: Boolean,
        val percentMarkStyle: Int,
        val paddingStart: Float?,
        val paddingEnd: Float?,
        val percentInSize: Float?,
        val percentOutSize: Float?,
        val percentInWeight: Int?,
        val percentOutWeight: Int?,
        val percentMarkWeight: Int?,
        val fontPath: String,
    ) {
        val customizesMeter: Boolean
            get() = hideChargeOut || paddingStart != null || percentMarkStyle != PERCENT_MARK_STYLE_DEFAULT ||
                percentOutSize != null || percentOutWeight != null || percentMarkWeight != null
        val customizesHollow: Boolean get() = percentInSize != null || percentInWeight != null

        companion object {
            val observedPreferences: List<PreferenceKey<*>> = listOf(
                IconDetail.HIDE_BATTERY_CHARGE_OUT,
                IconDetail.BATTERY_PERCENT_MARK_STYLE,
                IconDetail.CUSTOM_BATTERY_PADDING_HORIZON,
                IconDetail.BATTERY_PADDING_START_VAL,
                IconDetail.BATTERY_PADDING_END_VAL,
                IconDetail.CUSTOM_BATTERY_PERCENT_IN_SIZE,
                IconDetail.BATTERY_PERCENT_IN_SIZE_VAL,
                IconDetail.CUSTOM_BATTERY_PERCENT_OUT_SIZE,
                IconDetail.BATTERY_PERCENT_OUT_SIZE_VAL,
                Font.CUSTOM_BATTERY_PERCENTAGE_IN,
                Font.BATTERY_PERCENTAGE_IN_WEIGHT,
                Font.CUSTOM_BATTERY_PERCENTAGE_OUT,
                Font.BATTERY_PERCENTAGE_OUT_WEIGHT,
                Font.CUSTOM_BATTERY_PERCENTAGE_MARK,
                Font.BATTERY_PERCENTAGE_MARK_WEIGHT,
                Font.FONT_PATH_ORIGINAL,
            )

            fun read(): Config {
                val customPadding = IconDetail.CUSTOM_BATTERY_PADDING_HORIZON.get()
                return Config(
                    hideChargeOut = IconDetail.HIDE_BATTERY_CHARGE_OUT.get(),
                    percentMarkStyle = IconDetail.BATTERY_PERCENT_MARK_STYLE.get().takeIf {
                        it == PERCENT_MARK_STYLE_DIGITAL || it == PERCENT_MARK_STYLE_HIDDEN
                    } ?: PERCENT_MARK_STYLE_DEFAULT,
                    paddingStart = IconDetail.BATTERY_PADDING_START_VAL.get().takeIf { customPadding },
                    paddingEnd = IconDetail.BATTERY_PADDING_END_VAL.get().takeIf { customPadding },
                    percentInSize = IconDetail.BATTERY_PERCENT_IN_SIZE_VAL.get()
                        .takeIf { IconDetail.CUSTOM_BATTERY_PERCENT_IN_SIZE.get() && it > 0 },
                    percentOutSize = IconDetail.BATTERY_PERCENT_OUT_SIZE_VAL.get()
                        .takeIf { IconDetail.CUSTOM_BATTERY_PERCENT_OUT_SIZE.get() && it > 0 },
                    percentInWeight = Font.BATTERY_PERCENTAGE_IN_WEIGHT.get()
                        .takeIf { Font.CUSTOM_BATTERY_PERCENTAGE_IN.get() && it in 1..1000 },
                    percentOutWeight = Font.BATTERY_PERCENTAGE_OUT_WEIGHT.get()
                        .takeIf { Font.CUSTOM_BATTERY_PERCENTAGE_OUT.get() && it in 1..1000 },
                    percentMarkWeight = Font.BATTERY_PERCENTAGE_MARK_WEIGHT.get()
                        .takeIf { Font.CUSTOM_BATTERY_PERCENTAGE_MARK.get() && it in 1..1000 },
                    fontPath = Font.FONT_PATH_ORIGINAL.get(),
                )
            }
        }
    }

    // Per-activation state is owned by the main thread.
    private class Run(val activation: Long) {
        var ready = false
        val views = WeakHashMap<View, ViewState>()
    }

    private class ViewState(hollowIcon: View?) {
        val hollowView = hollowIcon?.let { WeakReference(it) }
        var subscription: Any? = null
        val meter = Appearance()
        val hollow = Appearance()
    }

    private class Appearance {
        var appliedConfig: Config? = null
        val undo = mutableListOf<() -> Unit>()

        fun <T : Any> save(target: T, restore: (T) -> Unit) {
            val reference = WeakReference(target)
            undo += { reference.get()?.let(restore) }
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val configFlow by lazy { MutableStateFlowCompat<Config>(null) }
    private val reloadConfigTask = Runnable { reloadConfig() }
    private val knownViews = WeakHashMap<View, Unit>()
    @Volatile private var config: Config? = null
    @Volatile private var activeRun: Run? = null

    private val hollowClass by "com.android.systemui.statusbar.views.MiuiHollowBatteryMeterIconView".lazyClassOrNull()
    private val mBatteryPercentMarkView by lazy {
        clzMiuiBatteryMeterView?.resolve()?.firstFieldOrNull { name = "mBatteryPercentMarkView" }?.toTyped<TextView>()
    }
    private val mBatteryPercentView by lazy {
        clzMiuiBatteryMeterView?.resolve()?.firstFieldOrNull { name = "mBatteryPercentView" }?.toTyped<TextView>()
    }
    private val mBatteryChargingView by lazy {
        clzMiuiBatteryMeterView?.resolve()?.firstFieldOrNull { name = "mBatteryChargingView" }?.toTyped<View>()
    }
    private val mHollowBatteryIconView by lazy {
        clzMiuiBatteryMeterView?.resolve()?.firstFieldOrNull { name = "mHollowBatteryIconView" }?.toTyped<View>()
    }
    private val textPaint by lazy {
        hollowClass?.resolve()?.firstFieldOrNull { name = "textPaint" }?.toTyped<Paint>()
    }
    private val hollowTextPaint by lazy {
        hollowClass?.resolve()?.firstFieldOrNull { name = "hollowTextPaint" }?.toTyped<Paint>()
    }

    override fun onInit() {
        clzMiuiBatteryMeterView?.declaredConstructors?.asIterable()?.hookAll(id = "battery-indicator.capture-meter") {
            val original = proceed()
            capture(thisObject as? View)
            result(original)
        }
        reloadConfig()
        Config.observedPreferences.forEach { preference ->
            registerDisposeCleanup(preference.observe(false) {
                if (isActive) {
                    mainHandler.removeCallbacks(reloadConfigTask)
                    mainHandler.post(reloadConfigTask)
                }
            })
        }
        registerDisposeCleanup { mainHandler.removeCallbacks(reloadConfigTask) }
        // Recheck preferences changed between the initial read and listener registration.
        mainHandler.post(reloadConfigTask)
    }

    private fun capture(view: View?) {
        if (view == null || !isActive || !remember(view)) return
        val run = activeRun ?: return
        // Constructor chains may still be initializing the view.
        mainHandler.postAtTime({ observeView(run, view) }, run, SystemClock.uptimeMillis())
    }

    private fun remember(view: View): Boolean = synchronized(knownViews) {
        knownViews.put(view, Unit) == null
    }

    private fun currentViews(): List<View> = synchronized(knownViews) { knownViews.keys.toList() }

    private fun reloadConfig() {
        if (!isActive) return
        val updated = Config.read()
        if (updated == config) return
        config = updated
        updateSelfState(updated.customizesMeter || updated.customizesHollow)
        if (!isActive) return
        val published = runCatching { configFlow.setValue(updated) }
            .onFailure { e(it) { "Failed to publish battery indicator preferences" } }
        val run = activeRun ?: return
        if (canRender(run)) {
            // Some SystemUI versions do not expose the host View flow collector.
            run.views.toMap().forEach { (view, state) ->
                if (state.subscription == null || published.isFailure) {
                    refreshView(view, state, updated)
                }
            }
        }
    }

    override fun onStart() {
        val run = Run(captureActivation())
        activeRun = run
        clzMiuiBatteryMeterView?.resolve()?.apply {
            firstMethodOrNull {
                name = "updateAll"
                parameterCount = 0
            }?.self?.hookAppearance(run, "battery-indicator.update-all")
            firstMethodOrNull {
                name = "onChanged"
                parameters(Boolean::class)
            }?.self?.hookAppearance(run, "battery-indicator.on-changed")
        }
        hollowClass?.resolve()?.firstMethodOrNull {
            name = "updateResources"
            parameterCount = 0
        }?.self?.hookAppearance(run, "battery-indicator.hollow-resources", hollow = true)

        mainHandler.postAtTime({
            if (!isCurrentActivation(run.activation)) return@postAtTime
            // The previous activation, including one from an older generation, queues cleanup first.
            run.ready = true
            currentViews().forEach { observeView(run, it) }
        }, run, SystemClock.uptimeMillis())
    }

    override fun onStop() {
        val run = activeRun ?: return
        activeRun = null
        mainHandler.removeCallbacksAndMessages(run)
        val cleanup = Runnable {
            run.views.toMap().forEach { (view, state) ->
                clearSubscription(state)
                restoreAppearance(view, state.meter)
                state.hollowView?.get()?.let { restoreAppearance(it, state.hollow) }
            }
            run.views.clear()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup.run() else mainHandler.post(cleanup)
    }

    override fun onSaveReloadState(): Any = ArrayList(currentViews().map { WeakReference(it) })

    override fun onRestoreReloadState(state: Any?) {
        (state as? List<*>)?.forEach { entry ->
            val view = (entry as? WeakReference<*>)?.get() as? View
            // The previous implementation also saved hollow views as separate entries.
            if (view != null && clzMiuiBatteryMeterView?.isInstance(view) == true) remember(view)
        }
    }

    private fun canRender(run: Run): Boolean = run.ready && isCurrentActivation(run.activation)

    private fun observeView(run: Run, view: View) {
        if (!canRender(run) || view in run.views) return
        val state = ViewState(mHollowBatteryIconView?.get(view))
        run.views[view] = state
        config?.let { refreshView(view, state, it) }
        val reference = WeakReference(view)
        state.subscription = runCatching {
            view.collectFlow(configFlow, FlowCompat.MainDispatcher) {
                val target = reference.get()
                if (target != null && canRender(run)) {
                    config?.let { refreshView(target, state, it) }
                }
            }
        }.onFailure { e(it) { "Failed to collect battery indicator preferences" } }.getOrNull()
    }

    private fun clearSubscription(state: ViewState) {
        val subscription = state.subscription
        state.subscription = null
        runCatching { FlowCompat.dispose(subscription) }
            .onFailure { e(it) { "Failed to dispose battery indicator preference collector" } }
    }

    private fun Method.hookAppearance(run: Run, id: String, hollow: Boolean = false) = hook(id = id) {
        val view = thisObject as? View
        if (view == null || Looper.myLooper() != Looper.getMainLooper() || !canRender(run)) {
            return@hook result(proceed())
        }
        val appearance = if (hollow) {
            generateSequence(view.parent) { it.parent }
                .filterIsInstance<View>()
                .firstNotNullOfOrNull { parent ->
                    run.views[parent]?.takeIf { it.hollowView?.get() === view }?.hollow
                }
        } else {
            run.views[view]?.meter
        } ?: return@hook result(proceed())
        // Let the host update its native styles before capturing the new baseline.
        restoreAppearance(view, appearance)
        val original = proceed()
        if (canRender(run)) {
            config?.let { refreshAppearance(view, appearance, it, hollow) }
        }
        result(original)
    }

    private fun refreshView(view: View, state: ViewState, current: Config) {
        refreshAppearance(view, state.meter, current, hollow = false)
        state.hollowView?.get()?.let { refreshAppearance(it, state.hollow, current, hollow = true) }
    }

    private fun refreshAppearance(view: View, appearance: Appearance, current: Config, hollow: Boolean) {
        if (appearance.appliedConfig == current) return
        restoreAppearance(view, appearance)
        runCatching {
            when {
                hollow && current.customizesHollow -> applyHollowAppearance(view, appearance, current)
                !hollow && current.customizesMeter -> applyMeterAppearance(view, appearance, current)
            }
            appearance.appliedConfig = current
        }.onFailure {
            restoreAppearance(view, appearance)
            e(it) { "Failed to apply battery indicator appearance" }
        }
    }

    private fun restoreAppearance(view: View, state: Appearance) {
        state.appliedConfig = null
        if (state.undo.isEmpty()) return
        val undo = state.undo.toList()
        state.undo.clear()
        undo.asReversed().forEach { restore ->
            runCatching(restore).onFailure { e(it) { "Failed to restore battery indicator appearance" } }
        }
        view.invalidate()
    }

    private fun applyMeterAppearance(view: View, state: Appearance, current: Config) {
        val start = current.paddingStart
        val end = current.paddingEnd
        if (start != null && end != null) {
            applyPadding(view, state, start.dp(view.context), end.dp(view.context))
        }
        if (current.hideChargeOut) {
            mBatteryChargingView?.get(view)?.let { hideChargingView(it, state) }
        }

        val number = mBatteryPercentView?.get(view)
        val mark = mBatteryPercentMarkView?.get(view)
        val sizePx = current.percentOutSize?.dpFloat(view.context)
        val digital = current.percentMarkStyle == PERCENT_MARK_STYLE_DIGITAL
        val numberTypeface = number?.typeface
        val numberSize = number?.textSize
        if (number != null) {
            applyTextStyle(number, state, sizePx, current.percentOutWeight?.let(::getTypeface))
        }
        if (mark != null) {
            if (digital) {
                applyPadding(mark, state, 0, 0, clearVertical = true)
            } else if (current.percentMarkStyle == PERCENT_MARK_STYLE_HIDDEN) {
                val visibility = mark.visibility
                state.save(mark) { if (it.isGone) it.visibility = visibility }
                mark.visibility = View.GONE
            }
            // Keep the host's colors and other TextAppearance attributes when matching the digits.
            applyTextStyle(
                mark,
                state,
                if (digital) sizePx ?: numberSize else null,
                current.percentMarkWeight?.let(::getTypeface) ?: numberTypeface.takeIf { digital },
            )
        }
    }

    private fun applyTextStyle(view: TextView, state: Appearance, sizePx: Float?, typeface: Typeface?) {
        if (sizePx != null) {
            val original = view.textSize
            state.save(view) {
                if (it.textSize == sizePx) it.setTextSize(TypedValue.COMPLEX_UNIT_PX, original)
            }
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx)
        }
        if (typeface != null) {
            val original = view.typeface
            state.save(view) { if (it.typeface == typeface) it.typeface = original }
            view.typeface = typeface
        }
    }

    private fun applyPadding(view: View, state: Appearance, start: Int, end: Int, clearVertical: Boolean = false) {
        val relative = view.isPaddingRelative
        val originalStart = if (relative) view.paddingStart else view.paddingLeft
        val originalEnd = if (relative) view.paddingEnd else view.paddingRight
        val top = view.paddingTop
        val bottom = view.paddingBottom
        state.save(view) { target ->
            val ownsHorizontal = if (clearVertical) {
                !target.isPaddingRelative && target.paddingLeft == start && target.paddingRight == end
            } else {
                target.isPaddingRelative && target.paddingStart == start && target.paddingEnd == end
            }
            val restoreTop = if (clearVertical && target.paddingTop == 0) top else target.paddingTop
            val restoreBottom = if (clearVertical && target.paddingBottom == 0) bottom else target.paddingBottom
            if (!ownsHorizontal && restoreTop == target.paddingTop && restoreBottom == target.paddingBottom) return@save
            val restoreRelative = if (ownsHorizontal) relative else target.isPaddingRelative
            if (restoreRelative) {
                target.setPaddingRelative(
                    if (ownsHorizontal) originalStart else target.paddingStart,
                    restoreTop,
                    if (ownsHorizontal) originalEnd else target.paddingEnd,
                    restoreBottom,
                )
            } else {
                target.setPadding(
                    if (ownsHorizontal) originalStart else target.paddingLeft,
                    restoreTop,
                    if (ownsHorizontal) originalEnd else target.paddingRight,
                    restoreBottom,
                )
            }
        }
        if (clearVertical) view.setPadding(start, 0, end, 0) else view.updatePaddingRelative(start = start, end = end)
    }

    private fun hideChargingView(view: View, state: Appearance) {
        val params = view.layoutParams ?: return
        val width = params.width
        val height = params.height
        state.save(view) { target ->
            if (target.layoutParams === params) {
                if (params.width == 0) params.width = width
                if (params.height == 0) params.height = height
                target.layoutParams = params
            }
        }
        params.width = 0
        params.height = 0
        view.layoutParams = params
    }

    private fun applyHollowAppearance(view: View, state: Appearance, current: Config) {
        val sizePx = current.percentInSize?.dpFloat(view.context)
        val typeface = current.percentInWeight?.let(::getTypeface)
        listOfNotNull(textPaint?.get(view), hollowTextPaint?.get(view)).forEach { paint ->
            if (sizePx != null) {
                val original = paint.textSize
                state.save(paint) { if (it.textSize == sizePx) it.textSize = original }
                paint.textSize = sizePx
            }
            if (typeface != null) {
                val original = paint.typeface
                state.save(paint) { if (it.typeface == typeface) it.typeface = original }
                paint.typeface = typeface
            }
        }
        view.invalidate()
    }
}
