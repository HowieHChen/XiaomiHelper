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
import android.os.Handler
import android.widget.TextView
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.base.HookResult
import dev.lackluster.mihelper.hook.base.HookScope
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.big_time
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.clock
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.date_time
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.horizontal_time
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.keyguard_clock
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.normal_control_center_date_view
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.pad_clock
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiClock
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped
import kotlinx.coroutines.Runnable
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

object MiuiClock : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    @Volatile
    private var geekMode = Preferences.SystemUI.StatusBar.Clock.ENABLE_GEEK_MODE.default
    @Volatile
    private var showAMPM = Preferences.SystemUI.StatusBar.Clock.EASY_SHOW_AMPM.default
    @Volatile
    private var showLeadingZero = Preferences.SystemUI.StatusBar.Clock.EASY_SHOW_LEADING_ZERO.default
    @Volatile
    private var showSecond = Preferences.SystemUI.StatusBar.Clock.EASY_SHOW_SECONDS.default
    @Volatile
    private var geekPatternClock = Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_CLOCK.default
    @Volatile
    private var geekPatternPadClock = Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_PAD_CLOCK.default
    @Volatile
    private var geekPatternBigTime = Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_BIG_TIME.default
    @Volatile
    private var geekPatternDateTime = Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_DATE_TIME.default
    @Volatile
    private var geekPatternCCDateView = Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_CC_DATE.default
    @Volatile
    private var geekPatternHorizonTime = Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_HORIZON_TIME.default
    @Volatile
    private var fixedWidth = Preferences.SystemUI.StatusBar.Clock.FIXED_WIDTH.default

    private var capturedHandler: WeakReference<Handler>? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!isActive || !isRunning || !needRefreshEverySecond) return

            val handler = capturedHandler?.get() ?: return
            handler.sendEmptyMessage(301)
            handler.postDelayed(this, millisUntilNextSecond())
        }

    }
    @Volatile
    private var needRefreshEverySecond = false
    private val fmtStringCache by lazy {
        ConcurrentHashMap<String, String>()
    }
    private val clzMiuiStatusBarClockController by "com.android.systemui.statusbar.policy.MiuiStatusBarClockController".lazyClass()
    private val clzCalendar by "miuix.pickerwidget.date.Calendar".lazyClass()
    private val fldMiuiStatusBarClockController by lazy {
        clzMiuiClock?.resolve()?.firstFieldOrNull {
            name = "mMiuiStatusBarClockController"
        }?.toTyped<Any>()
    }
    private val fldCalendar by lazy {
        clzMiuiStatusBarClockController.resolve().firstFieldOrNull {
            name = "mCalendar"
        }?.toTyped<Any>()
    }
    private val fldIs24 by lazy {
        clzMiuiStatusBarClockController.resolve().firstFieldOrNull {
            name = "mIs24"
        }?.toTyped<Boolean>()
    }
    private val metFormat by lazy {
        clzCalendar.resolve().firstMethod {
            name = "format"
            parameterCount = 2
        }.toTyped<String>()
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.ENABLE_GEEK_MODE.observe {
                geekMode = it
                checkState()
                checkRefreshEverySecond()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.EASY_SHOW_AMPM.observe {
                showAMPM = it
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.EASY_SHOW_LEADING_ZERO.observe {
                showLeadingZero = it
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.EASY_SHOW_SECONDS.observe {
                showSecond = it
                checkState()
                checkRefreshEverySecond()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_CLOCK.observe {
                geekPatternClock = it
                checkRefreshEverySecond()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_PAD_CLOCK.observe {
                geekPatternPadClock = it
                checkRefreshEverySecond()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_CC_DATE.observe {
                geekPatternCCDateView = it
                checkRefreshEverySecond()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_BIG_TIME.observe {
                geekPatternBigTime = it
                checkRefreshEverySecond()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_HORIZON_TIME.observe {
                geekPatternHorizonTime = it
                checkRefreshEverySecond()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Clock.GEEK_FORMAT_DATE_TIME.observe {
                geekPatternDateTime = it
                checkRefreshEverySecond()
            }
        )
        "com.android.keyguard.KeyguardUpdateMonitor".toClassOrNull()?.apply {
            val mHandler = resolve().firstFieldOrNull {
                name = "mHandler"
            }?.toTyped<Handler>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                val handler = mHandler?.get(thisObject)
                capturedHandler = WeakReference(handler)
                checkRefreshEverySecond()
                result(ori)
            }
        }
    }

    override fun onStart() {
        registerStopCleanup(
            Preferences.SystemUI.StatusBar.Clock.FIXED_WIDTH.observe {
                fixedWidth = it
            }
        )
        clzMiuiClock?.apply {
            resolve().firstMethodOrNull {
                name = "updateTime"
            }?.hook {
                if (geekMode) {
                    updateTimeGeek()
                } else {
                    updateTime()
                }
            }
        }
        checkRefreshEverySecond()
    }

    override fun onStop() {
        checkRefreshEverySecond()
    }

    override fun onSaveReloadState(): Any? {
        return capturedHandler?.get()
    }

    override fun onRestoreReloadState(state: Any?) {
        (state as? Handler)?.let {
            capturedHandler = WeakReference(it)
        }
    }

    private fun checkState() {
        updateSelfState(geekMode || showAMPM || showLeadingZero || showSecond)
    }

    private fun millisUntilNextSecond(): Long = 1000 - (System.currentTimeMillis() % 1000)

    private fun checkRefreshEverySecond() {
        val handler = capturedHandler?.get() ?: return

        handler.post {
            handler.removeCallbacks(tick)
            if (capturedHandler?.get() !== handler) return@post

            needRefreshEverySecond = isActive && isRunning && if (geekMode) {
                listOf(
                    geekPatternClock, geekPatternPadClock, geekPatternBigTime,
                    geekPatternDateTime, geekPatternCCDateView, geekPatternHorizonTime
                ).joinToString().contains("s")
            } else {
                showSecond
            }
            if (needRefreshEverySecond) {
                handler.postDelayed(tick, millisUntilNextSecond())
            }
        }
    }

    private fun HookScope.updateTime(): HookResult {
        val clockView = thisObject as? TextView
        if (clockView == null || clockView.id !in setOf(clock, big_time, horizontal_time, keyguard_clock)) return result(proceed())
        val context = clockView.context
        val controller = fldMiuiStatusBarClockController?.get(thisObject)
        val calendar = controller?.let { fldCalendar?.get(it) }
        val is24 = controller?.let { fldIs24?.get(it) }
        if (calendar == null || is24 == null) return result(proceed())
        val fmtString = getFmtString(context, clockView.id, is24)
        if (fmtString.isNotBlank()) {
            val dateTime = metFormat.invoke(calendar, context, fmtString)
            clockView.text = dateTime
            if (
                fixedWidth && needRefreshEverySecond && fmtString.contains("s") &&
                ((System.currentTimeMillis() / 1000) % 60) == 0L
            ) {
                clockView.minWidth = ceil(clockView.paint.measureText(dateTime)).toInt() + clockView.paddingLeft + clockView.paddingRight
            }
            return result(null)
        } else {
            return result(proceed())
        }
    }

    private fun HookScope.updateTimeGeek(): HookResult {
        val clockView = thisObject as? TextView
        val context = clockView?.context
        val controller = fldMiuiStatusBarClockController?.get(thisObject)
        val calendar = controller?.let { fldCalendar?.get(it) }
        val is24 = controller?.let { fldIs24?.get(it) }
        if (context == null || calendar == null || is24 == null) return result(proceed())
        val fmtString = when (clockView.id) {
            clock, keyguard_clock -> geekPatternClock
            pad_clock -> geekPatternPadClock
            big_time -> geekPatternBigTime
            date_time -> geekPatternDateTime
            normal_control_center_date_view -> geekPatternCCDateView
            horizontal_time -> geekPatternHorizonTime
            else -> null
        } ?: return result(proceed())
        val dateTime = metFormat.invoke(calendar, context, fmtString)
        clockView.text = dateTime
        if (
            fixedWidth && needRefreshEverySecond && fmtString.contains("s") &&
            ((System.currentTimeMillis() / 1000) % 60) == 0L
        ) {
            clockView.minWidth = ceil(clockView.paint.measureText(dateTime)).toInt() + clockView.paddingLeft + clockView.paddingRight
        }
        return result(null)
    }

    private fun getFmtString(context: Context, clockId: Int, is24: Boolean): String {
        val localShowAMPM = showAMPM
        val localShowSecond = showSecond
        val localShowLeadingZero = showLeadingZero
        val key = "${clockId}_${is24}_${context.resources.configuration.locales}_${localShowAMPM}_${localShowSecond}_${localShowLeadingZero}"
        return fmtStringCache.getOrPut(key) {
            var fmtString = when (clockId) {
                horizontal_time -> {
                    if (is24) {
                        ResourcesUtils.status_bar_clock_date_time_format
                    } else {
                        ResourcesUtils.status_bar_clock_date_time_format_12
                    }
                }
                else -> { // clock, big_time
                    if (is24) {
                        ResourcesUtils.fmt_time_24hour_minute
                    } else {
                        if (localShowAMPM) { ResourcesUtils.fmt_time_12hour_minute_pm }
                        else { ResourcesUtils.fmt_time_12hour_minute }
                    }
                }
            }.let { context.getString(it) }
            if (localShowSecond) {
                fmtString = fmtString
                    .replaceFirst(Regex(":mm"), ":mm:ss")
            }
            if (localShowLeadingZero) {
                val hourStr = if (is24) { "H" } else { "h" }
                fmtString = fmtString
                    .replaceFirst(Regex("[Hh]+:"), "${hourStr}${hourStr}:")
                    .replaceFirst(Regex(":ms$"), ":ss")
                    .replaceFirst(Regex(":s+$"), ":ss")
            }
            return@getOrPut fmtString
        }
    }
}