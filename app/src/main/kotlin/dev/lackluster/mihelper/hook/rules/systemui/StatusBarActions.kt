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
import android.os.Handler
import android.os.Looper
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
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped

object StatusBarActions : ContextAwareHooker() {
    override val targetPackage: String = Scope.SYSTEM_UI

    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private var applicationContext: Context? = null
    @Volatile
    private var quickLeft = 0
    @Volatile
    private var quickRight = 0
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

    private fun dispatch(context: Context, action: String) {
        when (action) {
            ACTION_FLOATING_WINDOW -> {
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
            else -> forwardAction(context, action)
        }
    }

    private fun forwardAction(context: Context, action: String) {
        val intent = when (action) {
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
        context.sendBroadcast(intent)
    }

    private fun checkSelfState() {
        quickLeft = Preferences.MiuiHome.QUICK_SWITCH_LEFT.get()
        quickRight = Preferences.MiuiHome.QUICK_SWITCH_RIGHT.get()
        homeDoubleTap = Preferences.MiuiHome.LINE_GESTURE_DOUBLE_TAP.get()
        homeSingleTap = Preferences.MiuiHome.LINE_GESTURE_SINGLE_TAP.get()
        homeLongPress = Preferences.MiuiHome.LINE_GESTURE_LONG_PRESS.get()
        statusBarDoubleTap = Preferences.SystemUI.StatusBar.DOUBLE_TAP_GESTURE.get()
        statusBarSingleTap = Preferences.SystemUI.StatusBar.SINGLE_TAP_GESTURE.get()
        updateSelfState(
            quickLeft != 0 || quickRight != 0 ||
                    homeDoubleTap != 0 || homeSingleTap != 0 || homeLongPress != 0 ||
                    statusBarDoubleTap != 0 || statusBarSingleTap != 0
        )
    }

    private fun registerActions(app: Context) {
        val token = captureActivation()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!isCurrentActivation(token)) return
                dispatch(app, intent.action ?: return)
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_NOTIFICATIONS)
            addAction(ACTION_QUICK_SETTINGS)
            addAction(ACTION_HOME)
            addAction(ACTION_RECENTS)
            addAction(ACTION_BACK)
            addAction(ACTION_FLOATING_WINDOW)
            addAction(ACTION_SCROLL_TO_TOP)
        }
        app.registerReceiver(receiver, filter, PER_MIUI_INTERNAL_API, null, Context.RECEIVER_EXPORTED)
        registerStopCleanup {
            try {
                app.unregisterReceiver(receiver)
                d { "Unregistered $receiver (activation=$token)" }
            } catch (failure: RuntimeException) {
                e(failure) { "Failed to unregister $receiver (activation=$token)" }
                throw failure
            }
        }
        d { "Registered $receiver (activation=$token)" }
    }

    override fun ContextScope.onReady() {
        listOf(
            Preferences.MiuiHome.QUICK_SWITCH_LEFT,
            Preferences.MiuiHome.QUICK_SWITCH_RIGHT,
            Preferences.MiuiHome.LINE_GESTURE_DOUBLE_TAP,
            Preferences.MiuiHome.LINE_GESTURE_SINGLE_TAP,
            Preferences.MiuiHome.LINE_GESTURE_LONG_PRESS,
            Preferences.SystemUI.StatusBar.DOUBLE_TAP_GESTURE,
            Preferences.SystemUI.StatusBar.SINGLE_TAP_GESTURE,
        ).forEach {
            registerDisposeCleanup(
                it.observe(false) { checkSelfState() }
            )
        }
        checkSelfState()

        // attachBaseContext 返回后 LoadedApk 才会把接收器的索引键从 ContextImpl 换成 Application。
        // 等主线程完成启动，确保注册和注销始终使用同一个 Application。
        val handler = Handler(Looper.getMainLooper())
        val ready = Runnable {
            synchronized(session.lock) {
                if (!isActive) return@synchronized
                val app = context.applicationContext
                if (app == null) {
                    e { "SystemUI Application unavailable after attach" }
                    return@synchronized
                }
                applicationContext = app
                if (isRunning) {
                    try {
                        registerActions(app)
                    } catch (failure: RuntimeException) {
                        e(failure) { "Failed to register SystemUI actions" }
                    }
                }
            }
        }
        handler.post(ready)
        registerDisposeCleanup {
            handler.removeCallbacks(ready)
            applicationContext = null
        }
    }

    override fun onStart() {
        metStartSmallFreeformForControlCenter
        metScrollToTop
        applicationContext?.let(::registerActions)
    }
}
