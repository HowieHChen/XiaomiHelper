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
import android.view.View
import android.view.ViewGroup
import androidx.core.view.updatePaddingRelative
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.factory.dp
import java.lang.ref.WeakReference
import java.util.WeakHashMap

internal object HideUnavailableWifi : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.HIDE_WIFI_UNAVAILABLE.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        $$"com.android.systemui.statusbar.pipeline.wifi.ui.model.WifiIcon$Companion".toClassOrNull()?.apply {
            val clzWifiNetworkModeActive = $$"com.android.systemui.statusbar.pipeline.wifi.shared.model.WifiNetworkModel$Active".toClassOrNull()
            val clzWifiIconHidden = $$"com.android.systemui.statusbar.pipeline.wifi.ui.model.WifiIcon$Hidden".toClassOrNull()
                ?.resolve()?.firstFieldOrNull {
                    name = "INSTANCE"
                    modifiers(Modifiers.STATIC)
                }?.get()
            resolve().firstMethodOrNull {
                name = "fromModel"
            }?.hook {
                val networkModel = getArg(0)
                val hasInternet = getArg(4) as? Boolean ?: false
                if (
                    clzWifiNetworkModeActive?.isInstance(networkModel) == true &&
                    !hasInternet && clzWifiIconHidden != null
                ) {
                    result(clzWifiIconHidden)
                } else {
                    result(proceed())
                }
            }
        }
    }
}

internal object CustomizeWifiIconPadding : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    @Volatile
    private var paddingStart = Preferences.SystemUI.StatusBar.IconDetail.WIFI_PADDING_START_VAL.default
    @Volatile
    private var paddingEnd = Preferences.SystemUI.StatusBar.IconDetail.WIFI_PADDING_END_VAL.default

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.CUSTOM_WIFI_PADDING_HORIZON.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        registerStopCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.WIFI_PADDING_START_VAL.observe {
                paddingStart = it
            }
        )
        registerStopCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.WIFI_PADDING_END_VAL.observe {
                paddingEnd = it
            }
        )
        "com.android.systemui.statusbar.pipeline.wifi.ui.binder.MiuiWifiViewBinder".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "bind"
                parameterCount = 2
            }?.hook {
                val ori = proceed()
                (getArg(0) as? ViewGroup)?.findViewById<View>(ResourcesUtils.wifi_group)?.let {
                    it.updatePaddingRelative(
                        start = paddingStart.dp(it.context),
                        end = paddingEnd.dp(it.context)
                    )
                }
                result(ori)
            }
        }
    }
}

