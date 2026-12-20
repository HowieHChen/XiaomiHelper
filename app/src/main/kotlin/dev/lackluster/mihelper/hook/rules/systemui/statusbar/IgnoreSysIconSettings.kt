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

import android.os.Handler
import android.os.Looper
import android.os.Message
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import com.highcapable.kavaref.extension.classOf
import com.highcapable.kavaref.extension.isNotSubclassOf
import dev.lackluster.mihelper.data.Constants.IconSlots
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import java.lang.ref.WeakReference
import java.util.WeakHashMap

object IgnoreSysIconSettings : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private data class IconObserverSnapshot(
        val coroutineScope: Any?,
        val oriStatusBarIconShow: MutableStateFlowCompat<String>,
        val proxyStatusBarIconShowFlow: MutableStateFlowCompat<String>,
        val flowJobs: MutableList<Any?>,
    )

    private data class Config(
        val ignoreSystem: Boolean,
        val privacy: Int,
        val networkSpeed: Int,
    ) {
        companion object {
            fun getCurrentConfig(): Config {
                return Config(
                    ignoreSystem = Preferences.SystemUI.StatusBar.IconTuner.IGNORE_SYS_SETTINGS.get(),
                    privacy = Preferences.SystemUI.StatusBar.IconTuner.PRIVACY.get(),
                    networkSpeed = Preferences.SystemUI.StatusBar.IconTuner.NET_SPEED.get(),
                )
            }
        }
    }

    private val flowMap: WeakHashMap<Any, IconObserverSnapshot> = WeakHashMap()
    private val config by lazy { MutableStateFlowCompat<Config>(null) }

    private val networkSpeedControllers = WeakHashMap<Any, Unit>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val networkSpeedControllerClass by "com.android.systemui.statusbar.policy.NetworkSpeedController".lazyClassOrNull()
    private val refreshNetworkSpeed by lazy {
        networkSpeedControllerClass?.resolve()?.firstMethodOrNull {
            name { it.contains("updateShowNetworkSpeed") }
            modifiers(Modifiers.STATIC)
        }?.toTyped<Unit>()
    }
    @Volatile private var networkSpeedOverride: Boolean? = null
    private val refreshNetworkSpeedTask = Runnable {
        if (isActive && isRunning) {
            val controllers = synchronized(networkSpeedControllers) { networkSpeedControllers.keys.toList() }
            refreshNetworkSpeedFromSystem(controllers)
        }
    }

    override fun onInit() {
        listOf(
            Preferences.SystemUI.StatusBar.IconTuner.IGNORE_SYS_SETTINGS,
            Preferences.SystemUI.StatusBar.IconTuner.PRIVACY,
            Preferences.SystemUI.StatusBar.IconTuner.NET_SPEED,
        ).forEach {
            registerDisposeCleanup(
                it.observe(false) {
                    checkState()
                }
            )
        }
        checkState()
        updateSelfState(true)
    }

    override fun onStart() {
        val token = captureActivation()
        installNetworkSpeedHooks(token)
        val handoffFlowMap = synchronized(this) {
            flowMap.toMutableMap()
        }

        val clzStatusBarIconObserver = "com.android.systemui.statusbar.policy.StatusBarIconObserver".toClassOrNull()
        val metLoadStatusBarIcon = clzStatusBarIconObserver?.resolve()?.firstMethodOrNull {
            name = "loadStatusBarIcon"
        }?.toTyped<String>()

        $$"com.android.systemui.statusbar.policy.StatusBarIconObserver$statusBarIconObserver$1".toClassOrNull()?.apply {
            val fldObserver = resolve().firstFieldOrNull {
                type("com.android.systemui.statusbar.policy.StatusBarIconObserver")
            } ?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "onChange"
            }?.hook {
                val observer = fldObserver?.get(thisObject)
                synchronized(this@IgnoreSysIconSettings) {
                    val oriFlow = observer?.let { flowMap[it] }?.oriStatusBarIconShow
                    if (oriFlow != null) {
                        metLoadStatusBarIcon?.invoke(observer)?.let {
                            oriFlow.setValue(it)
                        }
                        return@hook result(null)
                    }
                }
                result(proceed())
            }
        }

        clzStatusBarIconObserver?.apply {
            val fldStatusBarIconShow = resolve().firstFieldOrNull {
                name = "statusBarIconShow"
            }?.toTyped<Any>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                val oriFlow = fldStatusBarIconShow?.get(thisObject)
                val coroutineScope = args.firstOrNull { CommonClassUtils.clzCoroutineScope?.isInstance(it) == true }

                if (oriFlow != null && coroutineScope != null) {
                    synchronized(this@IgnoreSysIconSettings) {
                        if (!isCurrentActivation(token)) return@hook result(ori)

                        val snapshot = IconObserverSnapshot(
                            coroutineScope = coroutineScope,
                            oriStatusBarIconShow = oriFlow.let { MutableStateFlowCompat<String>().of(it) },
                            proxyStatusBarIconShowFlow = MutableStateFlowCompat(""),
                            flowJobs = mutableListOf()
                        )

                        initFlows(coroutineScope, snapshot)

                        fldStatusBarIconShow.set(thisObject, snapshot.proxyStatusBarIconShowFlow.real)

                        flowMap[thisObject] = snapshot
                    }
                }
                result(ori)
            }
        }

        "com.android.systemui.statusbar.phone.MiuiHomePrivacyController".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "onPromptInfoChanged"
            }?.hook {
                val newArgs = args.toTypedArray()
                if (config.getValue()?.privacy == 2) {
                    newArgs[0] = null
                }
                result(proceed(newArgs))
            }
        }

        if (handoffFlowMap.isNotEmpty()) {
            synchronized(this) {
                handoffFlowMap.forEach { (observer, snapshot) ->
                    metLoadStatusBarIcon?.invoke(observer)?.let {
                        snapshot.oriStatusBarIconShow.setValue(it)
                    }
                    initFlows(snapshot.coroutineScope, snapshot)
                }
            }
        }
        handoffFlowMap.clear()
    }

    override fun onReloadReady() {
        requestNetworkSpeedRefresh()
    }

    override fun onStop() {
        mainHandler.removeCallbacks(refreshNetworkSpeedTask)
        val controllers = synchronized(networkSpeedControllers) {
            networkSpeedControllers.keys.toList().also { networkSpeedControllers.clear() }
        }
        if (controllers.isNotEmpty()) mainHandler.post { refreshNetworkSpeedFromSystem(controllers) }
        synchronized(this) {
            flowMap.flatMap { it.value.flowJobs }.forEach { FlowCompat.cancelJob(it) }
            flowMap.clear()
        }
    }

    override fun onSaveReloadState(): Any {
        val observers = synchronized(this) {
            flowMap.map {
                HashMap<String, Any?>().apply {
                    put(KEY_OBSERVER, it.key)
                    put(KEY_COROUTINE_SCOPE, it.value.coroutineScope)
                    put(KEY_ORI_FLOW, it.value.oriStatusBarIconShow.real)
                    put(KEY_PROXY_FLOW, it.value.proxyStatusBarIconShowFlow.real)
                }
            }.toMutableList()
        }
        val controllers = synchronized(networkSpeedControllers) {
            ArrayList(networkSpeedControllers.keys.map { WeakReference(it) })
        }
        return hashMapOf(KEY_ICON_OBSERVERS to observers, KEY_NETWORK_SPEED_CONTROLLERS to controllers)
    }

    override fun onRestoreReloadState(state: Any?) {
        val saved = state as? Map<*, *>
        val controllers = saved?.get(KEY_NETWORK_SPEED_CONTROLLERS) as? List<*>
        controllers?.forEach { reference ->
            (reference as? WeakReference<*>)?.get()?.let { rememberNetworkSpeedController(it) }
        }
        val list = (saved?.get(KEY_ICON_OBSERVERS) ?: state) as? MutableList<*>
        val flowList = list?.filterIsInstance<HashMap<*, *>>()
        flowList?.forEach {
            val observer = it[KEY_OBSERVER]
            val scope = it[KEY_COROUTINE_SCOPE]
            val oriFlow = it[KEY_ORI_FLOW]
            val proxyFlow = it[KEY_PROXY_FLOW]
            if (observer != null && scope != null && oriFlow != null && proxyFlow != null) {
                val snapshot = IconObserverSnapshot(
                    coroutineScope = scope,
                    oriStatusBarIconShow = MutableStateFlowCompat<String>().of(oriFlow),
                    proxyStatusBarIconShowFlow = MutableStateFlowCompat<String>().of(proxyFlow),
                    flowJobs = mutableListOf()
                )
                flowMap[observer] = snapshot
            }
        }
        list?.clear()
    }

    @Synchronized
    private fun checkState() {
        if (!isActive) return
        val newConfig = Config.getCurrentConfig()
        val override = if (newConfig.ignoreSystem) newConfig.networkSpeed != 4 else null
        val refresh = override != networkSpeedOverride
        networkSpeedOverride = override
        config.setValue(newConfig)
        if (refresh && isRunning) requestNetworkSpeedRefresh()
    }

    private fun installNetworkSpeedHooks(token: Long) {
        val controllerClass = networkSpeedControllerClass ?: return
        if (refreshNetworkSpeed == null) return
        val handlerField = controllerClass.resolve().firstFieldOrNull { name = "mHandler" } ?: return
        val handlerClass = handlerField.self.type
        if (handlerClass == classOf<Handler>() || handlerClass isNotSubclassOf classOf<Handler>()) return
        val mainHandlerField = handlerField.toTyped<Handler>()
        val owner = handlerClass.resolve().firstFieldOrNull { type(controllerClass) }?.toTyped<Any>() ?: return
        val handleMessage = handlerClass.resolve().firstMethodOrNull {
            name = "handleMessage"
            parameters(Message::class)
        } ?: return

        handleMessage.hook(id = "ignore-system-icons.network-speed-setting") {
            val message = getArg(0) as? Message ?: return@hook result(proceed())
            if (message.what != NETWORK_SPEED_SETTING_MESSAGE || !isCurrentActivation(token)) {
                return@hook result(proceed())
            }
            val originalValue = message.obj as? Boolean ?: return@hook result(proceed())
            val controller = owner.get(thisObject) ?: return@hook result(proceed())
            if (thisObject !== mainHandlerField.get(controller)) return@hook result(proceed())
            rememberNetworkSpeedController(controller)

            // 队列里保留系统读到的值，到主线程消费时才决定是否覆盖。
            val override = networkSpeedOverride
            if (override == null || override == originalValue) return@hook result(proceed())
            message.obj = override
            try {
                result(proceed())
            } finally {
                message.obj = originalValue
            }
        }
        controllerClass.declaredConstructors.asIterable().hookAll(id = "ignore-system-icons.network-speed-controller") {
            val original = proceed()
            val controller = thisObject
            if (controller != null && isCurrentActivation(token) && mainHandlerField.get(controller) != null &&
                rememberNetworkSpeedController(controller) && networkSpeedOverride != null
            ) {
                requestNetworkSpeedRefresh()
            }
            result(original)
        }
    }

    private fun rememberNetworkSpeedController(controller: Any): Boolean = synchronized(networkSpeedControllers) {
        networkSpeedControllers.put(controller, Unit) == null
    }

    private fun requestNetworkSpeedRefresh() {
        mainHandler.removeCallbacks(refreshNetworkSpeedTask)
        mainHandler.post(refreshNetworkSpeedTask)
    }

    private fun refreshNetworkSpeedFromSystem(controllers: List<Any>) {
        val method = refreshNetworkSpeed ?: return
        controllers.forEach { controller ->
            runCatching {
                method.invoke(null, controller)
            }.onFailure { e(it) { "Failed to refresh the system network speed setting" } }
        }
    }

    private fun initFlows(scope: Any?, snapshot: IconObserverSnapshot) {
        FlowCompat.combineFlows(
            scope,
            snapshot.oriStatusBarIconShow, null,
            config, null,
            snapshot.proxyStatusBarIconShowFlow
        ) { ori, config ->
            if (config.ignoreSystem) {
                mutableSetOf()
            } else {
                ori.split(',').toMutableSet()
            }.apply {
                if (config.privacy != 0) add("privacy")
                if (config.networkSpeed == 4) add(IconSlots.NETWORK_SPEED)
            }.joinToString(",")
        }.let {
            snapshot.flowJobs.addAll(it)
        }
    }

    private const val KEY_OBSERVER = "KEY_OBSERVER"
    private const val KEY_COROUTINE_SCOPE = "KEY_COROUTINE_SCOPE"
    private const val KEY_ORI_FLOW = "KEY_ORI_FLOW"
    private const val KEY_PROXY_FLOW = "KEY_PROXY_FLOW"
    private const val KEY_ICON_OBSERVERS = "KEY_ICON_OBSERVERS"
    private const val KEY_NETWORK_SPEED_CONTROLLERS = "KEY_NETWORK_SPEED_CONTROLLERS"
    private const val NETWORK_SPEED_SETTING_MESSAGE = 100002
}
