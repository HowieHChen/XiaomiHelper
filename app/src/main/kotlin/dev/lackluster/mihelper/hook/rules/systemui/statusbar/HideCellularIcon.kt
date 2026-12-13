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

import android.telephony.SubscriptionManager
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.extraOf
import dev.lackluster.mihelper.hook.utils.toTyped
import java.util.WeakHashMap

object HideCellularIcon : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private data class HideSimConfig(
        private val prefEnableCustomCellularIcon: Boolean,
        private val prefHideSimOne: Boolean,
        private val prefHideSimTwo: Boolean,
        private val prefHideSimAuto: Boolean,
    ) {
        val effective: Boolean
            get() = prefEnableCustomCellularIcon || prefHideSimOne || prefHideSimTwo || prefHideSimAuto

        val hideAll: Boolean
            get() = prefEnableCustomCellularIcon

        val hideSimAuto: Boolean
            get() = !prefEnableCustomCellularIcon && prefHideSimAuto

        val hideSimOne: Boolean
            get() = prefEnableCustomCellularIcon || prefHideSimOne

        val hideSimTwo: Boolean
            get() = prefEnableCustomCellularIcon || prefHideSimTwo

        companion object {
            fun getCurrentConfig(): HideSimConfig {
                return HideSimConfig(
                    prefEnableCustomCellularIcon = Preferences.SystemUI.StatusBar.StackedMobile.ENABLED.get(),
                    prefHideSimOne = Preferences.SystemUI.StatusBar.IconDetail.HIDE_SIM_ONE.get(),
                    prefHideSimTwo = Preferences.SystemUI.StatusBar.IconDetail.HIDE_SIM_TWO.get(),
                    prefHideSimAuto = Preferences.SystemUI.StatusBar.IconDetail.HIDE_SIM_AUTO.get(),
                )
            }
        }
    }

    private data class MobileFlowsSnapshot(
        val subId: Int,
        val coroutineScope: Any?,
        val isVisible: Any?,
        val defaultDataSubIdFlow: Any?,
        val slotIndexFlow: MutableStateFlowCompat<Int>,
        val proxyFlow: MutableStateFlowCompat<Boolean>,
        val flowJobs: MutableList<Any?>,
    )

    private var Any.defDataSubIdFlow by extraOf<Any>("KEY_DEF_DATA_CONFIG_FLOW")

    private val hideSimConfig by lazy { MutableStateFlowCompat<HideSimConfig>(null) }

    private val flowMap: WeakHashMap<Any, MobileFlowsSnapshot> = WeakHashMap()

    private val clzMobileIconViewModel by "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MobileIconViewModel".lazyClassOrNull()

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.StackedMobile.ENABLED.observe(false) {
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.HIDE_SIM_ONE.observe(false) {
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.HIDE_SIM_TWO.observe(false) {
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.HIDE_SIM_AUTO.observe(false) {
                checkState()
            }
        )
        checkState()
        updateSelfState(true)
    }

    override fun onStart() {
        val token = captureActivation()

        val slotCheckList = mutableListOf<MobileFlowsSnapshot>()
        synchronized(this) {
            if (flowMap.isNotEmpty()) {
                flowMap.forEach { (_, snapshot) ->
                    initFlows(snapshot.coroutineScope, snapshot)
                    val slotIndex = SubscriptionManager.getSlotIndex(snapshot.subId)
                    if (slotIndex == -1) {
                        slotCheckList.add(snapshot)
                    } else {
                        snapshot.slotIndexFlow.setValue(slotIndex)
                    }
                }
            }
        }
        slotCheckList.forEach {
            startSlotCheck(it.subId, it.slotIndexFlow)
        }
        slotCheckList.clear()

        val clzMobileIconsInteractorImpl = "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MobileIconsInteractorImpl".toClassOrNull()
        val metGetMobileConnectionInteractorForSubId = clzMobileIconsInteractorImpl?.resolve()?.firstMethodOrNull {
            name = "getMobileConnectionInteractorForSubId"
        }?.self
        clzMobileIconsInteractorImpl?.apply {
            val defaultDataSubId = resolve().firstFieldOrNull {
                name = "defaultDataSubId"
            }?.toTyped<Any>()
            metGetMobileConnectionInteractorForSubId?.hook {
                val mobileIconInteractor = proceed()
                val defaultDataSubIdFlow = defaultDataSubId?.get(thisObject)
                mobileIconInteractor.defDataSubIdFlow = defaultDataSubIdFlow
                result(mobileIconInteractor)
            }
        }
        val fldSubscriptionId = clzMobileIconViewModel?.resolve()?.firstFieldOrNull {
            name = "subscriptionId"
        }?.toTyped<Int>()
        val fldIsVisible = clzMobileIconViewModel?.resolve()?.firstFieldOrNull {
            name = "isVisible"
        }?.toTyped<Any>()

        $$$"com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MiuiMobileIconVMImpl$$ExternalSyntheticLambda0".toClassOrNull()?.apply {
            val fldMobileIconViewModel = resolve().firstFieldOrNull {
                type("com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MobileIconViewModel")
            }?.toTyped<Any>()
            val fldMobileIconInteractor = resolve().firstFieldOrNull {
                type("com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MobileIconInteractor")
            }?.toTyped<Any>()
            val fldContextScope = resolve().firstFieldOrNull {
                type("kotlinx.coroutines.internal.ContextScope")
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "invoke"
            }?.hook {
                val mobileIconViewModel = fldMobileIconViewModel?.get(thisObject)
                val coroutineScope = fldContextScope?.get(thisObject)
                val mobileIconInteractor = fldMobileIconInteractor?.get(thisObject)

                val subId = mobileIconViewModel?.let { fldSubscriptionId?.get(it) }
                val defaultDataSubIdFlow = mobileIconInteractor?.defDataSubIdFlow
                if (subId != null && coroutineScope != null && defaultDataSubIdFlow != null) {
                    val slotIndex = SubscriptionManager.getSlotIndex(subId)

                    val oriVisibleFlow = fldIsVisible?.get(mobileIconViewModel)
                    val slotIndexFlow = MutableStateFlowCompat(slotIndex)

                    synchronized(this@HideCellularIcon) {
                        if (!isCurrentActivation(token)) return@hook result(proceed())

                        flowMap.mapNotNull { it.key.takeIf { _ -> it.value.subId == subId }}.forEach {
                            flowMap.remove(it)?.flowJobs?.forEach { job ->
                                FlowCompat.cancelJob(job)
                            }
                        }

                        val snapshot = MobileFlowsSnapshot(
                            subId = subId,
                            coroutineScope = coroutineScope,
                            isVisible = oriVisibleFlow,
                            defaultDataSubIdFlow = defaultDataSubIdFlow,
                            slotIndexFlow = slotIndexFlow,
                            proxyFlow = MutableStateFlowCompat(false),
                            flowJobs = mutableListOf()
                        )
                        initFlows(coroutineScope, snapshot)
                        fldIsVisible?.set(mobileIconViewModel, snapshot.proxyFlow.toReadonlyStateFlow())

                        flowMap[mobileIconViewModel] = snapshot
                    }

                    if (slotIndex == -1) {
                        startSlotCheck(subId, slotIndexFlow)
                    }
                }
                result(proceed())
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
                    put(KEY_SUB_ID, it.value.subId)
                    put(KEY_COROUTINE_SCOPE, it.value.coroutineScope)
                    put(KEY_IS_VISIBLE, it.value.isVisible)
                    put(KEY_DEF_DATA_SUB_ID, it.value.defaultDataSubIdFlow)
                    put(KEY_SLOT_INDEX, it.value.slotIndexFlow.real)
                    put(KEY_PROXY_FLOW, it.value.proxyFlow.real)
                }
            }.toMutableList()
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        val list = state as? MutableList<*>
        val flowList = list?.filterIsInstance<HashMap<*, *>>()
        flowList?.forEach {
            val vm = it[KEY_VM]
            val subId = it[KEY_SUB_ID] as? Int
            val scope = it[KEY_COROUTINE_SCOPE]
            val isVisible = it[KEY_IS_VISIBLE]
            val defSubId = it[KEY_DEF_DATA_SUB_ID]
            val slotIndex = it[KEY_SLOT_INDEX]
            val proxyFlow = it[KEY_PROXY_FLOW]
            if (
                vm != null && clzMobileIconViewModel?.isInstance(vm) == true && subId != null &&
                isVisible != null && defSubId != null && slotIndex != null && proxyFlow != null
            ) {
                val snapshot = MobileFlowsSnapshot(
                    subId = subId,
                    coroutineScope = scope,
                    isVisible = isVisible,
                    defaultDataSubIdFlow = defSubId,
                    slotIndexFlow = MutableStateFlowCompat<Int>().of(slotIndex),
                    proxyFlow = MutableStateFlowCompat<Boolean>().of(proxyFlow),
                    flowJobs = mutableListOf()
                )
                synchronized(this) {
                    flowMap[vm] = snapshot
                }
            }
        }
        list?.clear()
    }

    private fun initFlows(scope: Any?, snapshot: MobileFlowsSnapshot) {
        val flowJobs = snapshot.flowJobs
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Boolean>().of(snapshot.isVisible), null,
            ReadonlyStateFlowCompat<Int?>().of(snapshot.defaultDataSubIdFlow), null,
            snapshot.slotIndexFlow, -1,
            hideSimConfig, null,
            snapshot.proxyFlow
        ) { oriVisible, defSubId, slot, config ->
            oriVisible && when {
                !config.effective -> true
                config.hideAll -> false
                config.hideSimAuto -> defSubId == snapshot.subId
                slot == -1 -> false
                config.hideSimOne && slot == 0 -> false
                config.hideSimTwo && slot == 1 -> false
                else -> true
            }
        }.let {
            flowJobs.addAll(it)
        }
    }

    private fun startSlotCheck(subId: Int, slotIndexFlow: MutableStateFlowCompat<Int>) {
        HostExecutor.execute(
            tag = "CheckSlotIndex_${subId}",
            backgroundTask = {
                var slot = -1
                var currentDelayMs = 200L
                val maxRetries = 8

                for (i in 0 until maxRetries) {
                    try {
                        Thread.sleep(currentDelayMs)
                    } catch (t: InterruptedException) {
                        e(t) { "Canceled!" }
                        Thread.currentThread().interrupt()
                        return@execute -1
                    }

                    slot = SubscriptionManager.getSlotIndex(subId)

                    if (slot != -1) {
                        d { "MobileIconViewModel: Slot resolved! subId=$subId, slotIndex=$slot, attempts=${i + 1}" }
                        break
                    }
                    currentDelayMs *= 2
                }
                return@execute slot.takeIf { it >= 0 } ?: -2
            },
            runOnMain = true,
            onResult = { slotIndexFlow.setValue(it) }
        )
    }

    private fun checkState() {
        val newConfig = HideSimConfig.getCurrentConfig()
        hideSimConfig.setValue(newConfig)
    }
    private const val KEY_VM = "KEY_VM"
    private const val KEY_SUB_ID = "KEY_SUB_ID"
    private const val KEY_COROUTINE_SCOPE = "KEY_COROUTINE_SCOPE"
    private const val KEY_IS_VISIBLE = "KEY_IS_VISIBLE"
    private const val KEY_DEF_DATA_SUB_ID = "KEY_DEF_DATA_SUB_ID"
    private const val KEY_SLOT_INDEX = "KEY_SLOT_INDEX"
    private const val KEY_PROXY_FLOW = "KEY_PROXY_FLOW"
}