internal object WifiIcon : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private data class WifiFlowsSnapshot(
        val capturedContext: WeakReference<Context>,
        val coroutineScope: Any?,
        val activityInOutRes: Any?,
        val wifiStandard: Any?,
        val inoutLeft: Any?,
        val wifiIcon: Any?,
        val wifiNetwork: Any?,
        val proxyActivityInOutResFlow: MutableStateFlowCompat<Int>,
        val proxyWifiStandardFlow: MutableStateFlowCompat<Int>,
        val proxyInoutLeftFlow: MutableStateFlowCompat<Boolean>,
        val proxyWifiIconFlow: MutableStateFlowCompat<Any>,
        val flowJobs: MutableList<Any?>,
    )

    private data class WifiIconConfig(
        private val prefCustomWifi: Boolean,
        private val prefHideActivity: Boolean,
        private val prefActivityRight: Boolean,
        private val prefWifiStandardMode: Int,
        private val prefWifiStandardMap: IntArray,
    ) {
        val hideWifiIcon: Boolean
            get() = prefCustomWifi
        val hideActivity: Boolean
            get() = prefHideActivity
        val rightActivity: Boolean
            get() = prefActivityRight && hideStandard && !prefHideActivity
        val hideStandard: Boolean
            get() = prefWifiStandardMode == 1
        val modifyStandard: Boolean
            get() = prefWifiStandardMode in 1..3

        fun mapWifiStandard(oriStandard: Int): Int {
            return when (prefWifiStandardMode) {
                0 -> oriStandard
                2 -> oriStandard.takeIf { it in 4..8 } ?: 0
                3 -> {
                    if (oriStandard !in 4..8)  0
                    else prefWifiStandardMap[oriStandard - 4].takeUnless { it == -1 } ?: 0
                }
                else -> 0
            }
        }

        companion object {
            fun getCurrentConfig(): WifiIconConfig {
                return WifiIconConfig(
                    prefCustomWifi = Preferences.SystemUI.StatusBar.CustomWifi.ENABLED.get(),
                    prefHideActivity = Preferences.SystemUI.StatusBar.IconDetail.HIDE_WIFI_ACTIVITY.get(),
                    prefActivityRight = Preferences.SystemUI.StatusBar.IconDetail.WIFI_ACTIVITY_RIGHT.get(),
                    prefWifiStandardMode = Preferences.SystemUI.StatusBar.IconDetail.WIFI_STANDARD_MODE.get(),
                    prefWifiStandardMap = Preferences.SystemUI.StatusBar.IconDetail.WIFI_STANDARD_MAP.get().let {
                        parseWifiStandardMap(it)
                    } ?: intArrayOf(4, 5, 6, 7, 8)
                )
            }

            private fun parseWifiStandardMap(value: String): IntArray? {
                val values = value.trim().split(',', '，', ' ', '\n', '\t').filter(String::isNotBlank)
                if (values.size !in setOf(1, 5)) return null
                val mapping = values.map { it.toIntOrNull() ?: return null }
                return if (mapping.size == 1) IntArray(5) { mapping.first() } else mapping.toIntArray()
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as WifiIconConfig

            if (prefCustomWifi != other.prefCustomWifi) return false
            if (prefHideActivity != other.prefHideActivity) return false
            if (prefActivityRight != other.prefActivityRight) return false
            if (prefWifiStandardMode != other.prefWifiStandardMode) return false
            if (!prefWifiStandardMap.contentEquals(other.prefWifiStandardMap)) return false
            if (hideStandard != other.hideStandard) return false
            if (modifyStandard != other.modifyStandard) return false

            return true
        }

        override fun hashCode(): Int {
            var result = prefCustomWifi.hashCode()
            result = 31 * result + prefHideActivity.hashCode()
            result = 31 * result + prefActivityRight.hashCode()
            result = 31 * result + prefWifiStandardMode
            result = 31 * result + prefWifiStandardMap.contentHashCode()
            result = 31 * result + hideStandard.hashCode()
            result = 31 * result + modifyStandard.hashCode()
            return result
        }
    }

    private val flowMap: WeakHashMap<Any, WifiFlowsSnapshot> = WeakHashMap()

    private val wifiIconConfig by lazy { MutableStateFlowCompat<WifiIconConfig>(null) }

    private val clzWifiViewModel by "com.android.systemui.statusbar.pipeline.wifi.ui.viewmodel.WifiViewModel".lazyClassOrNull()
    private val clzHiddenWifiIcon by $$"com.android.systemui.statusbar.pipeline.wifi.ui.model.WifiIcon$Hidden".lazyClassOrNull()
    private val clzCarrierMergedWifiNetwork by $$"com.android.systemui.statusbar.pipeline.wifi.shared.model.WifiNetworkModel$CarrierMerged".lazyClassOrNull()
    private val clzActiveWifiNetwork by $$"com.android.systemui.statusbar.pipeline.wifi.shared.model.WifiNetworkModel$Active".lazyClassOrNull()

    private val hiddenWifiIcon by lazy {
        clzHiddenWifiIcon?.resolve()?.firstFieldOrNull {
            name = "INSTANCE"
        }?.get()
    }
    private val fldWifiExt by lazy {
        clzActiveWifiNetwork?.resolve()?.firstFieldOrNull {
            name = "ext"
        }?.toTyped<Any>()
    }
    private val clzMiuiWifiExt by "com.android.systemui.statusbar.pipeline.MiuiWifiExt".lazyClassOrNull()
    private val fldMeteredHint by lazy {
        clzMiuiWifiExt?.resolve()?.firstFieldOrNull {
            name = "meteredHint"
        }?.toTyped<Boolean>()
    }
    private val fldActualWifiStandard by lazy {
        clzMiuiWifiExt?.resolve()?.firstFieldOrNull {
            name = "wifiStandard"
        }?.toTyped<Int>()
    }
    private val clzSlaveWifiUtils by "com.miui.utils.SlaveWifiUtils".lazyClassOrNull()
    private val metGetSlaveWifiUtils by lazy {
        clzSlaveWifiUtils?.resolve()?.firstMethodOrNull {
            name = "getInstance"
            parameterCount = 1
        }?.toTyped<Any>()
    }
    private val metGetSlaveConnectionInfo by lazy {
        clzSlaveWifiUtils?.resolve()?.firstMethodOrNull {
            name = "getWifiSlaveConnectionInfo"
            parameterCount = 0
        }?.toTyped<Any>()
    }
    private val metGetWifiStandard by lazy {
        "android.net.wifi.WifiInfo".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "getWifiStandard"
            parameterCount = 0
        }?.toTyped<Int>()
    }

    override fun onInit() {
        listOf(
            Preferences.SystemUI.StatusBar.CustomWifi.ENABLED,
            Preferences.SystemUI.StatusBar.IconDetail.HIDE_WIFI_ACTIVITY,
            Preferences.SystemUI.StatusBar.IconDetail.WIFI_ACTIVITY_RIGHT,
            Preferences.SystemUI.StatusBar.IconDetail.WIFI_STANDARD_MODE,
            Preferences.SystemUI.StatusBar.IconDetail.WIFI_STANDARD_MAP,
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

        synchronized(this) {
            if (flowMap.isNotEmpty()) {
                flowMap.forEach { (_, snapshot) ->
                    initFlows(snapshot.coroutineScope, snapshot)
                }
            }
        }

        "com.android.systemui.statusbar.pipeline.wifi.ui.viewmodel.WifiViewModel".toClassOrNull()?.apply {
            val fldActivityInOutRes = resolve().firstFieldOrNull {
                name = "activityInOutRes"
            }?.toTyped<Any>()
            val fldWifiStandard = resolve().firstFieldOrNull {
                name = "wifiStandard"
            }?.toTyped<Any>()
            val fldWifiIcon = resolve().firstFieldOrNull {
                name = "wifiIcon"
            }?.toTyped<Any>()
            val fldInoutLeft = resolve().firstFieldOrNull {
                name = "inoutLeft"
            }?.toTyped<Any>()
            val clzWifiInteractor = "com.android.systemui.statusbar.pipeline.wifi.domain.interactor.WifiInteractorImpl".toClassOrNull()
            val fldWifiNetwork = clzWifiInteractor?.resolve()?.firstFieldOrNull {
                name = "wifiNetwork"
            }?.toTyped<Any>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                val oriActivityInOutRes = fldActivityInOutRes?.get(thisObject)
                val oriWifiStandard = fldWifiStandard?.get(thisObject)
                val oriInoutLeft = fldInoutLeft?.get(thisObject)

                val interactor = args.firstOrNull { clzWifiInteractor?.isInstance(it) == true }
                val coroutineScope = args.firstOrNull { CommonClassUtils.clzCoroutineScope?.isInstance(it) == true }
                val context = args.firstOrNull { it is Context } as? Context
                val iconFlow = fldWifiIcon?.get(thisObject)
                val networkFlow = interactor?.let { fldWifiNetwork?.get(it) }

                if (
                    oriActivityInOutRes != null && oriWifiStandard != null && oriInoutLeft != null &&
                    coroutineScope != null && context != null && iconFlow != null && networkFlow != null
                ) {
                    synchronized(this@WifiIcon) {
                        if (!isCurrentActivation(token)) return@hook result(ori)

                        val snapshot = WifiFlowsSnapshot(
                            capturedContext = WeakReference(context),
                            coroutineScope = coroutineScope,
                            activityInOutRes = oriActivityInOutRes,
                            wifiStandard = oriWifiStandard,
                            inoutLeft = oriInoutLeft,
                            wifiIcon = iconFlow,
                            wifiNetwork = networkFlow,
                            proxyActivityInOutResFlow = MutableStateFlowCompat(0),
                            proxyWifiStandardFlow = MutableStateFlowCompat(0),
                            proxyInoutLeftFlow = MutableStateFlowCompat(false),
                            proxyWifiIconFlow = MutableStateFlowCompat(null),
                            flowJobs = mutableListOf()
                        )

                        initFlows(coroutineScope, snapshot)

                        fldActivityInOutRes.set(thisObject, snapshot.proxyActivityInOutResFlow.toReadonlyStateFlow())
                        fldWifiStandard.set(thisObject, snapshot.proxyWifiStandardFlow.toReadonlyStateFlow())
                        fldInoutLeft.set(thisObject, snapshot.proxyInoutLeftFlow.toReadonlyStateFlow())
                        fldWifiIcon.set(thisObject, snapshot.proxyWifiIconFlow.toReadonlyStateFlow())

                        flowMap[thisObject] = snapshot
                    }
                }
                result(ori)
            }
        }
    }

    override fun onStop() {
        synchronized(this) {
            flowMap.flatMap { it.value.flowJobs }.forEach { FlowCompat.cancelJob(it) }
            flowMap.clear()
        }
    }

    override fun onSaveReloadState(): Any {
        return synchronized(this) {
            flowMap.map {
                HashMap<String, Any?>().apply {
                    put(KEY_VM, it.key)
                    put(KEY_CONTEXT, it.value.capturedContext.get())
                    put(KEY_COROUTINE_SCOPE, it.value.coroutineScope)
                    put(KEY_ACTIVITY_IN_OUT_RES, it.value.activityInOutRes)
                    put(KEY_WIFI_STANDARD, it.value.wifiStandard)
                    put(KEY_IN_OUT_LEFT, it.value.inoutLeft)
                    put(KEY_WIFI_ICON, it.value.wifiIcon)
                    put(KEY_WIFI_NETWORK, it.value.wifiNetwork)
                    put(KEY_PROXY_ACTIVITY_IN_OUT_RES, it.value.proxyActivityInOutResFlow.real)
                    put(KEY_PROXY_WIFI_STANDARD, it.value.proxyWifiStandardFlow.real)
                    put(KEY_PROXY_IN_OUT_LEFT, it.value.proxyInoutLeftFlow.real)
                    put(KEY_PROXY_WIFI_ICON, it.value.proxyWifiIconFlow.real)
                }
            }.toMutableList()
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        val list = state as? MutableList<*>
        val flowList = list?.filterIsInstance<HashMap<*, *>>()
        flowList?.forEach {
            val vm = it[KEY_VM]
            val context = it[KEY_CONTEXT] as? Context
            val scope = it[KEY_COROUTINE_SCOPE]
            val activityInOutRes = it[KEY_ACTIVITY_IN_OUT_RES]
            val wifiStandard = it[KEY_WIFI_STANDARD]
            val inoutLeft = it[KEY_IN_OUT_LEFT]
            val wifiIcon = it[KEY_WIFI_ICON]
            val wifiNetwork = it[KEY_WIFI_NETWORK]
            val proxyActivityInOutResFlow = it[KEY_PROXY_ACTIVITY_IN_OUT_RES]
            val proxyWifiStandardFlow = it[KEY_PROXY_WIFI_STANDARD]
            val proxyInOutLeftFlow = it[KEY_PROXY_IN_OUT_LEFT]
            val proxyWifiIconFlow = it[KEY_PROXY_WIFI_ICON]
            if (
                vm != null && clzWifiViewModel?.isInstance(vm) == true &&
                context != null && scope != null &&
                activityInOutRes != null && wifiStandard != null && inoutLeft != null && wifiIcon != null && wifiNetwork != null &&
                proxyActivityInOutResFlow != null && proxyWifiStandardFlow != null && proxyInOutLeftFlow != null && proxyWifiIconFlow != null
            ) {
                val snapshot = WifiFlowsSnapshot(
                    capturedContext = WeakReference(context),
                    coroutineScope = scope,
                    activityInOutRes = activityInOutRes,
                    wifiStandard = wifiStandard,
                    inoutLeft = inoutLeft,
                    wifiIcon = wifiIcon,
                    wifiNetwork = wifiNetwork,
                    proxyActivityInOutResFlow = MutableStateFlowCompat<Int>().of(proxyActivityInOutResFlow),
                    proxyWifiStandardFlow = MutableStateFlowCompat<Int>().of(proxyWifiStandardFlow),
                    proxyInoutLeftFlow = MutableStateFlowCompat<Boolean>().of(proxyInOutLeftFlow),
                    proxyWifiIconFlow = MutableStateFlowCompat<Any>().of(proxyWifiIconFlow),
                    flowJobs = mutableListOf()
                )
                synchronized(this) {
                    flowMap[vm] = snapshot
                }
            }
        }
        list?.clear()
    }

    private fun initFlows(scope: Any?, snapshot: WifiFlowsSnapshot) {
        FlowCompat.combineFlows(
            scope,
            snapshot.wifiIcon.let { ReadonlyStateFlowCompat<Any>().of(it) }, null,
            wifiIconConfig, null,
            snapshot.proxyWifiIconFlow
        ) { ori, config ->
            if (config.hideWifiIcon) (hiddenWifiIcon ?: ori) else ori
        }.let { snapshot.flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            snapshot.activityInOutRes.let { ReadonlyStateFlowCompat<Int>().of(it) }, null,
            wifiIconConfig, null,
            snapshot.proxyActivityInOutResFlow
        ) { ori, config ->
            if (config.hideActivity) 0 else ori
        }.let { snapshot.flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            snapshot.inoutLeft.let { ReadonlyStateFlowCompat<Boolean>().of(it) }, null,
            wifiIconConfig, null,
            snapshot.proxyInoutLeftFlow
        ) { ori, config ->
            ori && !config.rightActivity
        }.let { snapshot.flowJobs.addAll(it) }
        val context = snapshot.capturedContext.get()
        FlowCompat.combineFlows(
            scope,
            snapshot.wifiStandard.let { ReadonlyStateFlowCompat<Int>().of(it) }, null,
            snapshot.wifiIcon.let { ReadonlyStateFlowCompat<Any>().of(it) }, null,
            snapshot.wifiNetwork.let { ReadonlyStateFlowCompat<Any>().of(it) }, null,
            wifiIconConfig, null,
            snapshot.proxyWifiStandardFlow
        ) { ori, icon, network, config ->
            if (!config.modifyStandard) {
                ori
            } else if (config.hideStandard) {
                0
            } else {
                if (
                    clzHiddenWifiIcon?.isInstance(icon) == true ||
                    clzCarrierMergedWifiNetwork?.isInstance(network) == true
                ) {
                    0
                } else {
                    val standard = if (clzActiveWifiNetwork?.isInstance(network) == true) {
                        val ext = fldWifiExt?.get(network)
                        if (ext == null || fldMeteredHint?.get(ext) == true) 0
                        else fldActualWifiStandard?.get(ext) ?: 0
                    } else {
                        val slaveUtils = context?.let { metGetSlaveWifiUtils?.invoke(null, it) }
                        val slaveInfo = metGetSlaveConnectionInfo?.invoke(slaveUtils)
                        metGetWifiStandard?.invoke(slaveInfo) ?: 0
                    }
                    config.mapWifiStandard(standard)
                }
            }
        }.let { snapshot.flowJobs.addAll(it) }
    }

    private fun checkState() {
        val newConfig = WifiIconConfig.getCurrentConfig()
        wifiIconConfig.setValue(newConfig)
    }

    private const val KEY_VM = "KEY_VM"
    private const val KEY_CONTEXT = "KEY_CONTEXT"
    private const val KEY_COROUTINE_SCOPE = "KEY_COROUTINE_SCOPE"
    private const val KEY_ACTIVITY_IN_OUT_RES = "KEY_ACTIVITY_IN_OUT_RES"
    private const val KEY_WIFI_STANDARD = "KEY_WIFI_STANDARD"
    private const val KEY_IN_OUT_LEFT = "KEY_IN_OUT_LEFT"
    private const val KEY_WIFI_ICON = "KEY_WIFI_ICON"
    private const val KEY_WIFI_NETWORK = "KEY_WIFI_NETWORK"
    private const val KEY_PROXY_ACTIVITY_IN_OUT_RES = "KEY_PROXY_ACTIVITY_IN_OUT_RES"
    private const val KEY_PROXY_WIFI_STANDARD = "KEY_PROXY_WIFI_STANDARD"
    private const val KEY_PROXY_IN_OUT_LEFT = "KEY_PROXY_IN_OUT_LEFT"
    private const val KEY_PROXY_WIFI_ICON = "KEY_PROXY_WIFI_ICON"
}