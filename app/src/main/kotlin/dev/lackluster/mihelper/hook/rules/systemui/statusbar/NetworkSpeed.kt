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

import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.hyperx.ui.preference.core.PreferenceKey
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.StatusBar.Font
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.StatusBar.IconDetail
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.TextAppearance_StatusBar_NetWorkSpeedNumber
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getTypeface
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat.collectFlow
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.factory.dpFloat
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.ceil
import com.highcapable.kavaref.extension.makeAccessible
import com.highcapable.kavaref.extension.isNotSubclassOf
import com.highcapable.kavaref.extension.classOf
import com.highcapable.kavaref.extension.isSubclassOf

object NetworkSpeed : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true

    private const val SAMPLE_MESSAGE = 200001
    private const val UPDATE_TEXT_MESSAGE = 100004
    private const val NATIVE_SAMPLE_INTERVAL_MS = 4000L

    private class ViewState {
        var observing = false
        var subscription: Any? = null
        var config: NetworkSpeedConfig? = null
        var originalLayout: Pair<FrameLayout.LayoutParams, FrameLayout.LayoutParams>? = null
        var styled = false
        var splitText = false
    }

    private class Run(val activation: Long, customizesSampling: Boolean) {
        @Volatile var sampling = if (customizesSampling) Sampling() else null
        val sampleToken = Any()
        var viewsReady = false
    }

    private data class Counters(val time: Long, val tx: Long, val rx: Long)
    private data class Speed(val tx: Long = 0, val rx: Long = 0)
    private data class Sample(val totalBytes: Long, val speed: Speed)

    private class Sampling {
        private val previous = WeakHashMap<Any, Counters>()
        var latest = Speed() // 主线程

        @Synchronized
        fun read(controller: Any, reset: Boolean): Sample? {
            val time = SystemClock.elapsedRealtime()
            val totalTx = TrafficStats.getTotalTxBytes()
            val totalRx = TrafficStats.getTotalRxBytes()
            if (totalTx < 0 || totalRx < 0) {
                previous.remove(controller)
                return null
            }
            val tx = (totalTx - TrafficStats.getTxBytes("lo").coerceAtLeast(0L)).coerceAtLeast(0L)
            val rx = (totalRx - TrafficStats.getRxBytes("lo").coerceAtLeast(0L)).coerceAtLeast(0L)
            val last = previous.put(controller, Counters(time, tx, rx))
            val speed = if (reset || last == null || time <= last.time) {
                Speed()
            } else {
                val elapsed = time - last.time
                Speed(
                    tx = (tx - last.tx).coerceAtLeast(0L) * 1000L / elapsed,
                    rx = (rx - last.rx).coerceAtLeast(0L) * 1000L / elapsed,
                )
            }
            return Sample(tx + rx, speed)
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val configFlow by lazy { MutableStateFlowCompat<NetworkSpeedConfig>(null) }
    private val views = WeakHashMap<View, ViewState>()
    private val reloadConfigTask = Runnable { reloadConfig() }
    @Volatile private var config: NetworkSpeedConfig? = null
    @Volatile private var activeRun: Run? = null

    private val viewClass by "com.android.systemui.statusbar.views.NetworkSpeedView".lazyClassOrNull()
    private val numberText by lazy {
        viewClass?.resolve()?.firstFieldOrNull { name = "mNetworkSpeedNumberText" }?.toTyped<TextView>()
    }
    private val unitText by lazy {
        viewClass?.resolve()?.firstFieldOrNull { name = "mNetworkSpeedUnitText" }?.toTyped<TextView>()
    }
    private val visibleByController by lazy {
        viewClass?.resolve()?.firstFieldOrNull { name = "mVisibleByController" }?.toTyped<Boolean>()
    }
    private val blocked by lazy {
        viewClass?.resolve()?.firstFieldOrNull { name = "mBlocked" }?.toTyped<Boolean>()
    }
    private val updateResources by lazy { viewClass?.findViewMethod("updateResources") }
    private val updateNetworkSpeed by lazy { viewClass?.findViewMethod("updateNetworkSpeed") }
    private val getNetworkSpeedWidth by lazy { viewClass?.findViewMethod("getNetworkSpeedWidth") }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            val run = activeRun ?: return
            val state = remember(view)
            if (run.viewsReady && isCurrentActivation(run.activation)) collectConfig(view, state, run)
        }

        override fun onViewDetachedFromWindow(view: View) {
            clearSubscription(remember(view))
        }
    }

    override fun onInit() {
        viewClass?.declaredConstructors?.asIterable()?.hookAll(id = "network-speed.capture-view") {
            val original = proceed()
            (thisObject as? View)?.let { remember(it) }
            result(original)
        }
        viewClass?.findViewMethod("onFinishInflate")?.hook(id = "network-speed.inflated-view") {
            val original = proceed()
            val view = thisObject as? View
            if (view != null) {
                remember(view)
                if (Looper.myLooper() == Looper.getMainLooper()) observeView(view)
                else mainHandler.post { observeView(view) }
            }
            result(original)
        }
        reloadConfig()
        NetworkSpeedConfig.observedPreferences.forEach { preference ->
            registerDisposeCleanup(preference.observe(false) {
                mainHandler.removeCallbacks(reloadConfigTask)
                mainHandler.post(reloadConfigTask)
            })
        }
        // 覆盖首次读取与注册监听之间的偏好变化。
        mainHandler.post(reloadConfigTask)
        registerDisposeCleanup { mainHandler.removeCallbacks(reloadConfigTask) }
    }

    private fun reloadConfig() {
        if (!isActive) return
        val previous = config
        val updated = NetworkSpeedConfig.getCurrentConfig()
        if (updated == previous) return
        if (updated.customizesSampling != previous?.customizesSampling) {
            activeRun?.sampling = if (updated.customizesSampling) Sampling() else null
        }
        config = updated
        updateSelfState(updated.customizesView || updated.customizesSampling)
        configFlow.setValue(updated)
        // 宿主的 Flow 适配不可用时，仍在主线程更新已绑定的 View。
        val run = activeRun ?: return
        if (previous != null && Looper.myLooper() == Looper.getMainLooper() && run.viewsReady &&
            isCurrentActivation(run.activation)
        ) {
            knownViews().forEach { view ->
                val state = remember(view)
                if (state.observing && view.isAttachedToWindow && state.subscription == null) {
                    refreshView(view, state, updated)
                }
            }
        }
    }

    override fun onStart() {
        val run = Run(captureActivation(), config?.customizesSampling == true)
        activeRun = run
        installViewHooks(run)
        installSamplingHooks(run)
        mainHandler.post {
            if (!isCurrentActivation(run.activation)) return@post
            // 换代时旧实例的主线程恢复先入队，再允许新实例修改 View。
            run.viewsReady = true
            knownViews().forEach(::observeView)
        }
    }

    override fun onStop() {
        val run = activeRun ?: return
        activeRun = null
        mainHandler.removeCallbacksAndMessages(run)
        mainHandler.post {
            knownViews().forEach { view ->
                runCatching {
                    val state = remember(view)
                    try {
                        if (state.observing) view.removeOnAttachStateChangeListener(attachListener)
                        state.observing = false
                        clearSubscription(state)
                    } finally {
                        restoreView(view, state)
                    }
                }.onFailure { e(it) { "Failed to restore the network speed view" } }
            }
        }
    }

    override fun onSaveReloadState(): Any = ArrayList(knownViews().map { WeakReference(it) })

    override fun onRestoreReloadState(state: Any?) {
        (state as? List<*>)?.forEach { reference ->
            ((reference as? WeakReference<*>)?.get() as? View)?.let { remember(it) }
        }
    }

    private fun remember(view: View): ViewState = synchronized(views) { views.getOrPut(view, ::ViewState) }

    private fun knownViews(): List<View> = synchronized(views) { views.keys.toList() }

    private fun observeView(view: View) {
        val run = activeRun ?: return
        if (!run.viewsReady || !isCurrentActivation(run.activation) ||
            numberText?.get(view) == null || unitText?.get(view) == null
        ) return
        val state = remember(view)
        if (state.observing) return
        state.observing = true
        view.addOnAttachStateChangeListener(attachListener)
        if (view.isAttachedToWindow) collectConfig(view, state, run)
    }

    private fun collectConfig(view: View, state: ViewState, run: Run) {
        if (state.subscription != null) return
        config?.let { refreshView(view, state, it) }
        state.subscription = runCatching {
            view.collectFlow(configFlow, FlowCompat.MainDispatcher) {
                if (view.isAttachedToWindow && isCurrentActivation(run.activation)) {
                    // 订阅可能晚于下一次配置更新执行。
                    config?.let { refreshView(view, state, it) }
                }
            }
        }.onFailure { e(it) { "Failed to collect network speed preferences" } }.getOrNull()
    }

    private fun clearSubscription(state: ViewState) {
        val subscription = state.subscription
        state.subscription = null
        state.config = null
        FlowCompat.dispose(subscription)
    }

    private fun refreshView(view: View, state: ViewState, updated: NetworkSpeedConfig) {
        val previous = state.config
        state.config = updated
        if (previous?.copy(refreshIntervalSeconds = updated.refreshIntervalSeconds) == updated) return
        if (updated.customizesView || state.styled || state.splitText) {
            runCatching {
                updateResources?.invoke(view)
                view.requestLayout()
            }.onFailure { e(it) { "Failed to update network speed resources" } }
        }
    }

    private fun installViewHooks(run: Run) {
        updateResources?.hook(id = "network-speed.resources") {
            val view = thisObject as? View ?: return@hook result(proceed())
            if (!run.viewsReady || !isCurrentActivation(run.activation)) return@hook result(proceed())
            val state = remember(view)
            restoreLayout(view, state)
            val original = proceed()
            val current = config
            if (current != null && isCurrentActivation(run.activation)) {
                applyAppearance(view, state, current)
                if (state.originalLayout != null) {
                    renderSplitText(view, state, current, run.sampling?.latest ?: Speed())
                } else if (state.splitText) {
                    redrawNativeText(view, state)
                }
            }
            result(original)
        }
        updateNetworkSpeed?.hook(id = "network-speed.text") {
            val original = proceed()
            val view = thisObject as? View
            val current = config
            if (view != null && run.viewsReady && current?.isSeparate == true &&
                isCurrentActivation(run.activation)
            ) {
                val state = remember(view)
                renderSplitText(view, state, current, run.sampling?.latest ?: Speed())
            }
            result(original)
        }
        getNetworkSpeedWidth?.hook(id = "network-speed.width") {
            val view = thisObject as? View ?: return@hook result(proceed())
            val current = config ?: return@hook result(proceed())
            if (!isCurrentActivation(run.activation) || !current.isSeparate ||
                remember(view).originalLayout == null
            ) return@hook result(proceed())
            val padding = view.paddingStart + view.paddingEnd
            if (view.width != padding) return@hook result(view.width)
            val number = numberText?.get(view) ?: return@hook result(proceed())
            val unit = unitText?.get(view) ?: return@hook result(proceed())
            val tx = number.paint.measureText(formatSpeed(0L, true, current) + " ")
            val rx = unit.paint.measureText(formatSpeed(0L, false, current) + " ")
            result(padding + ceil(maxOf(tx, rx)).toInt())
        }
    }

    private fun applyAppearance(view: View, state: ViewState, current: NetworkSpeedConfig) {
        state.styled = false
        if (!current.customizesView) return
        val number = numberText?.get(view) ?: return
        val unit = unitText?.get(view) ?: return
        if (current.isSeparate) {
            val numberLayout = number.layoutParams as? FrameLayout.LayoutParams ?: return
            val unitLayout = unit.layoutParams as? FrameLayout.LayoutParams ?: return
            if (updateNetworkSpeed == null || TextAppearance_StatusBar_NetWorkSpeedNumber == 0) return
            state.originalLayout = numberLayout to unitLayout
            val translation = 4.dpFloat(view.context) * current.scale
            styleSplitLine(number, numberLayout, -translation, current.separateFontWeight)
            styleSplitLine(unit, unitLayout, translation, current.separateFontWeight)
        } else {
            current.numberFontWeight?.let { number.typeface = getTypeface(it) }
            current.unitFontWeight?.let { unit.typeface = getTypeface(it) }
            number.translationY *= current.scale
            unit.translationY *= current.scale
        }
        if (current.scale != 1f) {
            number.setTextSize(TypedValue.COMPLEX_UNIT_PX, number.textSize * current.scale)
            unit.setTextSize(TypedValue.COMPLEX_UNIT_PX, unit.textSize * current.scale)
        }
        state.styled = true
    }

    private fun styleSplitLine(
        text: TextView,
        layout: FrameLayout.LayoutParams,
        translation: Float,
        weight: Int?,
    ) {
        val oriColor = text.textColors
        text.setTextAppearance(TextAppearance_StatusBar_NetWorkSpeedNumber)
        text.translationY = translation
        text.layoutParams = FrameLayout.LayoutParams(layout).apply {
            width = FrameLayout.LayoutParams.WRAP_CONTENT
            height = FrameLayout.LayoutParams.WRAP_CONTENT
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        text.setTextColor(oriColor)
        weight?.let { text.typeface = getTypeface(it) }
    }

    private fun restoreLayout(view: View, state: ViewState) {
        val (number, unit) = state.originalLayout ?: return
        state.originalLayout = null
        numberText?.get(view)?.layoutParams = number
        unitText?.get(view)?.layoutParams = unit
    }

    private fun redrawNativeText(view: View, state: ViewState) {
        updateNetworkSpeed?.invoke(view)
        state.splitText = false
    }

    private fun restoreView(view: View, state: ViewState) {
        val needsRefresh = state.styled || state.originalLayout != null
        if (!needsRefresh && !state.splitText) return
        restoreLayout(view, state)
        if (needsRefresh) updateResources?.invoke(view)
        if (state.splitText) redrawNativeText(view, state)
        state.styled = false
        view.requestLayout()
    }

    private fun renderSplitText(view: View, state: ViewState, current: NetworkSpeedConfig, speed: Speed) {
        if (state.originalLayout == null || visibleByController?.get(view) == false ||
            blocked?.get(view) == true
        ) return
        val number = numberText?.get(view) ?: return
        val unit = unitText?.get(view) ?: return
        val tx = formatSpeed(speed.tx, true, current)
        val rx = formatSpeed(speed.rx, false, current)
        val txText = "$tx "
        val rxText = "$rx "
        if (!TextUtils.equals(number.text, txText)) number.text = txText
        if (!TextUtils.equals(unit.text, rxText)) unit.text = rxText
        val description = "$tx $rx"
        if (!TextUtils.equals(view.contentDescription, description)) view.contentDescription = description
        state.splitText = true
    }

    private fun installSamplingHooks(run: Run) {
        val controllerClass = "com.android.systemui.statusbar.policy.NetworkSpeedController".toClassOrNull() ?: return
        val backgroundHandler = controllerClass.resolve().firstFieldOrNull { name = "mBgHandler" } ?: return
        val handlerType = backgroundHandler.self.type
        if (handlerType isNotSubclassOf classOf<Handler>()) return
        val handlerClass = if (handlerType != classOf<Handler>()) handlerType else {
            // 旧版的字段签名可能只声明为 Handler。
            (1..9).firstNotNullOfOrNull { suffix ->
                $$"$${controllerClass.name}$$$suffix".toClassOrNull()?.takeIf {
                    it isSubclassOf classOf<Handler>()
                }
            } ?: return
        }
        val handleMessage = handlerClass.resolve().firstMethodOrNull {
            name = "handleMessage"
            parameters(Message::class)
        } ?: return
        val owner = handlerClass.resolve().firstFieldOrNull { type(controllerClass) }?.toTyped<Any>() ?: return
        val controllerHandler = backgroundHandler.toTyped<Handler>()
        val textHandler = controllerClass.resolve().firstFieldOrNull { name = "mHandler" }?.toTyped<Handler>() ?: return
        val lastNativeTime = controllerClass.resolve().firstFieldOrNull { name = "mLastTime" }?.toTyped<Long>()
        val totalNativeBytes = controllerClass.resolve().firstFieldOrNull { name = "mTotalBytes" }?.toTyped<Long>()
        val statusBarHidden = controllerClass.resolve().firstFieldOrNull { name = "mIsStatusBarHidden" }?.toTyped<Boolean>()
        val networkSpeedState = controllerClass.resolve().firstFieldOrNull { name = "mNetworkSpeedState" }
        val controllerState = networkSpeedState?.toTyped<Any>()
        val networkSpeedVisible = networkSpeedState?.self?.type?.resolve()
            ?.firstFieldOrNull { name = "visible" }?.toTyped<Boolean>()

        fun isHidden(controller: Any): Boolean {
            return statusBarHidden?.get(controller) == true ||
                controllerState?.get(controller)?.let { networkSpeedVisible?.get(it) } == false
        }

        handleMessage.hook(id = "network-speed.sample") {
            val current = config ?: return@hook result(proceed())
            if (!isCurrentActivation(run.activation) || !current.customizesSampling ||
                (getArg(0) as? Message)?.what != SAMPLE_MESSAGE
            ) {
                return@hook result(proceed())
            }
            val handler = thisObject as? Handler ?: return@hook result(proceed())
            val controller = owner.get(handler) ?: return@hook result(proceed())
            if (handler !== controllerHandler.get(controller)) return@hook result(proceed())
            val delivery = textHandler.get(controller) ?: return@hook result(proceed())
            val sampling = run.sampling ?: return@hook result(proceed())
            if (isHidden(controller)) return@hook result(null)

            val sample = runCatching { sampling.read(controller, lastNativeTime?.get(controller) == 0L) }
                .onFailure { e(it) { "Failed to sample network speed" } }
                .getOrNull() ?: return@hook result(proceed())
            if (!isCurrentActivation(run.activation) || run.sampling !== sampling) {
                return@hook result(proceed())
            }
            if (isHidden(controller)) return@hook result(null)

            // 接管后台采样。保留宿主的基线和 Long 消息，卸载后宿主可继续处理队列。
            lastNativeTime?.set(controller, System.currentTimeMillis())
            totalNativeBytes?.set(controller, sample.totalBytes)
            val speed = sample.speed
            delivery.obtainMessage(UPDATE_TEXT_MESSAGE, speed.tx + speed.rx).sendToTarget()

            // 只撤销本轮功能投递的消息，保留宿主因可见性变化投递的即时采样。
            handler.removeMessages(SAMPLE_MESSAGE, run.sampleToken)
            if (!isHidden(controller) && !handler.hasMessages(SAMPLE_MESSAGE)) {
                val delay = config?.refreshIntervalSeconds?.times(1000L) ?: NATIVE_SAMPLE_INTERVAL_MS
                handler.sendMessageDelayed(handler.obtainMessage(SAMPLE_MESSAGE, run.sampleToken), delay)
                if (isHidden(controller)) handler.removeMessages(SAMPLE_MESSAGE, run.sampleToken)
            }

            if (current.isSeparate) {
                mainHandler.postAtTime({
                    val latestConfig = config
                    if (isCurrentActivation(run.activation) && run.sampling === sampling &&
                        latestConfig?.isSeparate == true && !isHidden(controller)
                    ) {
                        sampling.latest = speed
                        if (run.viewsReady) knownViews().forEach { view ->
                            if (view.isAttachedToWindow) renderSplitText(view, remember(view), latestConfig, speed)
                        }
                    }
                }, run, SystemClock.uptimeMillis())
            }
            result(null)
        }
    }

    private fun Class<*>.findViewMethod(name: String): Method? {
        return resolve().firstMethodOrNull {
            name { it == name || it.startsWith("$name$") }
            parameterCount = 0
        }?.self?.apply { makeAccessible() }
    }

    private fun formatSpeed(bytesPerSecond: Long, upload: Boolean, current: NetworkSpeedConfig): String {
        val speed = bytesPerSecond / 1024.0f
        val unitMega = speed > 999.0f
        val number = if (unitMega) speed / 1024.0f else speed
        val arrow = when (current.mode) {
            2 -> if (upload) "↑" else "↓"
            3 -> if (upload) "▲" else "▼"
            4 -> when {
                speed == 0.0f -> if (upload) "△" else "▽"
                else -> if (upload) "▲" else "▼"
            }
            else -> null
        }
        return buildString {
            append(
                when {
                    number < 10.0f -> "%.2f".format(number)
                    number < 100.0f -> "%.1f".format(number)
                    else -> "%.0f".format(number)
                }
            )
            append(if (unitMega) "M" else "K")
            when (current.unitMode) {
                1 -> append("B")
                2 -> append("B/s")
            }
            arrow?.let { append(it) }
        }
    }
}

