package dev.lackluster.mihelper.hook.rules.systemui.wifi

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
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
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import java.io.FileInputStream
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.jvm.Volatile
import kotlin.math.roundToInt

object CustomWifiSignalIcon : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private data class CustomWifiSnapshot(
        val flowJobs: MutableList<Any?>,
    )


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

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val configFlow by lazy { MutableStateFlowCompat(CustomWifiConfig.Default) }

    @Volatile
    private var customWifiConfig: CustomWifiConfig = CustomWifiConfig.Default
    @Volatile
    private var capturedContext: WeakReference<Context> = WeakReference(null)
    private val flowMap: WeakHashMap<Any, CustomWifiSnapshot> = WeakHashMap()

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.CustomWifi.ENABLED.observe {
                updateSelfState(it)
            }
        )
        // 监听数据的 Flow
        "com.android.systemui.statusbar.pipeline.wifi.ui.viewmodel.WifiViewModel".toClassOrNull()?.apply {
            val clzWifiInteractorImpl = "com.android.systemui.statusbar.pipeline.wifi.domain.interactor.WifiInteractorImpl".toClassOrNull()
            val fldWifiNetwork = clzWifiInteractorImpl?.resolve()?.firstFieldOrNull {
                name = "wifiNetwork"
            }?.toTyped<Any>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                val scope = args.firstOrNull { CommonClassUtils.clzCoroutineScope?.isInstance(it) == true }
                val interactor = args.firstOrNull { clzWifiInteractorImpl?.isInstance(it) == true }
                val networkFlow = interactor?.let { fldWifiNetwork?.get(it) }
                if (scope == null || networkFlow == null) return@hook result(ori)

                WifiIconInteractor.bind(scope, networkFlow)
                tryStart()

                result(ori)
            }
        }
        // 刷新图标的 Flow
        "com.android.systemui.statusbar.pipeline.wifi.ui.WifiUiAdapter".toClassOrNull()?.apply {
            val controller = resolve().firstFieldOrNull {
                name = "iconController"
            }?.toTyped<Any>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                val iconController = controller?.get(thisObject)
                val context = iconController?.let { fldContext?.get(it) }
                if (iconController != null && context != null) {
                    capturedContext = WeakReference(context.applicationContext)
                    synchronized(this@CustomWifiSignalIcon) {
                        flowMap.getOrPut(iconController) {
                            CustomWifiSnapshot(mutableListOf())
                        }
                    }
                    tryStart()
                }
                result(ori)
            }
        }
    }

    override fun onStart() {
        listOf(
            Preferences.SystemUI.StatusBar.CustomWifi.ENABLED,
            Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_SVG_STYLE,
            Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_ALPHA_FG,
            Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_ALPHA_BG,
            Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_SCALE,
            Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_PADDING_START,
            Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_PADDING_END,
        ).forEach {
            registerStopCleanup(it.observe(false) { checkState() })
        }
        tryStart()
    }

    override fun onStop() {
        HostExecutor.cancel("PRELOAD_CUSTOM_WIFI_SVG")
        synchronized(this) {
            val controllers = flowMap.keys.toMutableList()
            mainHandler.post {
                controllers.forEach {
                    IconControllerCompat.setIconVisibility(it, Constants.IconSlots.CUSTOM_WIFI_SIGNAL, false)
                }
                controllers.clear()
            }
            flowMap.values.forEach { snapshot ->
                snapshot.flowJobs.forEach { FlowCompat.cancelJob(it) }
                snapshot.flowJobs.clear()
            }
        }
        WifiIconInteractor.stop()
    }

    override fun onDispose() {
        synchronized(this) {
            flowMap.clear()
        }
        WifiIconInteractor.unBind()
        WifiIconRenderEngine.unBind()
    }

    override fun onSaveReloadState(): Any {
        return synchronized(this) {
            HashMap<String, Any?>().apply {
                put(KEY_CONTEXT, capturedContext.get())
                put(KEY_ICON_CONTROLLER, flowMap.keys.toMutableList())
                put(KEY_COROUTINE_SCOPE, WifiIconInteractor.coroutineScope)
                put(KEY_ORI_WIFI_ICON_FLOW, WifiIconInteractor.oriWifiIconFlow.real)
            }
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        (state as? HashMap<*, *>)?.let {
            val context = it[KEY_CONTEXT] as? Context
            val controllers = it[KEY_ICON_CONTROLLER] as? MutableList<*>
            val scope = it[KEY_COROUTINE_SCOPE]
            val oriWifiIconFlow = it[KEY_ORI_WIFI_ICON_FLOW]
            if (scope != null && oriWifiIconFlow != null) {
                WifiIconInteractor.bind(scope, oriWifiIconFlow)
            }
            context?.let { c -> capturedContext = WeakReference(c) }
            if (controllers != null) {
                synchronized(this@CustomWifiSignalIcon) {
                    controllers.forEach { controller ->
                        flowMap.getOrPut(controller) {
                            CustomWifiSnapshot(mutableListOf())
                        }
                    }
                }
                controllers.clear()
            }

            it.clear()
        }
    }

    private const val KEY_CONTEXT = "KEY_CONTEXT"
    private const val KEY_ICON_CONTROLLER = "KEY_ICON_CONTROLLER"
    private const val KEY_COROUTINE_SCOPE = "KEY_COROUTINE_SCOPE"
    private const val KEY_ORI_WIFI_ICON_FLOW = "KEY_ORI_WIFI_ICON_FLOW"

    private fun tryStart() {
        if (!isRunning) return

        WifiIconInteractor.start(configFlow) { network ->
            when {
                clzActive?.isInstance(network) == true -> {
                    d { "active: ${network?.toString()}" }
                    activeLevel?.get(network)?.let {
                        WifiSignalState.Visible((it * 4f / 3).roundToInt().coerceIn(0, 4))
                    } ?: WifiSignalState.Hidden
                }
                clzCarrierMerged?.isInstance(network) == true -> {
                    val level = carrierLevel?.get(network)
                    val total = carrierNumberOfLevels?.get(network)
                    if (level == null || total == null || total <= 0) {
                        WifiSignalState.Hidden
                    } else {
                        WifiSignalState.Visible((level * 4f / total).roundToInt().coerceIn(0, 4))
                    }
                }
                else -> WifiSignalState.Hidden
            }
        }
        val context = capturedContext.get() ?: return
        if (onContextReady(context)) {
            checkState()
        }
    }

    private fun onContextReady(context: Context): Boolean {
        val scope = WifiIconInteractor.coroutineScope ?: return false
        val token = captureActivation()
        return synchronized(this) {
            var subscribed = false
            flowMap.forEach { (iconController, snapshot) ->
                if (snapshot.flowJobs.isNotEmpty()) return@forEach
                // 刷新图标通用方法
                val renderIcon: (WifiSignalState) -> Unit = { state ->
                    val icon = if (state is WifiSignalState.Visible) {
                        WifiIconRenderEngine.getIcon(context, state.level)
                    } else {
                        null
                    }
                    mainHandler.post {
                        if (!isCurrentActivation(token)) return@post
                        if (icon != null) {
                            updateIcon(iconController, icon)
                            IconControllerCompat.setIconVisibility(iconController, Constants.IconSlots.CUSTOM_WIFI_SIGNAL, true)
                        } else {
                            IconControllerCompat.setIconVisibility(iconController, Constants.IconSlots.CUSTOM_WIFI_SIGNAL, false)
                        }
                    }
                }

                // 启动刷新图标的 Flow
                snapshot.flowJobs.apply {
                    forEach { FlowCompat.cancelJob(it) }
                    clear()
                }
                WifiIconInteractor.proxyWifiSignal.collectFlow(scope, renderIcon)?.let {
                    snapshot.flowJobs.add(it)
                    subscribed = true
                }
            }
            subscribed
        }
    }

    private fun checkState() {
        if (!isRunning) return

        val token = captureActivation()
        val newConfig = CustomWifiConfig.getCurrentConfig()
        val context = capturedContext.get()
        if (context != null) {
            // 初始化图标缓存
            HostExecutor.execute(
                tag = "PRELOAD_CUSTOM_WIFI_SVG",
                backgroundTask = {
                    WifiIconRenderEngine.bind(context, ResourcesUtils.status_bar_icon_height)
                    if (newConfig.style == 2) {
                        WifiIconRenderEngine.customSvgPath = runCatching {
                            module.openRemoteFile(Constants.REMOTE_FILE_CUSTOM_WIFI_SIGNAL).use { pfd ->
                                FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }
                            }
                        }.getOrNull() ?: ""
                    }
                    WifiIconRenderEngine.ensureConfig(context, newConfig)
                },
                runOnMain = true,
                onResult = {
                    if (!isCurrentActivation(token)) return@execute

                    configFlow.setValue(newConfig)
                    // 数据在图标就绪前到达，补一次刷新
                    WifiIconInteractor.proxyWifiSignal.getValue()?.let { state ->
                        synchronized(this@CustomWifiSignalIcon) {
                            flowMap.keys.forEach { iconController ->
                                val icon = if (state is WifiSignalState.Visible) {
                                    WifiIconRenderEngine.getIcon(context, state.level)
                                } else {
                                    null
                                }
                                if (icon != null) {
                                    updateIcon(iconController, icon)
                                    IconControllerCompat.setIconVisibility(
                                        iconController,
                                        Constants.IconSlots.CUSTOM_WIFI_SIGNAL,
                                        true
                                    )
                                } else {
                                    IconControllerCompat.setIconVisibility(
                                        iconController,
                                        Constants.IconSlots.CUSTOM_WIFI_SIGNAL,
                                        false
                                    )
                                }
                            }
                        }
                    }
                }
            )
        } else {
            configFlow.setValue(newConfig)
        }
        customWifiConfig = newConfig
    }

    private fun updateIcon(controller: Any, icon: Icon) {
        try {
            val list = fldStatusBarIconList?.get(controller)
            var holder = metGetIconHolder?.invoke(list, 0, Constants.IconSlots.CUSTOM_WIFI_SIGNAL)
            if (holder == null) {
                IconControllerCompat.setIcon(
                    controller,
                    null,
                    Constants.IconSlots.CUSTOM_WIFI_SIGNAL,
                    ResourcesUtils.stat_sys_wifi_signal_0
                )
                holder = metGetIconHolder?.invoke(list, 0, Constants.IconSlots.CUSTOM_WIFI_SIGNAL)
            }
            if (holder != null) {
                val statusBarIcon = fldIcon?.get(holder) ?: return
                fldPkg?.set(statusBarIcon, BuildConfig.APPLICATION_ID)
                fldRealIcon?.set(statusBarIcon, icon)
                metHandleSet?.invoke(controller, Constants.IconSlots.CUSTOM_WIFI_SIGNAL, holder)
            }
        } catch (t: Throwable) {
            e(t) { "Failed to update custom Wi-Fi signal icon" }
        }
    }
}
