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
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped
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
    ) {
        companion object {
            fun getCurrentConfig(): Config {
                return Config(
                    ignoreSystem = Preferences.SystemUI.StatusBar.IconTuner.IGNORE_SYS_SETTINGS.get(),
                    privacy = Preferences.SystemUI.StatusBar.IconTuner.PRIVACY.get(),
                )
            }
        }
    }

    private val flowMap: WeakHashMap<Any, IconObserverSnapshot> = WeakHashMap()
    private val config by lazy { MutableStateFlowCompat<Config>(null) }

    override fun onInit() {
        listOf(
            Preferences.SystemUI.StatusBar.IconTuner.IGNORE_SYS_SETTINGS,
            Preferences.SystemUI.StatusBar.IconTuner.PRIVACY,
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
                    put(KEY_OBSERVER, it.key)
                    put(KEY_COROUTINE_SCOPE, it.value.coroutineScope)
                    put(KEY_ORI_FLOW, it.value.oriStatusBarIconShow.real)
                    put(KEY_PROXY_FLOW, it.value.proxyStatusBarIconShowFlow.real)
                }
            }.toMutableList()
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        val list = state as? MutableList<*>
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

    private fun checkState() {
        val newConfig = Config.getCurrentConfig()
        config.setValue(newConfig)
    }

    private fun initFlows(scope: Any?, snapshot: IconObserverSnapshot) {
        FlowCompat.combineFlows(
            scope,
            snapshot.oriStatusBarIconShow, null,
            config, null,
            snapshot.proxyStatusBarIconShowFlow
        ) { ori, config ->
            if (config.ignoreSystem) {
                if (config.privacy != 0) "privacy"
                else ""
            } else {
                ori.split(',').toMutableSet().apply {
                    if (config.privacy != 0) add("privacy")
                }.joinToString(",")
            }
        }.let {
            snapshot.flowJobs.addAll(it)
        }
    }

    private const val KEY_OBSERVER = "KEY_OBSERVER"
    private const val KEY_COROUTINE_SCOPE = "KEY_COROUTINE_SCOPE"
    private const val KEY_ORI_FLOW = "KEY_ORI_FLOW"
    private const val KEY_PROXY_FLOW = "KEY_PROXY_FLOW"
}