internal data class NetworkSpeedConfig(
    val mode: Int,
    val unitMode: Int,
    val refreshIntervalSeconds: Int?,
    val scale: Float,
    val numberFontWeight: Int?,
    val unitFontWeight: Int?,
    val separateFontWeight: Int?,
) {
    val isSeparate: Boolean get() = mode != 0
    val customizesView: Boolean
        get() = isSeparate || scale != 1.0f || numberFontWeight != null || unitFontWeight != null
    val customizesSampling: Boolean get() = isSeparate || refreshIntervalSeconds != 4

    companion object {
        val observedPreferences: List<PreferenceKey<*>> = listOf(
            IconDetail.NET_SPEED_MODE,
            IconDetail.NET_SPEED_UNIT_MODE,
            IconDetail.NET_SPEED_REFRESH,
            IconDetail.NET_SPEED_SCALE,
            Font.CUSTOM_NET_SPEED_NUMBER,
            Font.NET_SPEED_NUMBER_WEIGHT,
            Font.CUSTOM_NET_SPEED_UNIT,
            Font.NET_SPEED_UNIT_WEIGHT,
            Font.CUSTOM_NET_SPEED_SEPARATE,
            Font.NET_SPEED_SEPARATE_WEIGHT,
        )

        fun getCurrentConfig(): NetworkSpeedConfig {
            return NetworkSpeedConfig(
                mode = IconDetail.NET_SPEED_MODE.get(),
                unitMode = IconDetail.NET_SPEED_UNIT_MODE.get(),
                refreshIntervalSeconds = IconDetail.NET_SPEED_REFRESH.get().takeIf { it in 1..6 },
                scale = IconDetail.NET_SPEED_SCALE.get(),
                numberFontWeight = readFontWeight(Font.CUSTOM_NET_SPEED_NUMBER, Font.NET_SPEED_NUMBER_WEIGHT),
                unitFontWeight = readFontWeight(Font.CUSTOM_NET_SPEED_UNIT, Font.NET_SPEED_UNIT_WEIGHT),
                separateFontWeight = readFontWeight(Font.CUSTOM_NET_SPEED_SEPARATE, Font.NET_SPEED_SEPARATE_WEIGHT),
            )
        }

        private fun readFontWeight(enabled: PreferenceKey<Boolean>, weight: PreferenceKey<Int>): Int? {
            return if (enabled.get()) weight.get().takeIf { it in 1..1000 } else null
        }
    }
}
