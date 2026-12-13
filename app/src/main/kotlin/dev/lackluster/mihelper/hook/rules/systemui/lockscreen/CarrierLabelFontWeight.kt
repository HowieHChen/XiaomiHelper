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

package dev.lackluster.mihelper.hook.rules.systemui.lockscreen

import android.graphics.Typeface
import android.widget.TextView
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiKeyguardStatusBarView
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getTypeface
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped

object CarrierLabelFontWeight : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    @Volatile
    private var valueLockScreenCarrierFW = Preferences.SystemUI.StatusBar.Font.LOCK_SCREEN_CARRIER_WEIGHT.default
    @Volatile
    private var typefaceLockScreenCarrierFW = Typeface.DEFAULT_BOLD
    private val clzMiuiCarrierTextLayout by "com.android.systemui.controlcenter.shade.MiuiCarrierTextLayout".lazyClassOrNull()
    private val fldLeftCarrierTextView by lazy {
        clzMiuiCarrierTextLayout?.resolve()?.firstFieldOrNull {
            name = "leftCarrierTextView"
        }?.toTyped<Any>()
    }
    private val fldRightCarrierTextView by lazy {
        clzMiuiCarrierTextLayout?.resolve()?.firstFieldOrNull {
            name = "rightCarrierTextView"
        }?.toTyped<Any>()
    }
    private val metGetCarrierTextView by lazy {
        "com.android.systemui.controlcenter.shade.ControlCenterCarrierText".toClassOrNull()
            ?.resolve()?.firstMethodOrNull {
                name = "getCarrierTextView"
            }?.toTyped<TextView>()
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.Font.CUSTOM_LOCK_SCREEN_CARRIER.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        registerStopCleanup(
            Preferences.SystemUI.StatusBar.Font.LOCK_SCREEN_CARRIER_WEIGHT.observe {
                valueLockScreenCarrierFW = it
                typefaceLockScreenCarrierFW = getTypeface(valueLockScreenCarrierFW)
            }
        )
        clzMiuiKeyguardStatusBarView?.apply {
            val mCarrierTextLayout = resolve().optional(true).firstFieldOrNull {
                name = "mCarrierTextLayout"
            }?.toTyped<Any>()
            resolve().method {
                name {
                    it == "onDensityOrFontScaleChanged" || it.startsWith("onMiuiThemeChanged")
                }
            }.hookAll {
                val ori = proceed()
                mCarrierTextLayout?.get(thisObject)?.let {
                    listOfNotNull(
                        fldLeftCarrierTextView?.get(it),
                        fldRightCarrierTextView?.get(it)
                    ).forEach { carrierLabel ->
                        metGetCarrierTextView?.invoke(carrierLabel)?.typeface = typefaceLockScreenCarrierFW
                    }
                }
                result(ori)
            }
        }
    }
}