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
import android.util.Pair
import androidx.core.os.postDelayed
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped


object NotificationMaxNumber : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private val internalMaxIconFlow by lazy { MutableStateFlowCompat(3) }
    private val oriRegionFlow by lazy { MutableStateFlowCompat("") }
    @Volatile
    private var region = ""

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private const val TASK_TAG = "NotificationMaxNumber"

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.ENABLE_NOTIF_MAX_COUNT.observe {
                updateSelfState(it)
            }
        )
        "com.android.systemui.statusbar.policy.NotificationIconObserver".toClassOrNull()?.apply {
            val fldRegionFlow = resolve().firstFieldOrNull {
                name = "regionFlow"
            }?.toTyped<Any>()
            resolve().firstConstructorOrNull()?.hook {
                val ori = proceed()
                fldRegionFlow?.get(thisObject)?.let {
                    oriRegionFlow.of(it)
                    region = oriRegionFlow.getValue() ?: ""
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onRegionChanged"
            }?.hook {
                (getArg(0) as? String)?.let {
                    region = it
                }
                result(proceed())
            }
        }
    }

    override fun onStart() {
        val token = captureActivation()

        registerStopCleanup(
            Preferences.SystemUI.StatusBar.NOTIF_MAX_COUNT.observe {
                synchronized(session.lock) {
                    if (isCurrentActivation(token)) {
                        internalMaxIconFlow.setValue(it)
                        heartbeat()
                    }
                }
            }
        )
        $$"com.android.systemui.statusbar.policy.NotificationIconObserver$maxIconFlow$1".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "invoke"
            }?.hook {
                val newArgs = args.toTypedArray()
                internalMaxIconFlow.getValue()?.let {
                    newArgs[0] = Integer.valueOf(it)
                }
                result(proceed(newArgs))
            }
        }
    }

    private fun heartbeat() {
        mainHandler.removeCallbacksAndMessages(TASK_TAG)
        mainHandler.post { oriRegionFlow.setValue("invalid") }
        mainHandler.postDelayed(500L, TASK_TAG) { oriRegionFlow.setValue(region) }
    }

    override fun onStop() {
        heartbeat()
    }

    override fun onDispose() {
        mainHandler.removeCallbacksAndMessages(null)
    }

    override fun onSaveReloadState(): Any {
        return Pair(oriRegionFlow.real, region)
    }

    override fun onRestoreReloadState(state: Any?) {
        if (state != null && state is Pair<*, *>) {
            val oriFlow = state.first
            val oriRegion = state.second as? String
            if (oriFlow != null && oriRegion != null) {
                oriRegionFlow.of(oriFlow)
                region = oriRegion
            }
        }
    }

    override fun onReloadReady() {
        heartbeat()
    }
}