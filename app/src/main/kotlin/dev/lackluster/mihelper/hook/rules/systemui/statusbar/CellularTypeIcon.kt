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

import android.graphics.Paint
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.TextView
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.extension.classOf
import com.highcapable.kavaref.extension.isStatic
import dev.lackluster.mihelper.data.model.FontSizeConfig
import dev.lackluster.mihelper.data.model.FontWeightConfig
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.mobile_signal_container
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.mobile_type_single
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getTypeface
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.clzUnsafe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.hook.utils.unsafe
import java.util.WeakHashMap

object CellularTypeIcon : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private data class CellularTypeStyleConfig(
        val typeSingle: FontWeightConfig,
        val typeSmall: FontWeightConfig,
        val typeSingleSize: FontSizeConfig,
    ) {
        companion object {
            fun getCurrentConfig(): CellularTypeStyleConfig {
                return CellularTypeStyleConfig(
                    typeSingle = FontWeightConfig(
                        enabled = Preferences.SystemUI.StatusBar.Font.CUSTOM_CELLULAR_TYPE_SINGLE.get(),
                        value = Preferences.SystemUI.StatusBar.Font.CELLULAR_TYPE_SINGLE_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.CELLULAR_TYPE_SINGLE_WEIGHT.default
                    ),
                    typeSmall = FontWeightConfig(
                        enabled = Preferences.SystemUI.StatusBar.Font.CUSTOM_CELLULAR_TYPE.get(),
                        value = Preferences.SystemUI.StatusBar.Font.CELLULAR_TYPE_WEIGHT.get(),
                        default = Preferences.SystemUI.StatusBar.Font.CELLULAR_TYPE_WEIGHT.default
                    ),
                    typeSingleSize = FontSizeConfig(
                        enabled = Preferences.SystemUI.StatusBar.IconDetail.CUSTOM_CELLULAR_TYPE_SINGLE_SIZE.get(),
                        value = Preferences.SystemUI.StatusBar.IconDetail.CELLULAR_TYPE_SINGLE_SIZE_VAL.get(),
                        default = Preferences.SystemUI.StatusBar.IconDetail.CELLULAR_TYPE_SINGLE_SIZE_VAL.default
                    )
                )
            }
        }
    }

    private data class MiuiOpConfigFlowsSnapshot(
        val coroutineScope: Any?,
        val originalFlow: Any?,
        val proxyFlow: MutableStateFlowCompat<Any?>,
        val flowJobs: MutableList<Any?>,
    )

    private val flowMap: WeakHashMap<Any, MiuiOpConfigFlowsSnapshot> = WeakHashMap()

    private val typeSingle by lazy { MutableStateFlowCompat(false) }

    private val typeCustomMap by lazy { MutableStateFlowCompat(emptyList<String>()) }

    @Volatile
    private var swapTypeIcon = Preferences.SystemUI.StatusBar.IconDetail.CELLULAR_TYPE_SINGLE_SWAP_INDEX.default
    @Volatile
    private var typeCustom = Preferences.SystemUI.StatusBar.IconDetail.CUSTOM_CELLULAR_TYPE_LIST.default
    @Volatile
    private var typeCustomVal = Preferences.SystemUI.StatusBar.IconDetail.CELLULAR_TYPE_LIST_VAL.default

    @Volatile
    private var cellularTypeStyleConfig: CellularTypeStyleConfig? = null


    private val clzMiuiMobileIconBinder by "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MiuiMobileIconBinder".lazyClassOrNull()

    private val clzOperatorConfig by $$"com.miui.interfaces.IOperatorCustomizedPolicy$OperatorConfig".lazyClassOrNull()
    private val clzMiuiMobileIconInteractorImpl by "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MiuiMobileIconInteractorImpl".lazyClassOrNull()
    private val showMobileDataTypeSingle by lazy {
        clzOperatorConfig?.resolve()?.firstFieldOrNull {
            name = "showMobileDataTypeSingle"
        }?.toTyped<Boolean>()
    }
    private val mobileTypeName by lazy {
        clzOperatorConfig?.resolve()?.firstFieldOrNull {
            name = "mobileTypeName"
        }?.toTyped<List<*>>()
    }

    private val allocateInstanceMethod by lazy {
        clzUnsafe.getMethod("allocateInstance", classOf<Class<*>>())
    }

    internal fun allocateWithoutConstructor(type: Class<*>): Any {
        return requireNotNull(
            allocateInstanceMethod.invoke(requireNotNull(unsafe), type)
        )
    }

    override fun onInit() {
        listOf(
            Preferences.SystemUI.StatusBar.Font.CUSTOM_CELLULAR_TYPE_SINGLE,
            Preferences.SystemUI.StatusBar.Font.CELLULAR_TYPE_SINGLE_WEIGHT,
            Preferences.SystemUI.StatusBar.Font.CUSTOM_CELLULAR_TYPE,
            Preferences.SystemUI.StatusBar.Font.CELLULAR_TYPE_WEIGHT,
            Preferences.SystemUI.StatusBar.IconDetail.CUSTOM_CELLULAR_TYPE_SINGLE_SIZE,
            Preferences.SystemUI.StatusBar.IconDetail.CELLULAR_TYPE_SINGLE_SIZE_VAL,
        ).forEach {
            registerDisposeCleanup(
                it.observe(false) {
                    checkState()
                }
            )
        }
        checkState()
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.USE_CELLULAR_TYPE_SINGLE.observe { typeSingle.setValue(it) }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.CELLULAR_TYPE_SINGLE_SWAP_INDEX.observe {
                swapTypeIcon = it
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.CUSTOM_CELLULAR_TYPE_LIST.observe {
                typeCustom = it
                if (typeCustom && typeCustomVal.isNotBlank()) {
                    val typeList = typeCustomVal.split(',', ' ', '，')
                    if (typeList.size == 1 && typeList[0].isNotBlank()) {
                        typeCustomMap.setValue(List(15) { typeList[0] })
                    } else if (typeList.size == 15) {
                        typeCustomMap.setValue(typeList)
                    }
                } else {
                    typeCustomMap.setValue(emptyList())
                }
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconDetail.CELLULAR_TYPE_LIST_VAL.observe {
                typeCustomVal = it
                if (typeCustom && typeCustomVal.isNotBlank()) {
                    val typeList = typeCustomVal.split(',', ' ', '，')
                    if (typeList.size == 1 && typeList[0].isNotBlank()) {
                        typeCustomMap.setValue(List(15) { typeList[0] })
                    } else if (typeList.size == 15) {
                        typeCustomMap.setValue(typeList)
                    }
                } else {
                    typeCustomMap.setValue(emptyList())
                }
            }
        )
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

        "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MiuiMobileIconsInteractorImpl".toClassOrNull()?.apply {
            val fldScope = resolve().firstFieldOrNull {
                name = "scope"
            }?.toTyped<Any>()
            val fldMiuiOpConfig = clzMiuiMobileIconInteractorImpl?.resolve()?.firstFieldOrNull {
                name = "miuiOpConfig"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "getMiuiMobileConnectionInterForSubId"
            }?.hook {
                val ori = proceed()
                val scope = fldScope?.get(thisObject)
                val miuiOpConfig = fldMiuiOpConfig?.get(ori)
                if (scope != null && miuiOpConfig != null) {
                    synchronized(this@CellularTypeIcon) {
                        if (!isCurrentActivation(token)) return@hook result(ori)

                        if (flowMap.containsKey(ori)) return@hook result(ori)

                        val proxy = MutableStateFlowCompat<Any?>(
                            ReadonlyStateFlowCompat<Any?>().of(miuiOpConfig).getInternalMutableStateFlowCompat().getValue()
                        )
                        fldMiuiOpConfig.set(ori, proxy.toReadonlyStateFlow())
                        val snapshot = MiuiOpConfigFlowsSnapshot(
                            coroutineScope = scope,
                            originalFlow = miuiOpConfig,
                            proxyFlow = proxy,
                            flowJobs = mutableListOf()
                        )
                        initFlows(scope, snapshot)
                        flowMap[ori] = snapshot
                    }
                }
                result(ori)
            }
        }
        "com.android.systemui.MiuiOperatorCustomizedPolicy".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "getMiuiOperatorConfig"
            }?.hook {
                val ori = proceed()
                showMobileDataTypeSingle?.set(ori, typeSingle.getValue())
                if (typeCustom && typeCustomVal.isNotBlank()) {
                    val typeList = typeCustomVal.split(',', ' ', '，')
                    if (typeList.size == 1 && typeList[0].isNotBlank()) {
                        mobileTypeName?.set(
                            ori,
                            List(15) { typeList[0] }
                        )
                    } else if (typeList.size == 15) {
                        mobileTypeName?.set(
                            ori,
                            typeList
                        )
                    }
                }
                result(ori)
            }
        }
        "com.miui.systemui.statusbar.views.MobileTypeDrawable".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "setMiuiStatusBarTypeface"
            }?.hook {
                val config = cellularTypeStyleConfig
                if (config == null || !config.typeSmall.enabled) return@hook result(proceed())
                val paint = getArg(0) as? Array<*>
                val typeface = getTypeface(config.typeSmall.effectiveValue)
                paint?.forEach {
                    if (it is Paint) {
                        it.typeface = typeface
                    }
                }
                result(null)
            }
        }
        clzMiuiMobileIconBinder?.apply {
            resolve().firstMethodOrNull {
                name = "bind"
            }?.hook {
                val config = cellularTypeStyleConfig
                if (config != null && (swapTypeIcon || config.typeSingleSize.enabled || config.typeSingle.enabled)) {
                    val viewGroup = getArg(0) as? ViewGroup
                    val mobileTypeSingle = viewGroup?.findViewById<TextView>(mobile_type_single)
                    val mobileSignalContainer = viewGroup?.findViewById<ViewGroup>(mobile_signal_container)
                    val parent = mobileTypeSingle?.parent
                    if (
                        swapTypeIcon && parent is ViewGroup &&
                        mobileTypeSingle.parent == mobileSignalContainer?.parent
                    ) {
                        val singleTypeIndex = parent.indexOfChild(mobileTypeSingle)
                        val containerIndex = parent.indexOfChild(mobileSignalContainer)
                        parent.removeView(mobileTypeSingle)
                        parent.removeView(mobileSignalContainer)
                        parent.addView(mobileSignalContainer, singleTypeIndex)
                        parent.addView(mobileTypeSingle, containerIndex)
                    }
                    if (config.typeSingleSize.enabled) {
                        mobileTypeSingle?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, config.typeSingleSize.effectiveValue)
                    }
                    if (config.typeSingle.enabled) {
                        mobileTypeSingle?.typeface = getTypeface(config.typeSingle.effectiveValue)
                    }
                }
                result(proceed())
            }
            resolve().firstMethodOrNull {
                name {
                    it.contains("updateMobileLayoutParams")
                }
            }?.hook {
                val ori = proceed()
                val config = cellularTypeStyleConfig
                if (config != null && (config.typeSingleSize.enabled || config.typeSingle.enabled)) {
                    val mobileTypeSingle = getArg(0) as? TextView
                    if (config.typeSingleSize.enabled) {
                        mobileTypeSingle?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, config.typeSingleSize.effectiveValue)
                    }
                    if (config.typeSingle.enabled) {
                        mobileTypeSingle?.typeface = getTypeface(config.typeSingle.effectiveValue)
                    }
                }
                result(ori)
            } ?: e { "updateMobileLayoutParams method not found!" }
        }
    }

    private fun initFlows(scope: Any?, snapshot: MiuiOpConfigFlowsSnapshot) {
        val miuiOpConfig = snapshot.originalFlow.let { ReadonlyStateFlowCompat<Any?>().of(it) }
        FlowCompat.combineFlows(
            scope,
            miuiOpConfig, null,
            typeSingle, null,
            typeCustomMap, null,
            snapshot.proxyFlow
        ) { original, useSingle, typeMap ->
            if (original == null) return@combineFlows null

            val copy = runCatching {
                val type = requireNotNull(clzOperatorConfig)
                require(original.javaClass == type)

                allocateWithoutConstructor(type).also { target ->
                    type.declaredFields
                        .filterNot { it.isStatic }
                        .forEach { field -> field.set(target, field.get(original)) }
                }
            }.getOrElse { return@combineFlows original }

            showMobileDataTypeSingle?.set(copy, useSingle)
            if (typeMap.isNotEmpty()) {
                mobileTypeName?.set(copy, ArrayList(typeMap))
            }
            copy
        }.let { snapshot.flowJobs.addAll(it) }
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
                    put(KEY_COROUTINE_SCOPE, it.value.coroutineScope)
                    put(KEY_ORIGINAL_FLOW, it.value.originalFlow)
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
            val scope = it[KEY_COROUTINE_SCOPE]
            val originalFlow = it[KEY_ORIGINAL_FLOW]
            val proxyFlow = it[KEY_PROXY_FLOW]
            if (
                vm != null && clzMiuiMobileIconInteractorImpl?.isInstance(vm) == true &&
                originalFlow != null && proxyFlow != null
            ) {
                val snapshot = MiuiOpConfigFlowsSnapshot(
                    coroutineScope = scope,
                    originalFlow = originalFlow,
                    proxyFlow = MutableStateFlowCompat<Any?>().of(proxyFlow),
                    flowJobs = mutableListOf()
                )
                synchronized(this) {
                    flowMap[vm] = snapshot
                }
            }
        }
        list?.clear()
    }

    private fun checkState() {
        val newConfig = CellularTypeStyleConfig.getCurrentConfig()
        cellularTypeStyleConfig = newConfig
    }

    private const val KEY_VM = "KEY_VM"
    private const val KEY_COROUTINE_SCOPE = "KEY_COROUTINE_SCOPE"
    private const val KEY_ORIGINAL_FLOW = "KEY_ORIGINAL_FLOW"
    private const val KEY_PROXY_FLOW = "KEY_PROXY_FLOW"
}