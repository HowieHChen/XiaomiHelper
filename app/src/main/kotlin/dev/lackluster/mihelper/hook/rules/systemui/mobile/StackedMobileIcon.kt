package dev.lackluster.mihelper.hook.rules.systemui.mobile

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.BuildConfig
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.data.Constants.VARIABLE_FONT_DEFAULT_PATH
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.status_bar_icon_height
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzStatusBarIconControllerImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat.collectFlow
import dev.lackluster.mihelper.hook.rules.systemui.compat.IconControllerCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.TripleCompat
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.SystemProperties
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

object StackedMobileIcon : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true

    private const val PRELOAD_TAG = "PRELOAD_STACKED_MOBILE_SVG"
    private const val RELOAD_CONTROLLER = "controller"
    private const val RELOAD_VIEW_MODEL = "viewModel"
    private const val RELOAD_SCOPE = "scope"

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val configFlow by lazy { MutableStateFlowCompat(StackedMobileConfig.getCurrentConfig()) }
    private val defFontPath by lazy {
        SystemProperties.get("ro.miui.ui.font.mi_font_path", VARIABLE_FONT_DEFAULT_PATH)
    }

    private data class MobileHost(val viewModel: Any, val scope: Any)

    private class ActiveSession(
        val activation: Long,
        val controller: Any,
        val host: MobileHost,
    ) {
        var configJob: Any? = null
        var subscriptionsJob: Any? = null
        val pipelines = HashMap<Int, SimPipelineCache>()
        var subIds = emptyList<Int>()
        var pendingConfig: StackedMobileConfig.Render? = null
        var icons: CellularIconInteractor.Icons? = null
    }

    @Volatile private var capturedController: Any? = null
    @Volatile private var capturedMobileHost: MobileHost? = null

    private val slots = listOf(
        Constants.IconSlots.STACKED_MOBILE_ICON,
        Constants.IconSlots.STACKED_MOBILE_TYPE,
        Constants.IconSlots.SINGLE_MOBILE_SIM1,
        Constants.IconSlots.SINGLE_MOBILE_SIM2,
    )

    // 会话和 slot 写入限于主线程。渲染素材可在同一模块代的再次启用时复用。
    private var activeSession: ActiveSession? = null
    private var renderer: CellularIconRenderEngine? = null

    private val clzMobileIconsViewModel by "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MobileIconsViewModel".lazyClassOrNull()
    private val fldAirplaneModeInteractor by lazy {
        clzMobileIconsViewModel?.resolve()?.firstFieldOrNull { name = "airplaneModeInteractor" }?.toTyped<Any>()
    }
    private val fldInteractor by lazy {
        clzMobileIconsViewModel?.resolve()?.firstFieldOrNull { name = "interactor" }?.toTyped<Any>()
    }
    private val fldMobileSubViewModels by lazy {
        clzMobileIconsViewModel?.resolve()?.firstFieldOrNull { name = "mobileSubViewModels" }?.toTyped<Any>()
    }
    private val fldReuseCache by lazy {
        clzMobileIconsViewModel?.resolve()?.firstFieldOrNull { name = "reuseCache" }?.toTyped<ConcurrentHashMap<Int, Any>>()
    }
    private val metGetDefaultDataSubId by lazy {
        "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MobileIconsInteractor".toClassOrNull()
            ?.resolve()?.firstMethodOrNull { name { it.startsWith("getDefaultDataSubId") } }?.toTyped<Any>()
    }

    private val clzMiuiMobileIconVMImpl by "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MiuiMobileIconVMImpl".lazyClassOrNull()
    private val fldShowName by lazy {
        clzMiuiMobileIconVMImpl?.resolve()?.firstFieldOrNull {
            name = "showName"
        }?.toTyped<Any>()
    }
    private val fldIconInteractor by lazy {
        clzMiuiMobileIconVMImpl?.resolve()?.firstFieldOrNull {
            name = "iconInteractor"
        }?.toTyped<Any>()
    }
    private val fldOriginIconInteractor by lazy {
        clzMiuiMobileIconVMImpl?.resolve()?.firstFieldOrNull {
            name = "originIconInteractor"
        }?.toTyped<Any>()
    }

    private val clzMobileIconInteractor by "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MobileIconInteractor".lazyClassOrNull()
    private val metGetSignalLevelIcon by lazy {
        clzMobileIconInteractor?.resolve()?.firstMethodOrNull {
            name = "getSignalLevelIcon"
        }?.toTyped<Any>()
    }
    private val metIsDataConnected by lazy {
        clzMobileIconInteractor?.resolve()?.firstMethodOrNull {
            name = "isDataConnected"
        }?.toTyped<Any>()
    }
    private val metIsInService by lazy {
        clzMobileIconInteractor?.resolve()?.firstMethodOrNull {
            name = "isInService"
        }?.toTyped<Any>()
    }
    private val metIsRoaming by lazy {
        clzMobileIconInteractor?.resolve()?.firstMethodOrNull {
            name = "isRoaming"
        }?.toTyped<Any>()
    }

    private val fldIsAirplaneMode by lazy {
        "com.android.systemui.statusbar.pipeline.airplane.domain.interactor.AirplaneModeInteractor".toClassOrNull()?.let {
            it.resolve().firstFieldOrNull {
                name = "isAirplaneMode"
            }?.toTyped<Any>()
        }
    }

    private val fldWifiAvailable by lazy {
        "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MiuiMobileIconInteractorImpl".toClassOrNull()?.let {
            it.resolve().firstFieldOrNull {
                name = "wifiAvailable"
            }?.toTyped<Any>()
        }
    }

    private val fldSubscriptionId by lazy {
        "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MobileIconViewModel".toClassOrNull()?.let {
            it.resolve().firstFieldOrNull {
                name = "subscriptionId"
            }?.toTyped<Any>()
        }
    }

    private val clzSignalIconModelCellular by $$"com.android.systemui.statusbar.pipeline.mobile.domain.model.SignalIconModel$CellularTypeIconModel$Cellular".lazyClassOrNull()
    private val fldLevel by lazy {
        clzSignalIconModelCellular?.resolve()?.firstFieldOrNull {
            name = "level"
        }?.toTyped<Int>()
    }
    private val fldNumberOfLevels by lazy {
        clzSignalIconModelCellular?.resolve()?.firstFieldOrNull {
            name = "numberOfLevels"
        }?.toTyped<Int>()
    }

    private val fldContext by lazy {
        clzStatusBarIconControllerImpl?.resolve()?.firstFieldOrNull {
            name = "mContext"
        }?.toTyped<Context>()
    }
    private val fldStatusBarIconList by lazy {
        clzStatusBarIconControllerImpl?.resolve()?.firstFieldOrNull {
            name = "mStatusBarIconList"
        }?.toTyped<Any>()
    }
    private val metHandleSet by lazy {
        clzStatusBarIconControllerImpl?.resolve()?.firstMethodOrNull {
            name = "handleSet"
        }?.toTyped<Unit>()
    }

    private val metGetIconHolder by lazy {
        "com.android.systemui.statusbar.phone.ui.StatusBarIconList".toClassOrNull()?.let {
            it.resolve().firstMethodOrNull {
                name = "getIconHolder"
                parameters(Int::class, String::class)
            }?.toTyped<Any>()
        }
    }

    private val fldIcon by lazy {
        "com.android.systemui.statusbar.phone.StatusBarIconHolder".toClassOrNull()?.let {
            it.resolve().firstFieldOrNull {
                name = "icon"
            }?.toTyped<Any>()
        }
    }

    private val clzStatusBarIcon by "com.android.internal.statusbar.StatusBarIcon".lazyClassOrNull()
    private val fldRealIcon by lazy {
        clzStatusBarIcon?.resolve()?.firstFieldOrNull {
            name = "icon"
        }?.toTyped<Icon>()
    }
    private val fldPkg by lazy {
        clzStatusBarIcon?.resolve()?.firstFieldOrNull {
            name = "pkg"
        }?.toTyped<String>()
    }

    // 构造 Hook 随模块实例保留，关闭功能时也能捕获宿主。
    override fun onInit() {
        StackedMobileConfig.observedPreferences.forEach { preference ->
            registerDisposeCleanup(preference.observe(false) { checkState() })
        }
        checkState()
        registerDisposeCleanup(Preferences.SystemUI.StatusBar.StackedMobile.ENABLED.observe { updateSelfState(it) })

        "com.android.systemui.statusbar.pipeline.mobile.ui.MobileUiAdapter".toClassOrNull()?.apply {
            val iconController = resolve().firstFieldOrNull { name = "iconController" }?.toTyped<Any>()
            resolve().firstConstructorOrNull()?.hook(id = "stacked-mobile.adapter") {
                val original = proceed()
                iconController?.get(thisObject)?.let {
                    capturedController = it
                    mainHandler.post { tryStart() }
                }
                result(original)
            }
        }
        clzMobileIconsViewModel?.resolve()?.firstConstructorOrNull()?.hook(id = "stacked-mobile.view-model") {
            val original = proceed()
            val scope = args.firstOrNull { CommonClassUtils.clzCoroutineScope?.isInstance(it) == true }
            if (scope != null) {
                capturedMobileHost = MobileHost(thisObject, scope)
                mainHandler.post { tryStart() }
            }
            result(original)
        }
    }

    @Synchronized
    private fun checkState() {
        if (isActive) configFlow.setValue(StackedMobileConfig.getCurrentConfig())
    }

    override fun onStart() {
        mainHandler.post { tryStart() }
    }

    override fun onStop() {
        val token = captureActivation()
        HostExecutor.cancel(PRELOAD_TAG)
        mainHandler.post {
            if (activeSession?.activation == token) stopRuntime()
        }
    }

    override fun onDispose() {
        capturedController = null
        capturedMobileHost = null
        mainHandler.post {
            stopRuntime()
            renderer = null
        }
    }

    // 跨代只交接宿主引用。新版用当前偏好重新建立自己的订阅和缓存。
    override fun onSaveReloadState(): Any {
        val host = capturedMobileHost
        return hashMapOf(
            RELOAD_CONTROLLER to capturedController,
            RELOAD_VIEW_MODEL to host?.viewModel,
            RELOAD_SCOPE to host?.scope,
        )
    }

    override fun onRestoreReloadState(state: Any?) {
        val saved = state as? Map<*, *> ?: return
        capturedController = saved[RELOAD_CONTROLLER]
        val viewModel = saved[RELOAD_VIEW_MODEL]
        val scope = saved[RELOAD_SCOPE]
        if (viewModel != null && scope != null) capturedMobileHost = MobileHost(viewModel, scope)
    }

    override fun onReloadReady() {
        mainHandler.post {
            if (!isActive) return@post
            if (isRunning) tryStart()
            if (activeSession == null) capturedController?.let(::hideIcons)
        }
    }

    private fun tryStart() {
        runCatching { startRuntime() }.onFailure {
            e(it) { "Failed to start stacked mobile icons" }
            stopRuntime()
        }
    }

    // 构造回调和 onStart 可能先后到达；同一启用周期和宿主只绑定一次。
    private fun startRuntime() {
        if (!isRunning || !isActive) return
        val activation = captureActivation()
        val iconController = capturedController ?: return
        val host = capturedMobileHost ?: return
        val current = activeSession
        if (current?.activation == activation && current.controller === iconController && current.host === host) return
        if (fldContext?.get(iconController) == null) return
        val viewModel = host.viewModel
        val reuseCache = fldReuseCache?.get(viewModel) ?: return
        val subscriptions = fldMobileSubViewModels?.get(viewModel) ?: return
        val airplane = fldAirplaneModeInteractor?.get(viewModel)?.let { fldIsAirplaneMode?.get(it) } ?: return
        val defaultSub = fldInteractor?.get(viewModel)?.let { metGetDefaultDataSubId?.invoke(it) } ?: return

        stopRuntime()
        val active = ActiveSession(activation, iconController, host)
        activeSession = active
        CellularIconInteractor.bind(host.scope, airplane, defaultSub)
        CellularIconInteractor.start(configFlow) { icons ->
            if (isCurrentSession(active)) {
                active.icons = icons
                refreshIcons(active)
            }
        }
        active.subscriptionsJob = ReadonlyStateFlowCompat<List<Any?>>().of(subscriptions).collectFlow(host.scope) { vms ->
            mainHandler.post {
                if (isCurrentSession(active)) {
                    runCatching { updateSubscriptions(active, reuseCache, vms) }
                        .onFailure { e(it) { "Failed to update mobile subscriptions" } }
                }
            }
        }
        active.configJob = configFlow.collectFlow(host.scope) {
            mainHandler.post {
                if (isCurrentSession(active)) {
                    configFlow.getValue()?.render?.let { configureRenderer(active, it) }
                }
            }
        }
    }

    // 先解除活跃会话，让排队的回调失效，再取消本轮 Job 并隐藏自定义 slot。
    private fun stopRuntime() {
        val active = activeSession ?: return
        activeSession = null
        HostExecutor.cancel(PRELOAD_TAG)
        FlowCompat.cancelJob(active.configJob)
        FlowCompat.cancelJob(active.subscriptionsJob)
        CellularIconInteractor.unbind()
        active.pipelines.values.forEach(SimPipelineCache::stop)
        active.pipelines.clear()
        hideIcons(active.controller)
        renderer?.clearRasterCaches()
    }

    private fun isCurrentSession(active: ActiveSession): Boolean =
        activeSession === active && isCurrentActivation(active.activation)

    // VM 列表决定输出顺序，reuseCache 提供订阅源。同一 subId 换 VM 时也重建 pipeline。
    private fun updateSubscriptions(active: ActiveSession, reuseCache: Map<Int, Any>, vms: List<Any?>) {
        active.subIds = vms.mapNotNull { vm -> vm?.let { fldSubscriptionId?.get(it) as? Int } }.take(2)
        val currentVms = active.subIds.mapNotNull { subId ->
            reuseCache[subId]?.let { TripleCompat.getThird(it) }?.let { subId to it }
        }.toMap()
        val iterator = active.pipelines.iterator()
        while (iterator.hasNext()) {
            val (subId, pipeline) = iterator.next()
            if (pipeline.viewModel !== currentVms[subId]) {
                pipeline.stop()
                iterator.remove()
            }
        }
        currentVms.forEach { (subId, vm) ->
            if (active.pipelines.containsKey(subId)) return@forEach
            val showName = fldShowName?.get(vm) ?: return@forEach
            val miuiInteractor = fldIconInteractor?.get(vm) ?: return@forEach
            val originInteractor = fldOriginIconInteractor?.get(vm) ?: return@forEach
            val pipeline = SimPipelineCache(subId, vm, miuiInteractor)
            active.pipelines[subId] = pipeline
            pipeline.start(active.host.scope, showName, originInteractor)
        }
        publishSimState(active)
    }

    private fun publishSimState(active: ActiveSession) {
        val first = active.subIds.getOrNull(0)?.let(active.pipelines::get)
        val second = active.subIds.getOrNull(1)?.let(active.pipelines::get)
        CellularIconInteractor.updateSims(
            first?.info ?: defSimConnectionInfo,
            second?.info ?: defSimConnectionInfo,
            first?.wifiFlow ?: second?.wifiFlow,
        )
    }

    // 后台准备独立渲染器，主线程核对会话和配置后用该会话的最新状态重画。
    private fun configureRenderer(active: ActiveSession, config: StackedMobileConfig.Render) {
        if (!isCurrentSession(active)) return
        if (renderer?.config == config) {
            HostExecutor.cancel(PRELOAD_TAG)
            active.pendingConfig = null
            refreshIcons(active)
            return
        }
        if (active.pendingConfig == config) return
        val context = fldContext?.get(active.controller)?.applicationContext ?: return
        active.pendingConfig = config
        HostExecutor.execute(
            tag = PRELOAD_TAG,
            backgroundTask = { runCatching { prepareRenderer(context, config) } },
            onResult = { result ->
                if (isCurrentSession(active) && active.pendingConfig == config) {
                    active.pendingConfig = null
                    val latest = configFlow.getValue()?.render
                    if (latest == config) {
                        result.onSuccess { renderer = it }
                            .onFailure { e(it) { "Failed to prepare mobile signal icons" } }
                        refreshIcons(active)
                    } else if (latest != null) {
                        configureRenderer(active, latest)
                    }
                }
            },
        )
    }

    private fun prepareRenderer(context: Context, config: StackedMobileConfig.Render): CellularIconRenderEngine {
        val singleSvg = readCustomSvg(config.singleSvgStyle, Constants.REMOTE_FILE_STACKED_SIGNAL_SINGLE)
        val stackedSvg = readCustomSvg(config.stackedSvgStyle, Constants.REMOTE_FILE_STACKED_SIGNAL_STACKED)
        if (config.typeFontMode == 1 && config.fontPath.isNotBlank() && config.fontPath != defFontPath) {
            val font = runCatching { module.openRemoteFile(Constants.REMOTE_FILE_STACKED_MOBILE_TYPE_FONT) }
                .onFailure { e(it) { "Failed to open custom mobile type font" } }.getOrNull()
            if (font != null) {
                return font.use {
                    CellularIconRenderEngine.prepare(context, status_bar_icon_height, config, it, singleSvg, stackedSvg)
                }
            }
        }
        return CellularIconRenderEngine.prepare(context, status_bar_icon_height, config, null, singleSvg, stackedSvg)
    }

    private fun readCustomSvg(style: Int, name: String): String? {
        if (style == 0 || style == 1 || style == 3) return null
        return runCatching {
            module.openRemoteFile(name).use { fd ->
                FileInputStream(fd.fileDescriptor).bufferedReader().use { it.readText() }
            }
        }.getOrNull()
    }

    private fun refreshIcons(active: ActiveSession) {
        val iconController = active.controller
        val context = fldContext?.get(iconController) ?: return
        val current = active.icons ?: return
        val states = listOf(current.stacked, current.standaloneType, current.sim1, current.sim2)
        slots.forEachIndexed { index, slot ->
            runCatching {
                val icon = renderer?.getIcon(context, states[index])
                val visible = icon != null && updateMobileIcon(iconController, slot, icon)
                IconControllerCompat.setIconVisibility(iconController, slot, visible)
            }.onFailure { e(it) { "Failed to refresh mobile icon for slot: $slot" } }
        }
    }

    private fun hideIcons(iconController: Any) {
        slots.forEach { slot ->
            runCatching { IconControllerCompat.setIconVisibility(iconController, slot, false) }
                .onFailure { e(it) { "Failed to hide mobile icon for slot: $slot" } }
        }
    }

    // 仅写入模块自己的 slot。先确保 holder 已创建，再设置实际图标并通知宿主更新。
    private fun updateMobileIcon(iconController: Any, slot: String, newIcon: Icon): Boolean {
        val iconList = fldStatusBarIconList?.get(iconController) ?: return false
        var holder = metGetIconHolder?.invoke(iconList, 0, slot)
        if (holder == null) {
            IconControllerCompat.setIcon(iconController, null, slot, ResourcesUtils.stat_sys_signal_0)
            holder = metGetIconHolder?.invoke(iconList, 0, slot) ?: return false
        }
        val statusBarIcon = fldIcon?.get(holder) ?: return false
        val realIcon = fldRealIcon ?: return false
        val handleSet = metHandleSet ?: return false
        fldPkg?.set(statusBarIcon, BuildConfig.APPLICATION_ID)
        realIcon.set(statusBarIcon, newIcon)
        handleSet.invoke(iconController, slot, holder)
        return true
    }

    // 绑定一张卡的宿主 VM，保留各原始 Flow 的最新值并生成连接快照。
    private class SimPipelineCache(val subId: Int, val viewModel: Any, miuiInteractor: Any) {
        val wifiFlow = fldWifiAvailable?.get(miuiInteractor)
        private val jobs = mutableListOf<Any?>()
        private var networkType = ""
        private var signalLevel: SignalLevel? = null
        private var isInService = false
        private var isRoaming = false
        private var isDataConnected = false

        val info: SimConnectionInfo
            get() {
                val level = signalLevel ?: return defSimConnectionInfo
                return SimConnectionInfo(
                    subId = subId,
                    signalLevel = if (isInService) level else SignalLevel.NO_SERVICE,
                    networkType = networkType,
                    isRoaming = isRoaming,
                    isDataConnected = isDataConnected,
                )
            }

        fun start(scope: Any, showName: Any, originInteractor: Any) {
            observe<String>(scope, showName) { networkType = it }
            observe<Any?>(scope, metGetSignalLevelIcon?.invoke(originInteractor)) { signalLevel = readSignalLevel(it) }
            observe<Boolean>(scope, metIsDataConnected?.invoke(originInteractor)) { isDataConnected = it }
            observe<Boolean>(scope, metIsInService?.invoke(originInteractor)) { isInService = it }
            observe<Boolean>(scope, metIsRoaming?.invoke(originInteractor)) { isRoaming = it }
        }

        fun stop() {
            jobs.forEach(FlowCompat::cancelJob)
            jobs.clear()
        }

        private fun <T> observe(scope: Any, source: Any?, update: (T) -> Unit) {
            if (source == null) return
            jobs += ReadonlyStateFlowCompat<T>().of(source).collectFlow(scope) { value ->
                mainHandler.post {
                    val active = activeSession ?: return@post
                    if (isCurrentSession(active) && active.pipelines[subId] === this) {
                        update(value)
                        publishSimState(active)
                    }
                }
            }
        }

        private fun readSignalLevel(model: Any?): SignalLevel {
            if (clzSignalIconModelCellular?.isInstance(model) != true) return SignalLevel.NO_SERVICE
            val level = fldLevel?.get(model) ?: return SignalLevel.NO_SERVICE
            val levels = fldNumberOfLevels?.get(model) ?: return SignalLevel.NO_SERVICE
            return when {
                level <= 0 || levels <= 0 -> SignalLevel(0)
                level >= levels -> SignalLevel.MAX_LEVEL
                else -> SignalLevel(((level * SignalLevel.MAX_LEVEL.value) / levels.toFloat()).roundToInt())
            }
        }
    }
}
