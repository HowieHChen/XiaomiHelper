package dev.lackluster.mihelper.hook.rules.systemui.mobile

import android.os.Handler
import android.os.Looper
import android.telephony.SubscriptionManager
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat.collectFlow
import dev.lackluster.mihelper.hook.rules.systemui.compat.IStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat

internal object CellularIconInteractor {
    data class Icons(
        val stacked: CellularIconState,
        val standaloneType: CellularIconState,
        val sim1: CellularIconState,
        val sim2: CellularIconState,
    )

    private data class Binding(val scope: Any, val airplaneMode: Any, val defaultDataSubId: Any)

    private class Run(val onChanged: (Icons) -> Unit) {
        val jobs = mutableListOf<Any?>()
        var wifiJob: Any? = null
        var wifiSource: Any? = null
        var wifiAvailable = false
        var airplaneMode: Boolean? = null
        var defaultDataSubId: Int? = null
        var behavior: StackedMobileConfig.Behavior? = null
        var sim1 = defSimConnectionInfo
        var sim2 = defSimConnectionInfo
        var lastIcons: Icons? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var binding: Binding? = null
    private var run: Run? = null

    // Lifecycle and state updates run on the main thread.
    fun bind(scope: Any, airplaneMode: Any, defaultDataSubId: Any) {
        val previous = binding
        if (previous?.scope === scope && previous.airplaneMode === airplaneMode &&
            previous.defaultDataSubId === defaultDataSubId
        ) return
        stop()
        binding = Binding(scope, airplaneMode, defaultDataSubId)
    }

    // 每次启用创建新的 Run。已排队的收集回调通过 Run 的实例身份识别自己是否仍有效。
    fun start(configFlow: IStateFlowCompat<StackedMobileConfig>, onChanged: (Icons) -> Unit) {
        val sources = binding ?: return
        if (run != null) return
        val current = Run(onChanged)
        run = current
        current.jobs += collect(current, sources.scope, configFlow) { current.behavior = it.behavior }
        current.jobs += collect(
            current, sources.scope, ReadonlyStateFlowCompat<Boolean>().of(sources.airplaneMode)
        ) { current.airplaneMode = it }
        current.jobs += collect(
            current, sources.scope, ReadonlyStateFlowCompat<Int?>().of(sources.defaultDataSubId)
        ) { current.defaultDataSubId = it ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID }
    }

    // 一次更新两卡快照。Wi-Fi 可用性只收集一个宿主源，换源时取消旧收集。
    fun updateSims(sim1: SimConnectionInfo, sim2: SimConnectionInfo, wifiFlow: Any?) {
        val current = run ?: return
        current.sim1 = sim1
        current.sim2 = sim2
        if (current.wifiSource !== wifiFlow) {
            FlowCompat.cancelJob(current.wifiJob)
            current.wifiSource = wifiFlow
            current.wifiJob = null
            if (wifiFlow == null) {
                current.wifiAvailable = false
            } else {
                current.wifiJob = ReadonlyStateFlowCompat<Boolean>().of(wifiFlow).collectFlow(binding?.scope) { available ->
                    mainHandler.post {
                        if (run === current && current.wifiSource === wifiFlow) {
                            current.wifiAvailable = available
                            publish(current)
                        }
                    }
                }
            }
        }
        publish(current)
    }

    fun stop() {
        val current = run ?: return
        run = null
        current.jobs.forEach(FlowCompat::cancelJob)
        FlowCompat.cancelJob(current.wifiJob)
    }

    fun unbind() {
        stop()
        binding = null
    }

    private fun <T> collect(current: Run, scope: Any, flow: IStateFlowCompat<T>, update: (T) -> Unit): Any? {
        return flow.collectFlow(scope) { value ->
            mainHandler.post {
                if (run === current) {
                    update(value)
                    publish(current)
                }
            }
        }
    }

    // 全局输入收到首值后，从同一份 SIM 和偏好状态计算四个 slot。
    private fun publish(current: Run) {
        val behavior = current.behavior ?: return
        val airplane = current.airplaneMode ?: return
        val dataSubId = current.defaultDataSubId ?: return
        val sim1 = current.sim1
        val sim2 = current.sim2
        val none = CellularIconState.None

        val stacked = when {
            airplane || !behavior.showStackedSignal -> none
            sim1.signalLevel.isAbsent && sim2.signalLevel.isAbsent -> none
            sim1.signalLevel.isAbsent -> sim2.toSingleSignal(behavior.showTypeOnStackedSignal, behavior.showRoamingOnSmallType)
            sim2.signalLevel.isAbsent -> sim1.toSingleSignal(behavior.showTypeOnStackedSignal, behavior.showRoamingOnSmallType)
            else -> createDualStackedSignal(
                sim1, sim2, dataSubId, behavior.showTypeOnStackedSignal, behavior.showRoamingOnSmallType
            )
        }
        val dataSim = when (dataSubId) {
            sim1.subId -> sim1
            sim2.subId -> sim2
            else -> defSimConnectionInfo
        }
        val standalone = if (
            !airplane && behavior.showStandaloneType && !dataSim.signalLevel.isAbsent &&
            dataSim.networkType.isNotBlank() && (!current.wifiAvailable || !behavior.hideStandaloneTypeWhenWifi) &&
            (dataSim.isDataConnected || !behavior.hideStandaloneTypeWhenDisconnect)
        ) CellularIconState.StandaloneNetType(dataSim.networkType) else none
        val icons = Icons(
            stacked = stacked,
            standaloneType = standalone,
            sim1 = if (!airplane && behavior.showSingleSignalSim1 && !sim1.signalLevel.isAbsent) {
                sim1.toSingleSignal(behavior.showTypeOnSingleSignal)
            } else none,
            sim2 = if (!airplane && behavior.showSingleSignalSim2 && !sim2.signalLevel.isAbsent) {
                sim2.toSingleSignal(behavior.showTypeOnSingleSignal)
            } else none,
        )
        if (icons == current.lastIcons) return
        current.lastIcons = icons
        current.onChanged(icons)
    }
}
