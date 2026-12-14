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

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.get
import androidx.core.view.isNotEmpty
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.REAL_STYLE_ICON_ONLY
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.REAL_STYLE_LINE
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.REAL_STYLE_TEXT_IN
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.REAL_STYLE_TEXT_OUT
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.STYLE_DEFAULT
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.STYLE_HIDDEN
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.STYLE_ICON_ONLY
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.STYLE_LINE
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.STYLE_TEXT_IN
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.STYLE_TEXT_ONLY
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.STYLE_TEXT_OUT
import dev.lackluster.mihelper.data.Constants.BatteryIndicator.TAG_POSITION_CONTROL_CENTER
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiBatteryMeterView
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.toTyped
import java.lang.ref.WeakReference
import java.util.WeakHashMap

object BatteryIndicatorStyle : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private data class Config(val statusBarStyle: Int, val controlCenterStyle: Int)
    private data class ViewStyle(val selectedStyle: Int, val realStyle: Int)

    private lateinit var config: Config
    private val viewStyles = WeakHashMap<View, ViewStyle>()

    override fun onInit() {
        if (!::config.isInitialized) {
            config = Config(
                Preferences.SystemUI.StatusBar.IconDetail.BATTERY_STYLE_BAR.get(),
                Preferences.SystemUI.StatusBar.IconDetail.BATTERY_STYLE_CC.get(),
            )
        }
        updateSelfState(config.statusBarStyle != STYLE_DEFAULT || config.controlCenterStyle != STYLE_DEFAULT)
    }

    override fun onSaveReloadState(): Any {
        val views = synchronized(viewStyles) {
            ArrayList(viewStyles.map { (view, style) ->
                arrayListOf(WeakReference(view), style.selectedStyle, style.realStyle)
            })
        }
        // 热重载沿用本次 SystemUI 启动时的偏好，现有 View 保留已经应用的布局。
        return hashMapOf(
            "STATUS_BAR_BATTERY_STYLE" to config.statusBarStyle,
            "CONTROL_CENTER_BAR_STYLE" to config.controlCenterStyle,
            "VIEWS" to views,
        )
    }

    override fun onRestoreReloadState(state: Any?) {
        val snapshot = state as? Map<*, *> ?: return
        val statusBarStyle = snapshot["STATUS_BAR_BATTERY_STYLE"] as? Int ?: return
        val controlCenterStyle = snapshot["CONTROL_CENTER_BAR_STYLE"] as? Int ?: return
        config = Config(statusBarStyle, controlCenterStyle)
        val views = snapshot["VIEWS"] as? List<*> ?: return
        synchronized(viewStyles) {
            views.forEach { entry ->
                val row = entry as? List<*> ?: return@forEach
                val view = (row.getOrNull(0) as? WeakReference<*>)?.get() as? View ?: return@forEach
                val selectedStyle = row.getOrNull(1) as? Int ?: return@forEach
                val realStyle = row.getOrNull(2) as? Int ?: return@forEach
                viewStyles[view] = ViewStyle(selectedStyle, realStyle)
            }
        }
    }

    override fun onStart() {
        val activation = captureActivation()
        clzMiuiBatteryMeterView?.apply {
            val mLayoutFromTag = resolve().firstFieldOrNull {
                name = "mLayoutFromTag"
            }?.toTyped<Int>()
            val mBatteryDigitalView = resolve().firstFieldOrNull {
                name = "mBatteryDigitalView"
            }?.toTyped<ViewGroup>()
            val mBatteryPercentContainer = resolve().firstFieldOrNull {
                name = "mBatteryPercentContainer"
            }?.toTyped<ViewGroup>()
            val mToAod = resolve().firstFieldOrNull {
                name = "mToAod"
            }?.toTyped<Boolean>()
            resolve().firstMethodOrNull {
                name = "setLayoutFromTag"
            }?.hook(id = "battery-indicator-style.set-layout-from-tag") {
                val ori = proceed()
                val view = thisObject as? View ?: return@hook result(ori)
                val isControlCenter = mLayoutFromTag?.get(view) == TAG_POSITION_CONTROL_CENTER
                val style = if (isControlCenter) config.controlCenterStyle else config.statusBarStyle
                if (style != STYLE_DEFAULT) {
                    synchronized(viewStyles) {
                        if (!isCurrentActivation(activation)) return@hook result(ori)
                        viewStyles[view] = ViewStyle(style, mapToRealStyle(style, !isControlCenter))
                    }
                }
                if (style == STYLE_TEXT_ONLY) {
                    val batteryDigitalView = mBatteryDigitalView?.get(thisObject)
                    val batteryPercentContainer = mBatteryPercentContainer?.get(thisObject)
                    if (batteryDigitalView != null && batteryPercentContainer?.isNotEmpty() == true) {
                        val children = List(batteryPercentContainer.childCount) {
                            batteryPercentContainer[it]
                        }
                        val context = batteryDigitalView.context
                        batteryDigitalView.removeAllViews()
                        batteryPercentContainer.removeAllViews()
                        val params = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        batteryDigitalView.addView(
                            LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                layoutDirection = LinearLayout.LAYOUT_DIRECTION_LTR
                                layoutParams = params
                                children.forEachIndexed { index, view ->
                                    addView(view, index, params)
                                }
                            },
                            params
                        )
                        view.requestLayout()
                    }
                }
                if (style == STYLE_HIDDEN) {
                    view.visibility = View.GONE
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onBatteryStyleChanged"
            }?.hook(id = "battery-indicator-style.on-battery-style-changed") {
                val view = thisObject as? View ?: return@hook result(proceed())
                val style = synchronized(viewStyles) { viewStyles[view] } ?: return@hook result(proceed())
                val newArgs = args.toTypedArray()
                newArgs[0] = style.realStyle
                if (style.selectedStyle == STYLE_TEXT_ONLY) {
                    mToAod?.set(thisObject, false)
                }
                result(proceed(newArgs))
            }
            if (config.statusBarStyle == STYLE_HIDDEN || config.controlCenterStyle == STYLE_HIDDEN) {
                resolve().firstMethodOrNull {
                    name {
                        it.startsWith("updateVisibility")
                    }
                }?.hook(id = "battery-indicator-style.update-visibility") {
                    val view = thisObject as? View ?: return@hook result(proceed())
                    val style = synchronized(viewStyles) { viewStyles[view] }
                    if (style?.selectedStyle == STYLE_HIDDEN) {
                        result(null)
                    } else {
                        result(proceed())
                    }
                }
            }
        }
    }

    private fun mapToRealStyle(style: Int, allowLineStyle: Boolean): Int {
        return when (style) {
            STYLE_ICON_ONLY -> REAL_STYLE_ICON_ONLY
            STYLE_TEXT_IN -> REAL_STYLE_TEXT_IN
            STYLE_LINE -> if (allowLineStyle) REAL_STYLE_LINE else REAL_STYLE_ICON_ONLY
            STYLE_TEXT_OUT -> REAL_STYLE_TEXT_OUT
            STYLE_TEXT_ONLY -> REAL_STYLE_TEXT_IN
            else -> REAL_STYLE_ICON_ONLY
        }
    }
}
