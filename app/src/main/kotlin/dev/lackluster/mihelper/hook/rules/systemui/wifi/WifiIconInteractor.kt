package dev.lackluster.mihelper.hook.rules.systemui.wifi

import android.util.Pair
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat

sealed interface WifiSignalState {
    data object Hidden : WifiSignalState
    data class Visible(val level: Int) : WifiSignalState
}

object WifiIconInteractor {
    private var isBound = false
    private var isStarted = false

    val oriWifiIconFlow by lazy {
        MutableStateFlowCompat<Any>()
    }
    val proxyWifiSignal by lazy {
        MutableStateFlowCompat<WifiSignalState>(WifiSignalState.Hidden)
    }

    private val flowJobs: MutableList<Any?> = mutableListOf()

    var coroutineScope: Any? = null
        private set

    fun bind(
        coroutineScope: Any,
        oriWifiNetwork: Any,
    ) {
        if (isBound || isStarted) return
        this.coroutineScope = coroutineScope
        oriWifiIconFlow.of(oriWifiNetwork)
        isBound = true
    }

    fun start(
        configFlow: MutableStateFlowCompat<CustomWifiConfig>,
        valueMapper: (Any?) -> WifiSignalState
    ) {
        if (isStarted || !isBound) return
        flowJobs.forEach {
            FlowCompat.cancelJob(it)
        }
        flowJobs.clear()
        FlowCompat.combineFlows(
            coroutineScope,
            oriWifiIconFlow, null,
            configFlow, null,
            proxyWifiSignal
        ) { oriWifiIcon, config ->
            if (config.enabled) valueMapper(oriWifiIcon) else WifiSignalState.Hidden
        }.let { flowJobs.addAll(it) }
        isStarted = true
    }

    fun stop() {
        if (!isBound || !isStarted) return
        flowJobs.forEach {
            FlowCompat.cancelJob(it)
        }
        flowJobs.clear()
        isStarted = false
    }

    fun unBind(): Any? {
        if (!isBound || isStarted) return null
        this.coroutineScope = null
        val ori = oriWifiIconFlow.real
        oriWifiIconFlow.of(null)
        isBound = false
        return ori
    }
}
