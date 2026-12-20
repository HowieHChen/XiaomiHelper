/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This file is part of XiaomiHelper project
 * Copyright (C) 2023 HowieHChen, howie.dev@outlook.com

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
import android.view.ViewGroup
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.hyperx.ui.preference.core.PreferenceKey
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.data.Constants.COMPOUND_ICON_REAL_SLOTS
import dev.lackluster.mihelper.data.Constants.IconSlots
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiKeyguardStatusBarView
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat.collectFlow
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.lazyGet
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.toTyped
import java.util.WeakHashMap

object IconManager : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private data class FlowSnapshot(
        val isStatusBar: Boolean,
        val iconManager: Any?,
        var disposableHandle: Any? = null,
    )
    private val iconPositionAutoReorder by Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION_REORDER.lazyGet()

    private val leftContainerMode by Preferences.SystemUI.StatusBar.IconTuner.LEFT_CONTAINER.lazyGet()

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val clzMiuiIconManagerUtils by "com.android.systemui.statusbar.phone.MiuiIconManagerUtils".lazyClassOrNull()
    private val fldRightBlockList by lazy {
        clzMiuiIconManagerUtils?.resolve()?.firstFieldOrNull {
            name = "RIGHT_BLOCK_LIST"
            modifiers(Modifiers.STATIC)
        }?.toTyped<MutableList<String>>()
    }
    private val fldControlCenterBlockList by lazy {
        clzMiuiIconManagerUtils?.resolve()?.firstFieldOrNull {
            name = "CONTROL_CENTER_BLOCK_LIST"
            modifiers(Modifiers.STATIC)
        }?.toTyped<MutableList<String>>()
    }
    private val clzMiuiStatusIconContainer by "com.android.systemui.statusbar.views.MiuiStatusIconContainer".lazyClassOrNull()
    private val metSetIgnoredSlots by lazy {
        clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "setIgnoredSlots"
        }?.toTyped<Unit>()
    }
    private val clzIconManager by "com.android.systemui.statusbar.phone.ui.IconManager".lazyClassOrNull()
    private val metSetBlockList by lazy {
        clzIconManager?.resolve()?.firstMethodOrNull {
            name = "setBlockList"
        }?.toTyped<Unit>()
    }
    private val oriRightBlockList by lazy { fldRightBlockList?.get(null)?.toMutableList() ?: mutableListOf() }
    private val oriControlCenterBlockList by lazy { fldControlCenterBlockList?.get(null)?.toMutableList() ?: mutableListOf() }

    private val statusBarBlockListFlow by lazy { MutableStateFlowCompat<MutableList<String>>(mutableListOf()) }
    private val controlCenterBlockListFlow by lazy { MutableStateFlowCompat<MutableList<String>>(mutableListOf()) }
    private val allSlotsFlow by lazy { MutableStateFlowCompat<List<String>>(emptyList()) }

    private val flowMap: WeakHashMap<ViewGroup, FlowSnapshot> = WeakHashMap()

    override fun onInit() {
        listOf(
            Preferences.SystemUI.StatusBar.IconTuner.NO_SIM,
            Preferences.SystemUI.StatusBar.IconTuner.AIRPLANE,
            Preferences.SystemUI.StatusBar.IconTuner.WIFI,
            Preferences.SystemUI.StatusBar.IconTuner.WIFI,
            Preferences.SystemUI.StatusBar.IconTuner.HOTSPOT,
            Preferences.SystemUI.StatusBar.IconTuner.VPN,
            Preferences.SystemUI.StatusBar.IconTuner.NET_SPEED,
            Preferences.SystemUI.StatusBar.IconTuner.BLUETOOTH,
            Preferences.SystemUI.StatusBar.IconTuner.BLUETOOTH_BATTERY,
            Preferences.SystemUI.StatusBar.IconTuner.HANDLE_BATTERY,
            Preferences.SystemUI.StatusBar.IconTuner.NFC,
            Preferences.SystemUI.StatusBar.IconTuner.LOCATION,
            Preferences.SystemUI.StatusBar.IconTuner.LOCATION,
            Preferences.SystemUI.StatusBar.IconTuner.WIRELESS_HEADSET,
            Preferences.SystemUI.StatusBar.IconTuner.PHONE,
            Preferences.SystemUI.StatusBar.IconTuner.PAD,
            Preferences.SystemUI.StatusBar.IconTuner.PC,
            Preferences.SystemUI.StatusBar.IconTuner.SOUND_BOX_GROUP,
            Preferences.SystemUI.StatusBar.IconTuner.STEREO,
            Preferences.SystemUI.StatusBar.IconTuner.SOUND_BOX_SCREEN,
            Preferences.SystemUI.StatusBar.IconTuner.SOUND_BOX,
            Preferences.SystemUI.StatusBar.IconTuner.TV,
            Preferences.SystemUI.StatusBar.IconTuner.GLASSES,
            Preferences.SystemUI.StatusBar.IconTuner.CAR,
            Preferences.SystemUI.StatusBar.IconTuner.CAMERA,
            Preferences.SystemUI.StatusBar.IconTuner.DIST_COMPUTE,
            Preferences.SystemUI.StatusBar.IconTuner.HEADSET,
            Preferences.SystemUI.StatusBar.IconTuner.ALARM_CLOCK,
            Preferences.SystemUI.StatusBar.IconTuner.ZEN,
            Preferences.SystemUI.StatusBar.IconTuner.VOLUME,
            Preferences.SystemUI.StatusBar.IconTuner.SECOND_SPACE,
            Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_COMPOUND_ICON,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_LOCATION,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_ALARM_CLOCK,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_ZEN,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_VOLUME,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_HOTSPOT,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_NET_SPEED,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_EXT_BLOCK_LIST,
            Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION,
            Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION_VAL,
            Preferences.SystemUI.StatusBar.StackedMobile.STACKED_MOBILE_ICON,
            Preferences.SystemUI.StatusBar.StackedMobile.STACKED_MOBILE_TYPE,
            Preferences.SystemUI.StatusBar.StackedMobile.SINGLE_MOBILE_SIM1,
            Preferences.SystemUI.StatusBar.StackedMobile.SINGLE_MOBILE_SIM2,
            Preferences.SystemUI.StatusBar.CustomWifi.CUSTOM_WIFI_ICON,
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

        val statusBarBlockList = statusBarBlockListFlow.getValue() ?: oriRightBlockList
        val controlCenterBlockList = controlCenterBlockListFlow.getValue() ?: oriControlCenterBlockList
        val allSlots = allSlotsFlow.getValue()

        synchronized(this) {
            if (flowMap.isNotEmpty()) {
                mainHandler.post {
                    flowMap.forEach { (statusBar, snapshot) ->
                        snapshot.disposableHandle = if (snapshot.isStatusBar) {
                            statusBar.collectStatusBarList(snapshot.iconManager)
                        } else {
                            statusBar.collectControlCenterList(snapshot.iconManager)
                        }
                    }
                }
            }
        }

        fldRightBlockList?.set(null, statusBarBlockList)
        fldControlCenterBlockList?.set(null, controlCenterBlockList)

        val clzStatusBarIconList = "com.android.systemui.statusbar.phone.ui.StatusBarIconList".toClassOrNull()
        val fldSlots = clzStatusBarIconList?.resolve()?.firstFieldOrNull {
            name = "mSlots"
        }?.toTyped<ArrayList<Any?>>()
        val clzSlot = $$"com.android.systemui.statusbar.phone.ui.StatusBarIconList$Slot".toClassOrNull()
        val ctorSlot = clzSlot?.resolve()?.firstConstructorOrNull {
            parameters(String::class)
        }?.toTyped()
        "com.android.systemui.statusbar.dagger.CentralSurfacesDependenciesModule_ProvideStatusBarIconListFactory".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "provideStatusBarIconList"
            }?.hook {
                val ori = proceed()
                val oriSlots = fldSlots?.get(ori)
                if (oriSlots != null && !allSlots.isNullOrEmpty()) {
                    oriSlots.clear()
                    if (iconPositionAutoReorder) {
                        val stackedMobileSlots = listOf(
                            IconSlots.STACKED_MOBILE_TYPE,
                            IconSlots.STACKED_MOBILE_ICON,
                            IconSlots.SINGLE_MOBILE_SIM1,
                            IconSlots.SINGLE_MOBILE_SIM2,
                        )
                        allSlots.sortedBy {
                            (it !in statusBarBlockList) || (it in stackedMobileSlots)
                        }
                    } else {
                        allSlots
                    }.forEach { name ->
                        ctorSlot?.newInstance(name)?.let {
                            oriSlots.add(it)
                        }
                    }
                }
                result(ori)
            }
        }
        // ControlCenterFakeStatusIcons
        "com.android.systemui.controlcenter.phone.widget.ControlCenterFakeStatusIcons".toClassOrNull()?.apply {
            val fldCcFakeStatusBarIcons = resolve().firstFieldOrNull {
                name = "delegate"
            }?.toTyped<Any>()
            val clzCcFakeStatusBarIcons = "com.android.systemui.controlcenter.header.CcFakeStatusBarIcons".toClassOrNull()
            val fldStatusIcons = clzCcFakeStatusBarIcons?.resolve()?.firstFieldOrNull {
                name = "statusIcons"
            }?.toTyped<ViewGroup>()
            val fldIconManager = clzCcFakeStatusBarIcons?.resolve()?.firstFieldOrNull {
                name = "iconManager"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "onAttachedToWindow"
            }?.hook {
                d { "ControlCenterFakeStatusIcons.onAttachedToWindow" }
                val ori = proceed()
                val statusIcons = fldCcFakeStatusBarIcons?.get(thisObject)?.let {
                    fldStatusIcons?.get(it)
                }
                val iconManager = fldCcFakeStatusBarIcons?.get(thisObject)?.let {
                    fldIconManager?.get(it)
                }
                if (statusIcons != null && iconManager != null) {
                    synchronized(this@IconManager) {
                        if (!isCurrentActivation(token) || flowMap.containsKey(statusIcons)) return@hook result(ori)

                        flowMap[statusIcons] = FlowSnapshot(
                            true,
                            iconManager,
                            statusIcons.collectStatusBarList(iconManager)
                        )
                    }
                }
                result(ori)
            }
        }
        // MiuiKeyguardStatusBarView
        "com.android.systemui.statusbar.phone.KeyguardStatusBarViewController".toClassOrNull()?.apply {
            val fldStatusIconContainer = clzMiuiKeyguardStatusBarView?.resolve()?.firstFieldOrNull {
                name = "mStatusIconContainer"
                superclass()
            }?.toTyped<ViewGroup>()
            val fldTintedIconManager = clzMiuiKeyguardStatusBarView?.resolve()?.firstFieldOrNull {
                name = "mTintedIconManager"
            }?.toTyped<Any>()
            val fldView = resolve().firstFieldOrNull {
                name = "mView"
                superclass()
            }?.toTyped<ViewGroup>()
            resolve().firstMethodOrNull {
                name = "onViewAttached"
            }?.hook {
                val ori = proceed()
                val miuiKeyguardStatusBarView = fldView?.get(thisObject) ?: return@hook result(ori)
                val statusIconContainer = fldStatusIconContainer?.get(miuiKeyguardStatusBarView)
                val iconManager = fldTintedIconManager?.get(miuiKeyguardStatusBarView)
                if (statusIconContainer != null && iconManager != null) {
                    synchronized(this@IconManager) {
                        if (
                            !isCurrentActivation(token) || flowMap[statusIconContainer]?.iconManager == iconManager
                        ) return@hook result(ori)

                        flowMap[statusIconContainer]?.disposableHandle?.let { FlowCompat.dispose(it) }

                        flowMap[statusIconContainer] = FlowSnapshot(
                            true,
                            iconManager,
                            statusIconContainer.collectStatusBarList(iconManager)
                        )
                    }
                }
                result(ori)
            }
        }
        // MiuiPhoneStatusBarView
        "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView".toClassOrNull()?.apply {
            val fldStatusBarStatusIcons = resolve().firstFieldOrNull {
                name = "mStatusBarStatusIcons"
            }?.toTyped<ViewGroup>()
            val fldDarkIconManager = resolve().firstFieldOrNull {
                name = "mDarkIconManager"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "setDarkIconManager"
            }?.hook {
                val ori = proceed()
                val statusBarStatusIcons = fldStatusBarStatusIcons?.get(thisObject)
                val iconManager = fldDarkIconManager?.get(thisObject)
                if (statusBarStatusIcons != null && iconManager != null) {
                    synchronized(this@IconManager) {
                        if (
                            !isCurrentActivation(token) || flowMap[statusBarStatusIcons]?.iconManager == iconManager
                        ) return@hook result(ori)

                        flowMap[statusBarStatusIcons]?.disposableHandle?.let { FlowCompat.dispose(it) }

                        flowMap[statusBarStatusIcons] = FlowSnapshot(
                            true,
                            iconManager,
                            statusBarStatusIcons.collectStatusBarList(iconManager)
                        )
                    }
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "updateCutoutLocation"
            }?.hook {
                val ori = proceed()
                val statusBarStatusIcons = fldStatusBarStatusIcons?.get(thisObject)
                val iconManager = fldDarkIconManager?.get(thisObject)
                val blockList = statusBarBlockListFlow.getValue()
                if (statusBarStatusIcons != null && iconManager != null && blockList != null) {
                    metSetBlockList?.invoke(iconManager, blockList)
                    metSetIgnoredSlots?.invoke(statusBarStatusIcons, blockList)
                }
                result(ori)
            }
        }
        "com.android.systemui.statusbar.pipeline.shared.ui.viewmodel.HomeStatusBarViewModelImpl".toClassOrNull()?.apply {
            val fldIconBlockList = resolve().firstFieldOrNull {
                name = "iconBlockList"
            }?.toTyped<Any>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                statusBarBlockListFlow.toReadonlyStateFlow()?.let { fldIconBlockList?.set(thisObject, it) }
                result(ori)
            }
        }
        // ControlCenterStatusBarIcon
        "com.android.systemui.controlcenter.phone.widget.ControlCenterStatusBarIcon".toClassOrNull()?.apply {
            val fldCcStatusBarIcons = resolve().firstFieldOrNull {
                name = "delegate"
            }?.toTyped<Any>()
            val clzCcStatusBarIcons = "com.android.systemui.controlcenter.header.CcStatusBarIcons".toClassOrNull()
            val fldStatusIcons = clzCcStatusBarIcons?.resolve()?.firstFieldOrNull {
                name = "statusIcons"
            }?.toTyped<ViewGroup>()
            val fldIconManager = clzCcStatusBarIcons?.resolve()?.firstFieldOrNull {
                name = "iconManager"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "onAttachedToWindow"
            }?.hook {
                d { "ControlCenterStatusBarIcon.onAttachedToWindow" }
                val ori = proceed()
                val statusIcons = fldCcStatusBarIcons?.get(thisObject)?.let {
                    fldStatusIcons?.get(it)
                }
                val iconManager = fldCcStatusBarIcons?.get(thisObject)?.let {
                    fldIconManager?.get(it)
                }
                if (statusIcons != null && iconManager != null) {
                    synchronized(this@IconManager) {
                        if (
                            !isCurrentActivation(token) || flowMap[statusIcons]?.iconManager == iconManager
                        ) return@hook result(ori)

                        flowMap[statusIcons]?.disposableHandle?.let { FlowCompat.dispose(it) }

                        flowMap[statusIcons] = FlowSnapshot(
                            false,
                            iconManager,
                            statusIcons.collectControlCenterList(iconManager)
                        )
                    }
                }
                result(ori)
            }
        }
        // MiuiQSHeaderView
        "com.android.systemui.qs.MiuiQSHeaderView".toClassOrNull()?.apply {
            val fldStatusIconContainer = resolve().firstFieldOrNull {
                name = "mStatusIconContainer"
            }?.toTyped<ViewGroup>()
            val fldIconManager = resolve().firstFieldOrNull {
                name = "mIconManager"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "setDependency"
            }?.hook {
                d { "MiuiQSHeaderView.setDependency" }
                val ori = proceed()
                val statusIconContainer = fldStatusIconContainer?.get(thisObject)
                val iconManager = fldIconManager?.get(thisObject)
                if (statusIconContainer != null && iconManager != null) {
                    synchronized(this@IconManager) {
                        if (
                            !isCurrentActivation(token) || flowMap[statusIconContainer]?.iconManager == iconManager
                        ) return@hook result(ori)

                        flowMap[statusIconContainer]?.disposableHandle?.let { FlowCompat.dispose(it) }

                        flowMap[statusIconContainer] = FlowSnapshot(
                            false,
                            iconManager,
                            statusIconContainer.collectControlCenterList(iconManager)
                        )
                    }
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "applyVisibility"
            }?.hook {
                d { "MiuiQSHeaderView.applyVisibility" }
                val ori = proceed()
                val statusIconContainer = fldStatusIconContainer?.get(thisObject)
                val iconManager = fldIconManager?.get(thisObject)
                if (statusIconContainer != null && iconManager != null) {
                    synchronized(this@IconManager) {
                        if (
                            !isCurrentActivation(token) || flowMap[statusIconContainer]?.iconManager == iconManager
                        ) return@hook result(ori)

                        flowMap[statusIconContainer]?.disposableHandle?.let { FlowCompat.dispose(it) }

                        flowMap[statusIconContainer] = FlowSnapshot(
                            false,
                            iconManager,
                            statusIconContainer.collectControlCenterList(iconManager)
                        )
                    }
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onAttachedToWindow"
            }?.hook {
                d { "MiuiQSHeaderView.onAttachedToWindow" }
                val ori = proceed()
                val statusBarStatusIcons = fldStatusIconContainer?.get(thisObject)
                val iconManager = fldIconManager?.get(thisObject)
                val blockList = controlCenterBlockListFlow.getValue()
                if (statusBarStatusIcons != null && iconManager != null && blockList != null) {
                    metSetBlockList?.invoke(iconManager, blockList)
                    metSetIgnoredSlots?.invoke(statusBarStatusIcons, blockList)
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onFinishInflate"
            }?.hook {
                d { "MiuiQSHeaderView.onFinishInflate" }
                result(proceed())
            }
        }
    }

    override fun onStop() {
        synchronized(this) {
            flowMap.mapNotNull {
                it.value.disposableHandle
            }.let { list ->
                mainHandler.post {
                    list.forEach {
                        FlowCompat.dispose(it) }
                }
            }
            flowMap.clear()
        }
    }

    override fun onSaveReloadState(): Any {
        return synchronized(this) {
            HashMap<String, Any?>().apply {
                put(
                    KEY_FLOW_MAP,
                    flowMap.map {
                        HashMap<String, Any?>().apply {
                            put(KEY_STATUS_ICON_CONTAINER, it.key)
                            put(KEY_IS_STATUS_BAR, it.value.isStatusBar)
                            put(KEY_ICON_MANAGER, it.value.iconManager)
                        }
                    }.toMutableList()
                )
                put(KEY_ORI_BAR_LIST, oriRightBlockList)
                put(KEY_ORI_CC_LIST, oriControlCenterBlockList)
                put(KEY_STATUS_BAR_BLOCK_LIST_FLOW, statusBarBlockListFlow.real)
            }
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        if (state !is HashMap<*, *>) return
        val list = (state[KEY_FLOW_MAP] as? MutableList<*>)
        val flowList = list?.filterIsInstance<HashMap<*, *>>()
        flowList?.forEach {
            val iconContainer = it[KEY_STATUS_ICON_CONTAINER] as? ViewGroup
            val isStatusBar = it[KEY_IS_STATUS_BAR] as? Boolean
            val iconManager = it[KEY_ICON_MANAGER]
            if (iconContainer != null && isStatusBar != null && iconManager != null) {
                synchronized(this) {
                    flowMap[iconContainer] = FlowSnapshot(isStatusBar, iconManager)
                }
            }
        }
        val oriBarList = (state[KEY_ORI_BAR_LIST] as? MutableList<*>)
        oriBarList?.filterIsInstance<String>()?.let {
            oriRightBlockList.clear()
            oriRightBlockList.addAll(it)
        }
        oriBarList?.clear()
        val oriCcList = (state[KEY_ORI_CC_LIST] as? MutableList<*>)
        oriCcList?.filterIsInstance<String>()?.let {
            oriControlCenterBlockList.clear()
            oriControlCenterBlockList.addAll(it)
        }
        oriCcList?.clear()
        list?.clear()
        state[KEY_STATUS_BAR_BLOCK_LIST_FLOW]?.let { flow ->
            statusBarBlockListFlow.of(flow)
        }
        state.clear()
    }

    private fun ViewGroup.collectStatusBarList(iconManager: Any?): Any? {
        return this.collectFlow(
            statusBarBlockListFlow,
            FlowCompat.MainDispatcher
        ) {
            metSetBlockList?.invoke(iconManager, it)
            metSetIgnoredSlots?.invoke(this, it)
        }
    }
    private fun ViewGroup.collectControlCenterList(iconManager: Any?): Any? {
        return this.collectFlow(
            controlCenterBlockListFlow,
            FlowCompat.MainDispatcher
        ) {
            metSetBlockList?.invoke(iconManager, it)
            metSetIgnoredSlots?.invoke(this, it)
        }
    }

    private fun handleIcon(key: PreferenceKey<Int>, name: String, statusBarList: MutableList<String>, controlList: MutableList<String>) {
        val overrideValue = when (key) {
            Preferences.SystemUI.StatusBar.StackedMobile.SINGLE_MOBILE_SIM1,
            Preferences.SystemUI.StatusBar.StackedMobile.SINGLE_MOBILE_SIM2 -> {
                val real = key.get()
                if (real == 0) 4 else real
            }

            Preferences.SystemUI.StatusBar.CustomWifi.CUSTOM_WIFI_ICON -> {
                val real = key.get()
                if (real == 0) 1 else real
            }
            else -> key.get()
        }
        when (overrideValue) {
            1 -> {
                if (statusBarList.contains(name)) statusBarList.remove(name)
                if (controlList.contains(name)) controlList.remove(name)
            }
            2 -> {
                if (statusBarList.contains(name)) statusBarList.remove(name)
                if (!controlList.contains(name)) controlList.add(name)
            }
            3 -> {
                if (!statusBarList.contains(name)) statusBarList.add(name)
                if (controlList.contains(name)) controlList.remove(name)
            }
            4 -> {
                if (!statusBarList.contains(name)) statusBarList.add(name)
                if (!controlList.contains(name)) controlList.add(name)
            }
            else -> return
        }
    }

    private fun updateBlockList(
        oriStatusBarBlockList: List<String>,
        oriControlCenterBlockList: List<String>,
        leftSlots: List<String>,
    ): Pair<MutableList<String>, MutableList<String>> {
        val statusBarBlockList = oriStatusBarBlockList.toMutableList()
        val controlCenterBlockList = oriControlCenterBlockList.toMutableList()
        // STOCK
        mapOf(
//            "mobile" to IconTuner.MOBILE,
//            "demo_mobile" to IconTuner.MOBILE,
            "no_sim" to Preferences.SystemUI.StatusBar.IconTuner.NO_SIM,
            "airplane" to Preferences.SystemUI.StatusBar.IconTuner.AIRPLANE,
            "wifi" to Preferences.SystemUI.StatusBar.IconTuner.WIFI,
            "demo_wifi" to Preferences.SystemUI.StatusBar.IconTuner.WIFI,
            IconSlots.HOTSPOT to Preferences.SystemUI.StatusBar.IconTuner.HOTSPOT,
            "vpn" to Preferences.SystemUI.StatusBar.IconTuner.VPN,
            IconSlots.NETWORK_SPEED to Preferences.SystemUI.StatusBar.IconTuner.NET_SPEED,
            "bluetooth" to Preferences.SystemUI.StatusBar.IconTuner.BLUETOOTH,
            "bluetooth_handsfree_battery" to Preferences.SystemUI.StatusBar.IconTuner.BLUETOOTH_BATTERY,
            "handle_battery" to Preferences.SystemUI.StatusBar.IconTuner.HANDLE_BATTERY,
            "nfc" to Preferences.SystemUI.StatusBar.IconTuner.NFC,
            "gps" to Preferences.SystemUI.StatusBar.IconTuner.LOCATION,
            IconSlots.LOCATION to Preferences.SystemUI.StatusBar.IconTuner.LOCATION,
            "wireless_headset" to Preferences.SystemUI.StatusBar.IconTuner.WIRELESS_HEADSET,
            "phone" to Preferences.SystemUI.StatusBar.IconTuner.PHONE,
            "pad" to Preferences.SystemUI.StatusBar.IconTuner.PAD,
            "pc" to Preferences.SystemUI.StatusBar.IconTuner.PC,
            "sound_box_group" to Preferences.SystemUI.StatusBar.IconTuner.SOUND_BOX_GROUP,
            "stereo" to Preferences.SystemUI.StatusBar.IconTuner.STEREO,
            "sound_box_screen" to Preferences.SystemUI.StatusBar.IconTuner.SOUND_BOX_SCREEN,
            "sound_box" to Preferences.SystemUI.StatusBar.IconTuner.SOUND_BOX,
            "tv" to Preferences.SystemUI.StatusBar.IconTuner.TV,
            "glasses" to Preferences.SystemUI.StatusBar.IconTuner.GLASSES,
            "car" to Preferences.SystemUI.StatusBar.IconTuner.CAR,
            "camera" to Preferences.SystemUI.StatusBar.IconTuner.CAMERA,
            "dist_compute" to Preferences.SystemUI.StatusBar.IconTuner.DIST_COMPUTE,
            "headset" to Preferences.SystemUI.StatusBar.IconTuner.HEADSET,
            IconSlots.ALARM_CLOCK to Preferences.SystemUI.StatusBar.IconTuner.ALARM_CLOCK,
            IconSlots.ZEN to Preferences.SystemUI.StatusBar.IconTuner.ZEN,
            IconSlots.VOLUME to Preferences.SystemUI.StatusBar.IconTuner.VOLUME,
            "second_space" to Preferences.SystemUI.StatusBar.IconTuner.SECOND_SPACE,
        ).forEach { (slot, key) ->
            handleIcon(
                key,
                slot,
                statusBarBlockList,
                controlCenterBlockList
            )
        }
        // COMPOUND_ICON
        mapOf(
            IconSlots.COMPOUND_ICON_REAL_LOCATION to Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON,
            IconSlots.COMPOUND_ICON_REAL_ALARM_CLOCK to Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON,
            IconSlots.COMPOUND_ICON_REAL_ZEN to Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON,
            IconSlots.COMPOUND_ICON_REAL_VIBRATE to Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON,
            IconSlots.COMPOUND_ICON_REAL_MUTE to Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON,
        ).forEach { (slot, key) ->
            handleIcon(
                key,
                slot,
                statusBarBlockList,
                controlCenterBlockList
            )
        }
        // CUSTOM_MOBILE
        mapOf(
            IconSlots.STACKED_MOBILE_ICON to Preferences.SystemUI.StatusBar.StackedMobile.STACKED_MOBILE_ICON,
            IconSlots.STACKED_MOBILE_TYPE to Preferences.SystemUI.StatusBar.StackedMobile.STACKED_MOBILE_TYPE,
            IconSlots.SINGLE_MOBILE_SIM1 to Preferences.SystemUI.StatusBar.StackedMobile.SINGLE_MOBILE_SIM1,
            IconSlots.SINGLE_MOBILE_SIM2 to Preferences.SystemUI.StatusBar.StackedMobile.SINGLE_MOBILE_SIM2,
        ).forEach { (slot, key) ->
            handleIcon(
                key,
                slot,
                statusBarBlockList,
                controlCenterBlockList
            )
        }
        // CUSTOM_WIFI
        handleIcon(
            Preferences.SystemUI.StatusBar.CustomWifi.CUSTOM_WIFI_ICON,
            IconSlots.CUSTOM_WIFI_SIGNAL,
            statusBarBlockList,
            controlCenterBlockList
        )
        // LEFT_CONTAINER
        leftSlots.forEach {
            if (!statusBarBlockList.contains(it)) {
                statusBarBlockList.add(it)
            }
        }
        return Pair(statusBarBlockList, controlCenterBlockList)
    }

    private fun checkState() {
        val leftSlots =
            mutableListOf<String>().apply {
                if (leftContainerMode != 0) {
                    if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_COMPOUND_ICON.get()) addAll(COMPOUND_ICON_REAL_SLOTS)
                    if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_LOCATION.get()) add(IconSlots.LOCATION)
                    if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_ALARM_CLOCK.get()) add(IconSlots.ALARM_CLOCK)
                    if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_ZEN.get()) add(IconSlots.ZEN)
                    if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_VOLUME.get()) add(IconSlots.VOLUME)
                    if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_HOTSPOT.get()) add(IconSlots.HOTSPOT)
                    if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_NET_SPEED.get()) add(IconSlots.NETWORK_SPEED)
                }
            }
        val (statusBarBlockList, controlCenterBlockList) =
            updateBlockList(oriRightBlockList, oriControlCenterBlockList, leftSlots)
        val allSlots = when (Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION.get()) {
            1 -> Constants.STATUS_BAR_ICONS_SWAP
            2 -> {
                Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION_VAL.get().mapNotNull { str ->
                    str.split(":").takeIf { it.size == 2 }
                }.sortedBy {
                    it[0].toInt()
                }.map {
                    it[1]
                }.takeIf {
                    it.isNotEmpty()
                } ?: Constants.STATUS_BAR_ICONS_DEFAULT
            }
            else -> Constants.STATUS_BAR_ICONS_DEFAULT
        }.let { array ->
            val slotsList = array.toMutableList()
            if (!slotsList.contains(IconSlots.COMPOUND_ICON_STUB)) {
                slotsList.add(
                    slotsList.indexOf(IconSlots.ZEN),
                    IconSlots.COMPOUND_ICON_STUB
                )
            }
            if (!slotsList.contains(IconSlots.STACKED_MOBILE_ICON)) {
                slotsList.addAll(
                    slotsList.indexOf(IconSlots.MOBILE),
                    listOf(
                        IconSlots.STACKED_MOBILE_TYPE,
                        IconSlots.STACKED_MOBILE_ICON,
                        IconSlots.SINGLE_MOBILE_SIM1,
                        IconSlots.SINGLE_MOBILE_SIM2,
                    )
                )
            }
            if (!slotsList.contains(IconSlots.CUSTOM_WIFI_SIGNAL)) {
                val wifiIndex = slotsList.indexOf(IconSlots.WIFI)
                if (wifiIndex >= 0) {
                    slotsList.add(wifiIndex + 1, IconSlots.CUSTOM_WIFI_SIGNAL)
                }
            }
            if (leftContainerMode != 0) {
                slotsList.sortByDescending { it in leftSlots }
            }
            slotsList.addAll(
                slotsList.indexOf(IconSlots.COMPOUND_ICON_STUB),
                COMPOUND_ICON_REAL_SLOTS
            )
            slotsList.remove(IconSlots.COMPOUND_ICON_STUB)
            slotsList
        }
        statusBarBlockListFlow.setValue(statusBarBlockList)
        controlCenterBlockListFlow.setValue(controlCenterBlockList)
        allSlotsFlow.setValue(allSlots.toList())
    }

    private const val KEY_FLOW_MAP = "KEY_FLOW_MAP"
    private const val KEY_ORI_BAR_LIST = "KEY_ORI_BAR_LIST"
    private const val KEY_ORI_CC_LIST = "KEY_ORI_CC_LIST"
    private const val KEY_STATUS_BAR_BLOCK_LIST_FLOW = "KEY_STATUS_BAR_BLOCK_LIST_FLOW"
    private const val KEY_STATUS_ICON_CONTAINER = "KEY_STATUS_ICON_CONTAINER"
    private const val KEY_IS_STATUS_BAR = "KEY_IS_STATUS_BAR"
    private const val KEY_ICON_MANAGER = "KEY_ICON_MANAGER"
}
