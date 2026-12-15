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

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzCoroutineScope
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzPair
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.PairCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped
import java.util.WeakHashMap

object CellularIcon : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private val hideActivity by lazy { MutableStateFlowCompat(false) }
    private val hideType by lazy { MutableStateFlowCompat(false) }
    private val hideVoWifi by lazy { MutableStateFlowCompat(false) }
    private val hideVolte by lazy { MutableStateFlowCompat(false) }
    private val hideVolteNoService by lazy { MutableStateFlowCompat(false) }
    private val hideSpeechHD by lazy { MutableStateFlowCompat(false) }
    private val ignoreSysSettings by lazy { MutableStateFlowCompat(false) }
    private val hideRoamGlobal by lazy { MutableStateFlowCompat(false) }
    private val hideLargeRoam by lazy { MutableStateFlowCompat(false) }
    private val hideSmallRoam by lazy { MutableStateFlowCompat(false) }

    private data class FlowsSnapshot(
        val contextScope: Any?,
        val inOutVisible: Pair<Any?, MutableStateFlowCompat<Boolean>>,
        val mobileTypeVisible: Pair<Any?, MutableStateFlowCompat<Boolean>>,
        val mobileTypeImageVisible: Pair<Any?, MutableStateFlowCompat<Boolean>>,
        val vowifiVisible:Pair<Any?, MutableStateFlowCompat<Boolean>>,
        val speechHd: Pair<Any?, MutableStateFlowCompat<Boolean>>,
        val volteNoService: Pair<Any?, MutableStateFlowCompat<Boolean>>,
        val volteVisibleGlobal: Pair<Any?, MutableStateFlowCompat<Any?>>,
        val flowJobs: MutableList<Any?>,
    )

    private data class RoamFlowsSnapshot(
        val contextScope: Any?,
        val visibleR2Hd1: Any?,
        val isRoaming: Any?,
        val flowJobs: MutableList<Any?>,
    ) {
        var repMobileRoamVisible: MutableStateFlowCompat<Boolean>? = null
        var repSmallRoamVisible: MutableStateFlowCompat<Boolean>? = null
    }

    private data class RoamSettingSnapshot(
        val scope: Any,
        val original: ReadonlyStateFlowCompat<Boolean>,
        val proxy: MutableStateFlowCompat<Boolean>,
        val jobs: MutableList<Any?> = mutableListOf(),
    )

    private val clzMiuiCellularIconVM by "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MiuiCellularIconVM".lazyClassOrNull()

    private val flowMap: WeakHashMap<Any, FlowsSnapshot> = WeakHashMap()
    private val roamFlowMap: WeakHashMap<Any, RoamFlowsSnapshot> = WeakHashMap()
    private val roamSettingMap = WeakHashMap<Any, RoamSettingSnapshot>()


    override fun onInit() {
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_ACTIVITY.observe { hideActivity.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_TYPE.observe { hideType.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_VO_WIFI.observe { hideVoWifi.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_VOLTE.observe { hideVolte.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_VOLTE_NO_SERVICE.observe { hideVolteNoService.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_SPEECH_HD.observe { hideSpeechHD.setValue(it) }

        Preferences.SystemUI.StatusBar.IconTuner.IGNORE_SYS_SETTINGS.observe { ignoreSysSettings.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_ROAM_GLOBAL.observe { hideRoamGlobal.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_LARGE_ROAM.observe { hideLargeRoam.setValue(it) }
        Preferences.SystemUI.StatusBar.IconDetail.HIDE_CELLULAR_SMALL_ROAM.observe { hideSmallRoam.setValue(it) }

        updateSelfState(true)
    }

    override fun onStart() {
        val token = captureActivation()

        synchronized(this) {
            roamSettingMap.values.forEach(::initRoamSettingFlow)
            if (flowMap.isNotEmpty()) {
                flowMap.forEach { (_, snapshot) ->
                    initFlows(snapshot.contextScope, snapshot)
                }
            }
            if (roamFlowMap.isNotEmpty()) {
                roamFlowMap.forEach { (_, snapshot) ->
                    val proxyMobileRoamVisible = snapshot.repMobileRoamVisible
                    if (proxyMobileRoamVisible != null) {
                        FlowCompat.combineFlows(
                            snapshot.contextScope,
                            ReadonlyStateFlowCompat<Any?>().of(snapshot.visibleR2Hd1), null,
                            ReadonlyStateFlowCompat<Boolean>().of(snapshot.isRoaming), false,
                            hideRoamGlobal, false,
                            hideLargeRoam, false,
                            proxyMobileRoamVisible
                        ) { visibility, roaming, hideGlobal, hideLarge ->
                            !hideGlobal && !hideLarge && roaming && visibility?.let { it1 -> PairCompat.getSecond(it1) } == true
                        }.let { it1 -> snapshot.flowJobs.addAll(it1) }
                    }
                    val proxySmallRoamVisible = snapshot.repSmallRoamVisible
                    if (proxySmallRoamVisible != null) {
                        FlowCompat.combineFlows(
                            snapshot.contextScope,
                            ReadonlyStateFlowCompat<Any?>().of(snapshot.visibleR2Hd1), null,
                            ReadonlyStateFlowCompat<Boolean>().of(snapshot.isRoaming), false,
                            hideRoamGlobal, false,
                            hideSmallRoam, false,
                            proxySmallRoamVisible
                        ) { visibility, roaming, hideGlobal, hideSmall ->
                            !hideGlobal && !hideSmall && roaming && visibility?.let { it1 -> PairCompat.getFirst(it1) } == true
                        }.let { it1 -> snapshot.flowJobs.addAll(it1) }
                    }
                }
            }
        }
        val scope = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "scope"
        }?.toTyped<Any>()
        val inOutVisible = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "inOutVisible"
        }?.toTyped<Any>()
        val mobileTypeVisible = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "mobileTypeVisible"
        }?.toTyped<Any>()
        val mobileTypeImageVisible = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "mobileTypeImageVisible"
        }?.toTyped<Any>()
        val vowifiVisible = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "vowifiVisible"
        }?.toTyped<Any>()
        val speechHd = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "speechHd"
        }?.toTyped<Any>()
        val volteNoService = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "volteNoService"
        }?.toTyped<Any>()
        val volteVisibleGlobal = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "volteVisibleGlobal"
        }?.toTyped<Any>()
        $$$"com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MiuiMobileIconVMImpl$$ExternalSyntheticLambda0".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "invoke"
            }?.hook {
                val ori = proceed()
                val scope = ori?.let { scope?.get(it) }
                if (clzMiuiCellularIconVM?.isInstance(ori) == true && scope != null) {
                    val oriInOutVisible = inOutVisible?.get(ori)
                    val oriMobileTypeVisible = mobileTypeVisible?.get(ori)
                    val oriMobileTypeImageVisible = mobileTypeImageVisible?.get(ori)
                    val oriVowifiVisible = vowifiVisible?.get(ori)
                    val oriVolteVisibleGlobal = volteVisibleGlobal?.get(ori)
                    val oriVolteNoService = volteNoService?.get(ori)
                    val oriSpeechHd = speechHd?.get(ori)

                    val flowJobs = mutableListOf<Any?>()

                    val repInOutVisible = MutableStateFlowCompat(false)
                    val repMobileTypeVisible = MutableStateFlowCompat(false)
                    val repMobileTypeImageVisible = MutableStateFlowCompat(false)
                    val repVowifiVisible = MutableStateFlowCompat(false)
                    val repVolteVisibleGlobal = MutableStateFlowCompat<Any?>(
                        PairCompat.create(obj1 = false, obj2 = false)
                    )
                    val repVolteNoService = MutableStateFlowCompat(false)
                    val repSpeechHd = MutableStateFlowCompat(false)

                    synchronized(this@CellularIcon) {
                        if (!isCurrentActivation(token)) return@hook result(ori)

                        inOutVisible?.set(ori, repInOutVisible.toReadonlyStateFlow())
                        mobileTypeVisible?.set(ori, repMobileTypeVisible.toReadonlyStateFlow())
                        mobileTypeImageVisible?.set(ori, repMobileTypeImageVisible.toReadonlyStateFlow())
                        vowifiVisible?.set(ori, repVowifiVisible.toReadonlyStateFlow())
                        volteVisibleGlobal?.set(ori, repVolteVisibleGlobal.toReadonlyStateFlow())
                        volteNoService?.set(ori, repVolteNoService.toReadonlyStateFlow())
                        speechHd?.set(ori, repSpeechHd.toReadonlyStateFlow())

                        val snapshot = FlowsSnapshot(
                            contextScope = scope,
                            inOutVisible = oriInOutVisible to repInOutVisible,
                            mobileTypeVisible = oriMobileTypeVisible to repMobileTypeVisible,
                            mobileTypeImageVisible = oriMobileTypeImageVisible to repMobileTypeImageVisible,
                            vowifiVisible = oriVowifiVisible to repVowifiVisible,
                            volteVisibleGlobal = oriVolteVisibleGlobal to repVolteVisibleGlobal,
                            volteNoService = oriVolteNoService to repVolteNoService,
                            speechHd = oriSpeechHd to repSpeechHd,
                            flowJobs = flowJobs
                        )
                        initFlows(scope, snapshot)

                        flowMap[ori] = snapshot
                    }
                }
                result(ori)
            }
        }
        val visibleR2Hd1 = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "visibleR2Hd1"
        }?.toTyped<Any>()
        val isRoaming = clzMiuiCellularIconVM?.resolve()?.firstFieldOrNull {
            name = "isRoaming"
        }?.toTyped<Any>()
        clzMiuiCellularIconVM?.apply {
            resolve().firstMethodOrNull {
                name = "getMobileRoamVisible"
            }?.hook {
                val ori = proceed()
                val scope = scope?.get(thisObject)
                if (scope != null) {
                    synchronized(this@CellularIcon) {
                        if (!isCurrentActivation(token)) return@hook result(ori)

                        val snapshot = roamFlowMap.getOrPut(thisObject) {
                            val oriVisibleR2Hd1 = visibleR2Hd1?.get(thisObject)
                            val oriIsRoaming = isRoaming?.get(thisObject)
                            RoamFlowsSnapshot(
                                contextScope = scope,
                                visibleR2Hd1 = oriVisibleR2Hd1,
                                isRoaming = oriIsRoaming,
                                flowJobs = mutableListOf()
                            )
                        }
                        val proxy = snapshot.repMobileRoamVisible
                        if (proxy != null) {
                            return@hook result(proxy.toMutableStateFlow())
                        }
                        val repMobileRoamVisible = MutableStateFlowCompat(false)
                        FlowCompat.combineFlows(
                            snapshot.contextScope,
                            ReadonlyStateFlowCompat<Any?>().of(snapshot.visibleR2Hd1), null,
                            ReadonlyStateFlowCompat<Boolean>().of(snapshot.isRoaming), false,
                            hideRoamGlobal, false,
                            hideLargeRoam, false,
                            repMobileRoamVisible
                        ) { visibility, roaming, hideGlobal, hideLarge ->
                            !hideGlobal && !hideLarge && roaming && visibility?.let { PairCompat.getSecond(it) } == true
                        }.let { snapshot.flowJobs.addAll(it) }
                        snapshot.repMobileRoamVisible = repMobileRoamVisible
                        result(repMobileRoamVisible.toMutableStateFlow())
                    }
                } else {
                    result(ori)
                }
            }
            resolve().firstMethodOrNull {
                name = "getSmallRoamVisible"
            }?.hook {
                val ori = proceed()
                val scope = scope?.get(thisObject)
                if (scope != null) {
                    synchronized(this@CellularIcon) {
                        if (!isCurrentActivation(token)) return@hook result(ori)

                        val snapshot = roamFlowMap.getOrPut(thisObject) {
                            val oriVisibleR2Hd1 = visibleR2Hd1?.get(thisObject)
                            val oriIsRoaming = isRoaming?.get(thisObject)
                            RoamFlowsSnapshot(
                                contextScope = scope,
                                visibleR2Hd1 = oriVisibleR2Hd1,
                                isRoaming = oriIsRoaming,
                                flowJobs = mutableListOf()
                            )
                        }
                        val proxy = snapshot.repSmallRoamVisible
                        if (proxy != null) {
                            return@hook result(proxy.toMutableStateFlow())
                        }
                        val repSmallRoamVisible = MutableStateFlowCompat(false)
                        FlowCompat.combineFlows(
                            snapshot.contextScope,
                            ReadonlyStateFlowCompat<Any?>().of(snapshot.visibleR2Hd1), null,
                            ReadonlyStateFlowCompat<Boolean>().of(snapshot.isRoaming), false,
                            hideRoamGlobal, false,
                            hideSmallRoam, false,
                            repSmallRoamVisible
                        ) { visibility, roaming, hideGlobal, hideSmall ->
                            !hideGlobal && !hideSmall && roaming && visibility?.let { PairCompat.getFirst(it) } == true
                        }.let { snapshot.flowJobs.addAll(it) }
                        snapshot.repSmallRoamVisible = repSmallRoamVisible
                        result(repSmallRoamVisible.toMutableStateFlow())
                    }
                } else {
                    result(ori)
                }
            }
        }
        "com.android.systemui.statusbar.policy.StatusBarIconObserver".toClassOrNull()?.apply {
            val fldRoamSettingBlock = resolve().firstFieldOrNull {
                name = "roamSettingBlock"
            }?.toTyped<Any>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                val scope = args.firstOrNull { clzCoroutineScope?.isInstance(it) == true }
                val original = fldRoamSettingBlock?.get(thisObject)
                if (scope != null && original != null) {
                    synchronized(this@CellularIcon) {
                        if (isCurrentActivation(token) && !roamSettingMap.containsKey(thisObject)) {
                            val proxy = MutableStateFlowCompat(hideRoamGlobal.getValue() == true)
                            val replacement = proxy.toReadonlyStateFlow()
                            if (replacement != null) {
                                val snapshot = RoamSettingSnapshot(scope, ReadonlyStateFlowCompat<Boolean>().of(original), proxy)
                                fldRoamSettingBlock.set(thisObject, replacement)
                                roamSettingMap[thisObject] = snapshot
                                initRoamSettingFlow(snapshot)
                            }
                        }
                    }
                }
                result(ori)
            }
        }
    }

    override fun onStop() {
        synchronized(this) {
            roamSettingMap.values.flatMap { it.jobs }.forEach { FlowCompat.cancelJob(it) }
            roamSettingMap.clear()
            flowMap.flatMap { it.value.flowJobs }.forEach { FlowCompat.cancelJob(it) }
            flowMap.clear()
            roamFlowMap.flatMap { it.value.flowJobs }.forEach { FlowCompat.cancelJob(it) }
            roamFlowMap.clear()
        }
    }

    override fun onSaveReloadState(): Any {
        return synchronized(this) {
            HashMap<String, List<*>>().apply {
                put(KEY_ROAM_SETTING_MAP, roamSettingMap.map { (observer, snapshot) ->
                    listOf(observer, snapshot.scope, snapshot.original.real, snapshot.proxy.real)
                })
                put(
                    KEY_FLOW_MAP,
                    flowMap.map {
                        HashMap<String, Any?>().apply {
                            put(KEY_VM, it.key)
                            put(KEY_CONTEXT_SCOPE, it.value.contextScope)
                            put(KEY_IN_OUT_VISIBLE, listOf(it.value.inOutVisible.first, it.value.inOutVisible.second.real))
                            put(KEY_MOBILE_TYPE_VISIBLE, listOf(it.value.mobileTypeVisible.first, it.value.mobileTypeVisible.second.real))
                            put(KEY_MOBILE_TYPE_IMAGE_VISIBLE, listOf(it.value.mobileTypeImageVisible.first, it.value.mobileTypeImageVisible.second.real))
                            put(KEY_VO_WIFI_VISIBLE,listOf( it.value.vowifiVisible.first, it.value.vowifiVisible.second.real))
                            put(KEY_SPEECH_HD, listOf(it.value.speechHd.first, it.value.speechHd.second.real))
                            put(KEY_VOLTE_NO_SERVICE, listOf(it.value.volteNoService.first, it.value.volteNoService.second.real))
                            put(KEY_VOLTE_VISIBLE_GLOBAL, listOf(it.value.volteVisibleGlobal.first, it.value.volteVisibleGlobal.second.real))
                        }
                    }
                )
                put(
                    KEY_ROAM_FLOW_MAP,
                    roamFlowMap.map {
                        HashMap<String, Any?>().apply {
                            put(KEY_VM, it.key)
                            put(KEY_CONTEXT_SCOPE, it.value.contextScope)
                            put(KEY_VISIBLE_R2HD1, it.value.visibleR2Hd1)
                            put(KEY_IS_ROAMING, it.value.isRoaming)
                            put(KEY_PROXY_MOBILE_ROAM_VISIBLE, it.value.repMobileRoamVisible?.real)
                            put(KEY_PROXY_SMALL_ROAM_VISIBLE, it.value.repSmallRoamVisible?.real)
                        }
                    }
                )
            }
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        if (state !is HashMap<*, *>) return
        val roamSettings = (state[KEY_ROAM_SETTING_MAP] as? List<*>)?.filterIsInstance<List<*>>()
        synchronized(this) {
            roamSettings?.forEach { entry ->
                if (entry.size != 4) return@forEach
                val (observer, scope, original, proxy) = entry
                if (observer != null && scope != null && original != null && proxy != null) {
                    roamSettingMap[observer] = RoamSettingSnapshot(
                        scope,
                        ReadonlyStateFlowCompat<Boolean>().of(original),
                        MutableStateFlowCompat<Boolean>().of(proxy),
                    )
                }
            }
        }
        val flowList = (state[KEY_FLOW_MAP] as? List<*>)?.filterIsInstance<HashMap<*, *>>()
        flowList?.forEach {
            val vm = it[KEY_VM]
            val scope = it[KEY_CONTEXT_SCOPE]
            val inOutVisible = (it[KEY_IN_OUT_VISIBLE] as? List<*>)?.takeIf { it1 -> it1.size == 2 }
            val mobileTypeVisible = (it[KEY_MOBILE_TYPE_VISIBLE] as? List<*>)?.takeIf { it1 -> it1.size == 2 }
            val mobileTypeImageVisible = (it[KEY_MOBILE_TYPE_IMAGE_VISIBLE] as? List<*>)?.takeIf { it1 -> it1.size == 2 }
            val vowifiVisible = (it[KEY_VO_WIFI_VISIBLE] as? List<*>)?.takeIf { it1 -> it1.size == 2 }
            val speechHd = (it[KEY_SPEECH_HD] as? List<*>)?.takeIf { it1 -> it1.size == 2 }
            val volteNoService = (it[KEY_VOLTE_NO_SERVICE] as? List<*>)?.takeIf { it1 -> it1.size == 2 }
            val volteVisibleGlobal = (it[KEY_VOLTE_VISIBLE_GLOBAL] as? List<*>)?.takeIf { it1 -> it1.size == 2 }
            it.clear()
            if (
                vm != null && clzMiuiCellularIconVM?.isInstance(vm) == true &&
                inOutVisible != null && mobileTypeVisible != null && mobileTypeImageVisible != null &&
                vowifiVisible != null && speechHd != null && volteNoService != null && volteVisibleGlobal != null
            ) {
                val snapshot = FlowsSnapshot(
                    contextScope = scope,
                    inOutVisible = inOutVisible[0] to MutableStateFlowCompat<Boolean>().of(inOutVisible[1]),
                    mobileTypeVisible = mobileTypeVisible[0] to MutableStateFlowCompat<Boolean>().of(mobileTypeVisible[1]),
                    mobileTypeImageVisible = mobileTypeImageVisible[0] to MutableStateFlowCompat<Boolean>().of(mobileTypeImageVisible[1]),
                    vowifiVisible = vowifiVisible[0] to MutableStateFlowCompat<Boolean>().of(vowifiVisible[1]),
                    speechHd = speechHd[0] to MutableStateFlowCompat<Boolean>().of(speechHd[1]),
                    volteNoService = volteNoService[0] to MutableStateFlowCompat<Boolean>().of(volteNoService[1]),
                    volteVisibleGlobal = volteVisibleGlobal[0] to MutableStateFlowCompat<Any?>().of(volteVisibleGlobal[1]),
                    flowJobs = mutableListOf()
                )
                synchronized(this) {
                    flowMap[vm] = snapshot
                }
            }
        }
        val roamFlowList = (state[KEY_ROAM_FLOW_MAP] as? List<*>)?.filterIsInstance<HashMap<*, *>>()
        roamFlowList?.forEach {
            val vm = it[KEY_VM]
            val scope = it[KEY_CONTEXT_SCOPE]
            val visibleR2Hd1 = it[KEY_VISIBLE_R2HD1]
            val isRoaming = it[KEY_IS_ROAMING]
            val proxyMobileRoamVisible = it[KEY_PROXY_MOBILE_ROAM_VISIBLE]
            val proxySmallRoamVisible = it[KEY_PROXY_SMALL_ROAM_VISIBLE]
            it.clear()
            if (vm != null && scope != null && visibleR2Hd1 != null && isRoaming != null) {
                val snapshot = RoamFlowsSnapshot(
                    contextScope = scope,
                    visibleR2Hd1 = visibleR2Hd1,
                    isRoaming = isRoaming,
                    flowJobs = mutableListOf()
                )
                snapshot.repMobileRoamVisible = proxyMobileRoamVisible?.let { it1 -> MutableStateFlowCompat<Boolean>().of(it1) }
                snapshot.repSmallRoamVisible = proxySmallRoamVisible?.let { it1 -> MutableStateFlowCompat<Boolean>().of(it1) }
                synchronized(this) {
                    roamFlowMap[vm] = snapshot
                }
            }
        }
        state.clear()
    }

    private fun initRoamSettingFlow(snapshot: RoamSettingSnapshot) {
        FlowCompat.combineFlows(
            snapshot.scope,
            snapshot.original, null,
            hideRoamGlobal, hideRoamGlobal.getValue(),
            ignoreSysSettings, ignoreSysSettings.getValue(),
            snapshot.proxy,
        ) { original, hideRoam, ignoreSystem ->
            hideRoam || (!ignoreSystem && original)
        }.let { snapshot.jobs.addAll(it) }
    }

    private fun initFlows(scope: Any?, snapshot: FlowsSnapshot) {
        val flowJobs = snapshot.flowJobs
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Boolean>().of(snapshot.inOutVisible.first), false,
            hideActivity, false,
            snapshot.inOutVisible.second
        ) { ori, pref -> !pref && ori }.let { flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Boolean>().of(snapshot.mobileTypeVisible.first), false,
            hideType, false,
            snapshot.mobileTypeVisible.second
        ) { ori, pref -> !pref && ori }.let { flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Boolean>().of(snapshot.mobileTypeImageVisible.first), false,
            hideType, false,
            snapshot.mobileTypeImageVisible.second
        ) { ori, pref -> !pref && ori }.let { flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Boolean>().of(snapshot.vowifiVisible.first), false,
            hideVoWifi, false,
            snapshot.vowifiVisible.second
        ) { ori, pref -> !pref && ori }.let { flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Any?>().of(snapshot.volteVisibleGlobal.first), null,
            hideVolte, false,
            snapshot.volteVisibleGlobal.second
        ) { ori, pref ->
            if (ori != null && clzPair.isInstance(ori)) {
                PairCompat.create(
                    obj1 = !pref && PairCompat.getFirst(ori) == true,
                    obj2 = !pref && PairCompat.getSecond(ori) == true,
                )
            } else {
                ori
            }
        }.let { flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Boolean>().of(snapshot.volteNoService.first), false,
            hideVolteNoService, false,
            snapshot.volteNoService.second
        ) { ori, pref -> !pref && ori }.let { flowJobs.addAll(it) }
        FlowCompat.combineFlows(
            scope,
            ReadonlyStateFlowCompat<Boolean>().of(snapshot.speechHd.first), false,
            hideSpeechHD, false,
            snapshot.speechHd.second
        ) { ori, pref -> !pref && ori }.let { flowJobs.addAll(it) }
    }

    private const val KEY_FLOW_MAP = "KEY_FLOW_MAP"
    private const val KEY_VM = "KEY_VM"
    private const val KEY_CONTEXT_SCOPE = "KEY_CONTEXT_SCOPE"

    private const val KEY_IN_OUT_VISIBLE = "KEY_IN_OUT_VISIBLE"
    private const val KEY_MOBILE_TYPE_VISIBLE = "KEY_MOBILE_TYPE_VISIBLE"
    private const val KEY_MOBILE_TYPE_IMAGE_VISIBLE = "KEY_MOBILE_TYPE_IMAGE_VISIBLE"
    private const val KEY_VO_WIFI_VISIBLE = "KEY_VO_WIFI_VISIBLE"
    private const val KEY_SPEECH_HD = "KEY_SPEECH_HD"
    private const val KEY_VOLTE_NO_SERVICE = "KEY_VOLTE_NO_SERVICE"
    private const val KEY_VOLTE_VISIBLE_GLOBAL = "KEY_VOLTE_VISIBLE_GLOBAL"

    private const val KEY_ROAM_FLOW_MAP = "KEY_ROAM_FLOW_MAP"
    private const val KEY_ROAM_SETTING_MAP = "KEY_ROAM_SETTING_MAP"
    private const val KEY_VISIBLE_R2HD1 = "KEY_VISIBLE_R2HD1"
    private const val KEY_IS_ROAMING = "KEY_IS_ROAMING"
    private const val KEY_PROXY_MOBILE_ROAM_VISIBLE = "KEY_PROXY_MOBILE_ROAM_VISIBLE"
    private const val KEY_PROXY_SMALL_ROAM_VISIBLE = "KEY_PROXY_SMALL_ROAM_VISIBLE"
}
