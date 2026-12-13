package dev.lackluster.mihelper.hook.rules.systemui.wifi

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.BuildConfig
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat.collectFlow
import dev.lackluster.mihelper.hook.rules.systemui.compat.IconControllerCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import kotlin.jvm.Volatile
import kotlin.math.roundToInt

object CustomWifiSignalIcon : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private const val PRELOAD_TAG = "PRELOAD_CUSTOM_WIFI_SVG"
    private const val SLOT = Constants.IconSlots.CUSTOM_WIFI_SIGNAL
    private const val KEY_ICON_CONTROLLER = "KEY_ICON_CONTROLLER"
    private const val KEY_COROUTINE_SCOPE = "KEY_COROUTINE_SCOPE"
    private const val KEY_ORI_WIFI_ICON_FLOW = "KEY_ORI_WIFI_ICON_FLOW"

    private data class NetworkBinding(val scope: Any, val flow: Any)

    private class ActiveSession(
        val activation: Long,
        val controller: Any,
        val network: NetworkBinding,
    ) {
        var networkJob: Any? = null
        var level: Int? = null
        var pendingConfig: CustomWifiConfig? = null
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var capturedController: Any? = null
    @Volatile
    private var capturedNetwork: NetworkBinding? = null

    // 会话和渲染器只在主线程使用。素材可以在同一模块代的再次启用时复用。
    private var activeSession: ActiveSession? = null
    private var renderer: WifiIconRenderEngine? = null

    private val clzStatusBarIconController by "com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl".lazyClassOrNull()
    private val fldContext by lazy {
        clzStatusBarIconController?.resolve()?.firstFieldOrNull { name = "mContext" }?.toTyped<Context>()
    }
    private val fldStatusBarIconList by lazy {
        clzStatusBarIconController?.resolve()?.firstFieldOrNull { name = "mStatusBarIconList" }?.toTyped<Any>()
    }
    private val metHandleSet by lazy {
        clzStatusBarIconController?.resolve()?.firstMethodOrNull { name = "handleSet" }?.toTyped<Unit>()
    }
    private val metGetIconHolder by lazy {
        "com.android.systemui.statusbar.phone.ui.StatusBarIconList".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "getIconHolder"
            parameters(Int::class, String::class)
        }?.toTyped<Any>()
    }
    private val fldIcon by lazy {
        "com.android.systemui.statusbar.phone.StatusBarIconHolder".toClassOrNull()?.resolve()?.firstFieldOrNull {
            name = "icon"
        }?.toTyped<Any>()
    }
    private val clzStatusBarIcon by "com.android.internal.statusbar.StatusBarIcon".lazyClassOrNull()
    private val fldRealIcon by lazy {
        clzStatusBarIcon?.resolve()?.firstFieldOrNull { name = "icon" }?.toTyped<Icon>()
    }
    private val fldPkg by lazy {
        clzStatusBarIcon?.resolve()?.firstFieldOrNull { name = "pkg" }?.toTyped<String>()
    }
    private val clzActive by $$"com.android.systemui.statusbar.pipeline.wifi.shared.model.WifiNetworkModel$Active".lazyClassOrNull()
    private val activeLevel by lazy {
        clzActive?.resolve()?.firstFieldOrNull {
            name = "level"
        }?.toTyped<Int>()
    }

    private val clzCarrierMerged by $$"com.android.systemui.statusbar.pipeline.wifi.shared.model.WifiNetworkModel$CarrierMerged".lazyClassOrNull()
    private val carrierLevel by lazy {
        clzCarrierMerged?.resolve()?.firstFieldOrNull {
            name = "level"
        }?.toTyped<Int>()
    }
    private val carrierNumberOfLevels by lazy {
        clzCarrierMerged?.resolve()?.firstFieldOrNull {
            name = "numberOfLevels"
        }?.toTyped<Int>()
    }

    // 构造 Hook 随模块实例保留，运行会话可以在功能开关切换时重建。
    override fun onInit() {
        registerDisposeCleanup(Preferences.SystemUI.StatusBar.CustomWifi.ENABLED.observe { updateSelfState(it) })
        CustomWifiConfig.observedPreferences.forEach { preference ->
            registerDisposeCleanup(preference.observe(false) {
                mainHandler.post { activeSession?.let(::configureRenderer) }
            })
        }

        "com.android.systemui.statusbar.pipeline.wifi.ui.viewmodel.WifiViewModel".toClassOrNull()?.apply {
            val interactorClass = "com.android.systemui.statusbar.pipeline.wifi.domain.interactor.WifiInteractorImpl".toClassOrNull()
            val wifiNetwork = interactorClass?.resolve()?.firstFieldOrNull { name = "wifiNetwork" }?.toTyped<Any>()
            resolve().firstConstructorOrNull()?.hook(id = "custom-wifi.view-model") {
                val original = proceed()
                val scope = args.firstOrNull { CommonClassUtils.clzCoroutineScope?.isInstance(it) == true }
                val interactor = args.firstOrNull { interactorClass?.isInstance(it) == true }
                val flow = interactor?.let { wifiNetwork?.get(it) }
                if (scope != null && flow != null) {
                    capturedNetwork = NetworkBinding(scope, flow)
                    mainHandler.post { tryStart() }
                }
                result(original)
            }
        }
        "com.android.systemui.statusbar.pipeline.wifi.ui.WifiUiAdapter".toClassOrNull()?.apply {
            val iconController = resolve().firstFieldOrNull { name = "iconController" }?.toTyped<Any>()
            resolve().firstConstructorOrNull()?.hook(id = "custom-wifi.adapter") {
                val original = proceed()
                iconController?.get(thisObject)?.let {
                    capturedController = it
                    mainHandler.post { tryStart() }
                }
                result(original)
            }
        }
    }

    override fun onStart() {
        mainHandler.post { tryStart() }
    }

    override fun onStop() {
        val activation = captureActivation()
        HostExecutor.cancel(PRELOAD_TAG)
        mainHandler.post {
            if (activeSession?.activation == activation) stopRuntime()
        }
    }

    override fun onDispose() {
        capturedController = null
        capturedNetwork = null
        mainHandler.post {
            stopRuntime()
            renderer = null
        }
    }

    // 只保存宿主对象。续接时重新读取偏好、收集网络并准备渲染器。
    override fun onSaveReloadState(): Any {
        val network = capturedNetwork
        return hashMapOf(
            KEY_ICON_CONTROLLER to capturedController,
            KEY_COROUTINE_SCOPE to network?.scope,
            KEY_ORI_WIFI_ICON_FLOW to network?.flow,
        )
    }

    override fun onRestoreReloadState(state: Any?) {
        val saved = state as? Map<*, *> ?: return
        val controller = saved[KEY_ICON_CONTROLLER]
        capturedController = controller
        val scope = saved[KEY_COROUTINE_SCOPE]
        val flow = saved[KEY_ORI_WIFI_ICON_FLOW]
        if (scope != null && flow != null) capturedNetwork = NetworkBinding(scope, flow)
    }

    // 用恢复的宿主启动。当前无法建立会话时，隐藏可能由旧代留下的自定义 slot。
    override fun onReloadReady() {
        mainHandler.post {
            if (!isActive) return@post
            if (isRunning) tryStart()
            if (activeSession == null) capturedController?.let(::hideIcon)
        }
    }

    private fun tryStart() {
        runCatching { startRuntime() }.onFailure {
            e(it) { "Failed to start custom Wi-Fi signal icons" }
            stopRuntime()
        }
    }

    // 两个构造回调和 onStart 可以先后到达。同一启用周期和宿主绑定只收集一次。
    private fun startRuntime() {
        if (!isActive || !isRunning) return
        val activation = captureActivation()
        val controller = capturedController ?: return
        val network = capturedNetwork ?: return
        val current = activeSession
        if (current?.activation == activation && current.controller === controller && current.network == network) return
        if (fldContext?.get(controller) == null) return

        stopRuntime()
        val active = ActiveSession(activation, controller, network)
        activeSession = active
        hideIcon(controller)
        active.networkJob = ReadonlyStateFlowCompat<Any?>().of(network.flow).collectFlow(network.scope) { model ->
            mainHandler.post {
                if (!isCurrentSession(active)) return@post
                val level = readSignalLevel(model)
                if (active.level != level) {
                    active.level = level
                    refreshIcon(active)
                }
            }
        }
        configureRenderer(active)
    }

    // 先使排队的回调失效，再取消模块的收集与预加载。保留素材供同代再次启用。
    private fun stopRuntime() {
        val active = activeSession ?: return
        activeSession = null
        HostExecutor.cancel(PRELOAD_TAG)
        FlowCompat.cancelJob(active.networkJob)
        hideIcon(active.controller)
        renderer?.clearRasterCache()
    }

    private fun isCurrentSession(active: ActiveSession): Boolean =
        activeSession === active && isCurrentActivation(active.activation)

    // 普通 Wi-Fi 按四档源等级换算，融合 Wi-Fi 使用宿主提供的总等级。null 表示隐藏。
    private fun readSignalLevel(model: Any?): Int? {
        return when {
            clzActive?.isInstance(model) == true -> activeLevel?.get(model)?.let {
                (it * 4f / 3).roundToInt().coerceIn(0, 4)
            }
            clzCarrierMerged?.isInstance(model) == true -> {
                val level = carrierLevel?.get(model) ?: return null
                val total = carrierNumberOfLevels?.get(model)?.takeIf { it > 0 } ?: return null
                (level * 4f / total).roundToInt().coerceIn(0, 4)
            }
            else -> null
        }
    }

    // 后台准备独立渲染器。主线程核对会话和配置后替换，并用当前信号等级重画。
    private fun configureRenderer(active: ActiveSession) {
        if (!isCurrentSession(active)) return
        val config = CustomWifiConfig.getCurrentConfig()
        if (renderer?.config == config) {
            HostExecutor.cancel(PRELOAD_TAG)
            active.pendingConfig = null
            refreshIcon(active)
            return
        }
        if (active.pendingConfig == config) return

        val context = fldContext?.get(active.controller)?.applicationContext ?: return
        active.pendingConfig = config
        val iconHeightRes = ResourcesUtils.status_bar_icon_height
        HostExecutor.execute(
            tag = PRELOAD_TAG,
            backgroundTask = {
                runCatching {
                    val customSvg = if (config.style == 2) readCustomSvg() else null
                    WifiIconRenderEngine.prepare(context, iconHeightRes, config, customSvg)
                }
            },
            onResult = { result ->
                if (isCurrentSession(active) && active.pendingConfig == config) {
                    active.pendingConfig = null
                    if (CustomWifiConfig.getCurrentConfig() == config) {
                        result.onSuccess { renderer = it }
                            .onFailure { e(it) { "Failed to prepare custom Wi-Fi signal icons" } }
                        refreshIcon(active)
                    } else {
                        configureRenderer(active)
                    }
                }
            },
        )
    }

    private fun readCustomSvg(): String? = runCatching {
        ParcelFileDescriptor.AutoCloseInputStream(module.openRemoteFile(Constants.REMOTE_FILE_CUSTOM_WIFI_SIGNAL))
            .bufferedReader().use { it.readText() }
    }.getOrNull()

    private fun refreshIcon(active: ActiveSession) {
        runCatching {
            val icon = active.level?.let { level ->
                fldContext?.get(active.controller)?.let { renderer?.getIcon(it, level) }
            }
            val visible = icon != null && updateIcon(active.controller, icon)
            IconControllerCompat.setIconVisibility(active.controller, SLOT, visible)
        }.onFailure { e(it) { "Failed to refresh custom Wi-Fi signal icon" } }
    }

    private fun hideIcon(controller: Any) {
        runCatching { IconControllerCompat.setIconVisibility(controller, SLOT, false) }
            .onFailure { e(it) { "Failed to hide custom Wi-Fi signal icon" } }
    }

    // 缺少 holder 时用宿主资源创建，再写入实际图标并通知 controller 更新。
    private fun updateIcon(controller: Any, icon: Icon): Boolean {
        val list = fldStatusBarIconList?.get(controller) ?: return false
        val getIconHolder = metGetIconHolder ?: return false
        val realIcon = fldRealIcon ?: return false
        val handleSet = metHandleSet ?: return false
        var holder = getIconHolder.invoke(list, 0, SLOT)
        if (holder == null) {
            IconControllerCompat.setIcon(controller, null, SLOT, ResourcesUtils.stat_sys_wifi_signal_0)
            holder = getIconHolder.invoke(list, 0, SLOT) ?: return false
        }
        val statusBarIcon = fldIcon?.get(holder) ?: return false
        fldPkg?.set(statusBarIcon, BuildConfig.APPLICATION_ID)
        realIcon.set(statusBarIcon, icon)
        handleSet.invoke(controller, SLOT, holder)
        return true
    }
}
