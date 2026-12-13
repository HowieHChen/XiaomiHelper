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

package dev.lackluster.mihelper.hook.rules.systemui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.widget.Toast
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.mihelper.data.Constants.ACTION_BACK
import dev.lackluster.mihelper.data.Constants.ACTION_FLOATING_WINDOW
import dev.lackluster.mihelper.data.Constants.ACTION_HOME
import dev.lackluster.mihelper.data.Constants.ACTION_NOTIFICATIONS
import dev.lackluster.mihelper.data.Constants.ACTION_QUICK_SETTINGS
import dev.lackluster.mihelper.data.Constants.ACTION_RECENTS
import dev.lackluster.mihelper.data.Constants.ACTION_SCROLL_TO_TOP
import dev.lackluster.mihelper.data.Constants.PER_MIUI_INTERNAL_API
import dev.lackluster.mihelper.data.Scope
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.ContextAwareHooker
import dev.lackluster.mihelper.hook.base.ContextScope
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.toTyped
import java.lang.ref.WeakReference

object StatusBarActions : ContextAwareHooker() {
    override val targetPackage: String = Scope.SYSTEM_UI

    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private var capturedContext: WeakReference<Context>? = null
    @Volatile
    private var homeLongPress = 0
    @Volatile
    private var homeDoubleTap = 0
    @Volatile
    private var homeSingleTap = 0
    @Volatile
    private var statusBarDoubleTap = 0
    @Volatile
    private var statusBarSingleTap = 0
    @Volatile
    private var registered = false
    private val metStartSmallFreeformForControlCenter by lazy {
        "android.util.MiuiMultiWindowUtils".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "startSmallFreeformForControlCenter"
            modifiers(Modifiers.STATIC)
            parameters(Context::class)
        }?.toTyped<String>()
    }
    private val clzMiuiInputManager by "miui.hardware.input.MiuiInputManager".lazyClassOrNull()
    private val miuiInputManagerInstance by lazy {
        clzMiuiInputManager?.resolve()?.firstMethodOrNull {
            name = "getInstance"
            modifiers(Modifiers.STATIC)
            parameterCount = 0
        }?.invoke()
    }
    private val metScrollToTop by lazy {
        clzMiuiInputManager?.resolve()?.optional(true)?.firstMethodOrNull {
            name = "scrollToTop"
            parameterCount = 0
        }?.toTyped<Unit>()
    }

    private val actionReceiver by lazy {
        object : BroadcastReceiver() {
            override fun onReceive(p0: Context?, p1: Intent?) {
                if (p0 == null || p1?.action == null) return
                val intent = when(p1.action) {
                    ACTION_NOTIFICATIONS -> Intent("action_panels_operation").putExtra("operation", "reverse_notifications_panel")
                    ACTION_QUICK_SETTINGS -> Intent("action_panels_operation").putExtra("operation", "reverse_quick_settings_panel")
                    ACTION_HOME -> Intent("SYSTEM_ACTION_HOME")
                    ACTION_RECENTS -> Intent("SYSTEM_ACTION_RECENTS")
                    ACTION_BACK -> Intent("SYSTEM_ACTION_BACK")
                    else -> return
                }.apply {
                    setPackage(Scope.SYSTEM_UI)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                p0.sendBroadcast(intent)
            }
        }
    }
    private val threadReceiver by lazy {
        object : BroadcastReceiver() {
            override fun onReceive(p0: Context?, p1: Intent?) {
                if (p0 == null || p1?.action == null) return
                when (p1.action) {
                    ACTION_FLOATING_WINDOW -> {
                        val context = p0.applicationContext
                        HostExecutor.execute(
                            tag = "ACTION_FLOATING_WINDOW",
                            backgroundTask = {
                                metStartSmallFreeformForControlCenter?.invoke(null, context)
                            },
                            runOnMain = true,
                            onResult = { resultString ->
                                if (resultString.isNotBlank()) {
                                    Toast.makeText(context, resultString, Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                    ACTION_SCROLL_TO_TOP -> {
                        HostExecutor.execute(
                            tag = "ACTION_SCROLL_TO_TOP",
                            backgroundTask = {
                                miuiInputManagerInstance?.let {
                                    metScrollToTop?.invoke(it)
                                }
                                d { "ACTION_SCROLL_TO_TOP miuiInputManagerInstance? ${miuiInputManagerInstance != null} metScrollToTop? ${metScrollToTop != null}" }
                                null
                            }
                        )
                    }
                }
            }
        }
    }

    private fun checkSelfState() {
        updateSelfState(homeDoubleTap != 0 || homeSingleTap != 0 || homeLongPress != 0 || statusBarDoubleTap != 0 || statusBarSingleTap != 0)
    }

    private fun tryRegisterReceiver() {
        val context = capturedContext?.get() ?: return
        if (!isActive || !isRunning || registered) return
        val intentFilter = IntentFilter()
        intentFilter.addAction(ACTION_NOTIFICATIONS)
        intentFilter.addAction(ACTION_QUICK_SETTINGS)
        intentFilter.addAction(ACTION_HOME)
        intentFilter.addAction(ACTION_RECENTS)
        intentFilter.addAction(ACTION_BACK)
        context.registerReceiver(
            actionReceiver,
            intentFilter,
            PER_MIUI_INTERNAL_API,
            null,
            Context.RECEIVER_EXPORTED
        )
        registerStopCleanup {
            runCatching { context.unregisterReceiver(actionReceiver) }
        }
        val threadIntentFilter = IntentFilter()
        threadIntentFilter.addAction(ACTION_FLOATING_WINDOW)
        threadIntentFilter.addAction(ACTION_SCROLL_TO_TOP)
        context.registerReceiver(
            threadReceiver,
            threadIntentFilter,
            PER_MIUI_INTERNAL_API,
            null,
            Context.RECEIVER_EXPORTED
        )
        registerStopCleanup {
            runCatching { context.unregisterReceiver(threadReceiver) }
        }
        registered = true
    }

    override fun ContextScope.onReady() {
        registerDisposeCleanup(
            Preferences.MiuiHome.LINE_GESTURE_DOUBLE_TAP.observe {
                homeDoubleTap = it
                checkSelfState()
            }
        )
        registerDisposeCleanup(
            Preferences.MiuiHome.LINE_GESTURE_SINGLE_TAP.observe {
                homeSingleTap = it
                checkSelfState()
            }
        )
        registerDisposeCleanup(
            Preferences.MiuiHome.LINE_GESTURE_LONG_PRESS.observe {
                homeLongPress = it
                checkSelfState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.DOUBLE_TAP_GESTURE.observe {
                statusBarDoubleTap = it
                checkSelfState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.SINGLE_TAP_GESTURE.observe {
                statusBarSingleTap = it
                checkSelfState()
            }
        )
        capturedContext = WeakReference(context)
        tryRegisterReceiver()
    }

    override fun onStart() {
        metStartSmallFreeformForControlCenter
        metScrollToTop
        tryRegisterReceiver()
    }

    override fun onStop() {
        registered = false
        capturedContext?.clear()
    }
}