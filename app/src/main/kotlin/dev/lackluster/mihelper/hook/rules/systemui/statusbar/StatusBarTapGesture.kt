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

import android.content.Context
import android.os.SystemClock
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.PairCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.ReadonlyStateFlowCompat
import dev.lackluster.mihelper.hook.utils.CommonGesture
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.extraOf
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.hook.utils.v
import java.util.WeakHashMap

object StatusBarTapGesture : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private var Any.disableStateFlow by extraOf<MutableStateFlowCompat<Any>>("DISABLE_STATE_FLOW")
    private var Any.lastClickTime by extraOf<Long>("LAST_CLICK_TIME")

    @Volatile
    private var doubleTapGesture = Preferences.SystemUI.StatusBar.DOUBLE_TAP_GESTURE.default
    @Volatile
    private var singleTapGesture = Preferences.SystemUI.StatusBar.SINGLE_TAP_GESTURE.default

    private val flowMap: WeakHashMap<Any, MutableStateFlowCompat<Any>> = WeakHashMap()

    private val clzStatusBarClickTool by "com.miui.systemui.statusbar.StatusBarClickTool".lazyClassOrNull()
    private val metCurrentApplication by lazy {
        "android.app.ActivityThread".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "currentApplication"
            modifiers(Modifiers.STATIC)
        }?.toTyped<Context>()
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.DOUBLE_TAP_GESTURE.observe {
                doubleTapGesture = it
                updateSelfState(doubleTapGesture != 0 || singleTapGesture != 0)
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.SINGLE_TAP_GESTURE.observe {
                singleTapGesture = it
                updateSelfState(doubleTapGesture != 0 || singleTapGesture != 0)
            }
        )
        clzStatusBarClickTool?.apply {
            val fldCommandQueue = resolve().firstFieldOrNull {
                name = "commandQueue"
            }?.toTyped<Any>()
            val fldDisableState =
                "com.android.systemui.statusbar.notification.data.repository.DynamicIslandCommandQueueRepository".toClassOrNull()
                    ?.resolve()?.firstFieldOrNull {
                        name = "disableState"
                    }?.toTyped<Any>()
            resolve().firstConstructorOrNull {
                parameterCount = 3
            }?.hook {
                val ori = proceed()
                synchronized(this@StatusBarTapGesture) {
                    thisObject.disableStateFlow = flowMap.getOrPut(thisObject) {
                        fldCommandQueue?.get(thisObject)?.let { queue ->
                            fldDisableState?.get(queue)?.let {
                                ReadonlyStateFlowCompat<Any>().of(it).getInternalMutableStateFlowCompat()
                            }
                        }
                    }
                }
                result(ori)
            }
        }
    }

    override fun onStart() {
        clzStatusBarClickTool?.apply {
            resolve().firstMethodOrNull {
                name = "invokeInputManager"
            }?.hook {
                val isDoubleTap = getArg(0) as? Boolean ?: false
                val action = if (isDoubleTap) doubleTapGesture else singleTapGesture
                val disableFlow = thisObject.disableStateFlow
                val lastClickTime = thisObject.lastClickTime ?: 0
                if (action != 0 && disableFlow != null) {
                    val disableState = disableFlow.getValue()?.let { PairCompat.getFirst(it) as? Int }
                    if (
                        disableState != null &&
                        disableState and 0x800000 != 0 && disableState and 0x100000 != 0 && disableState and 0x20000 != 0
                    ) {
                        v { "disable all, ignore click" }
                        return@hook result(null)
                    }
                    val currentTime = SystemClock.elapsedRealtime()
                    if (currentTime - lastClickTime < 600L) {
                        v { "clicked too fast, ignore" }
                        return@hook result(null)
                    }
                    thisObject.lastClickTime = currentTime

                    val context = metCurrentApplication?.invoke(null)
                    if (context != null) {
                        CommonGesture.doAction(context, action)
                    }
                    result(null)
                } else {
                    result(proceed())
                }
            }
        }
    }

    override fun onDispose() {
        synchronized(this) {
            flowMap.forEach { (tool, _) ->
                tool.disableStateFlow = null
            }
            flowMap.clear()
        }
    }

    override fun onSaveReloadState(): Any {
        return synchronized(this) {
            flowMap.map {
                HashMap<String, Any?>().apply {
                    put(KEY_TOOL, it.key)
                    put(KEY_FLOW, it.value.real)
                }
            }.toMutableList()
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        val list = (state as? MutableList<*>)
        val flowList = list?.filterIsInstance<HashMap<*, *>>()
        flowList?.forEach {
            val tool = it[KEY_TOOL]
            val flow = it[KEY_FLOW]
            if (tool != null && flow != null) {
                synchronized(this) {
                    tool.disableStateFlow = flowMap.getOrPut(tool) {
                        MutableStateFlowCompat<Any>().of(flow)
                    }
                }
            }
        }
        list?.clear()
    }

    private const val KEY_TOOL = "KEY_TOOL"
    private const val KEY_FLOW = "KEY_FLOW"
}