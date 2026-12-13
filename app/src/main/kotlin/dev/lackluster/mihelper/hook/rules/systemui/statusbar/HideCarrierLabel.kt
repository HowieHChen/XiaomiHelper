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
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.extraOf
import dev.lackluster.mihelper.hook.utils.toTyped

object HideCarrierLabel : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    enum class CarrierPosition { Unknown, Keyguard, ControlCenter }
    private var View.carrierPosition by extraOf<CarrierPosition>("KEY_CARRIER_POSITION")

    @Volatile
    private var controlCenterHideSimOne = Preferences.SystemUI.ControlCenter.HIDE_CARRIER_ONE.default
    @Volatile
    private var controlCenterHideSimTwo = Preferences.SystemUI.ControlCenter.HIDE_CARRIER_TWO.default
    @Volatile
    private var lockscreenHideSimOne = Preferences.SystemUI.LockScreen.HIDE_CARRIER_ONE.default
    @Volatile
    private var lockscreenHideSimTwo = Preferences.SystemUI.LockScreen.HIDE_CARRIER_TWO.default

    private fun checkState() {
        updateSelfState(
            controlCenterHideSimOne || controlCenterHideSimTwo ||
                lockscreenHideSimOne || lockscreenHideSimTwo
        )
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.LockScreen.HIDE_CARRIER_ONE.observe {
                lockscreenHideSimOne = it
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.LockScreen.HIDE_CARRIER_TWO.observe {
                lockscreenHideSimTwo = it
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.ControlCenter.HIDE_CARRIER_ONE.observe {
                controlCenterHideSimOne = it
                checkState()
            }
        )
        registerDisposeCleanup(
            Preferences.SystemUI.ControlCenter.HIDE_CARRIER_TWO.observe {
                controlCenterHideSimTwo = it
                checkState()
            }
        )
    }

    override fun onStart() {
        "com.android.systemui.controlcenter.shade.MiuiCarrierTextLayout".toClassOrNull()?.apply {
            val fldLeftCarrierTextView = resolve().firstFieldOrNull {
                name = "leftCarrierTextView"
            }?.toTyped<View>()
            val fldRightCarrierTextView = resolve().firstFieldOrNull {
                name = "rightCarrierTextView"
            }?.toTyped<View>()
            val metGetKeyguardHeaderLayout = resolve().optional(true).firstMethodOrNull {
                name = "getKeyguardHeaderLayout"
            }?.toTyped<Boolean>()
            val metGetQsHeaderLayout = resolve().optional(true).firstMethodOrNull {
                name = "getQsHeaderLayout"
            }?.toTyped<Boolean>()
            resolve().firstConstructorOrNull {
                parameterCount = 2
            }?.hook {
                val ori = proceed()
                val isKeyguard = metGetKeyguardHeaderLayout?.invoke(thisObject)
                val isControlCenter = metGetQsHeaderLayout?.invoke(thisObject)
                val carrierPosition =
                    if (isKeyguard == null || isControlCenter == null) CarrierPosition.ControlCenter
                    else if (isKeyguard) CarrierPosition.Keyguard
                    else if (isControlCenter) CarrierPosition.ControlCenter
                    else CarrierPosition.Unknown
                fldLeftCarrierTextView?.get(thisObject)?.carrierPosition = carrierPosition
                fldRightCarrierTextView?.get(thisObject)?.carrierPosition = carrierPosition
                result(ori)
            }
        }
        $$"com.android.systemui.controlcenter.shade.ControlCenterCarrierText$mCarrierTextCallback$1".toClassOrNull()?.apply {
            val carrierTextView = resolve().firstFieldOrNull {
                type("com.android.systemui.controlcenter.shade.ControlCenterCarrierText")
            }?.toTyped<View>()
            resolve().firstMethodOrNull {
                name = "onCarrierTextChanged"
            }?.hook {
                val carrierTextView = carrierTextView?.get(thisObject) ?: return@hook result(proceed())
                val id = carrierTextView.id
                val newArgs = args.toTypedArray()
                when (carrierTextView.carrierPosition) {
                    CarrierPosition.Keyguard -> {
                        if (
                            lockscreenHideSimOne && id == ResourcesUtils.normal_control_center_carrier_view ||
                            lockscreenHideSimTwo && id == ResourcesUtils.normal_control_center_carrier_second_view
                        ) {
                            newArgs[1] = ""
                        }
                    }
                    CarrierPosition.Unknown, CarrierPosition.ControlCenter -> {
                        if (
                            controlCenterHideSimOne && id == ResourcesUtils.normal_control_center_carrier_view ||
                            controlCenterHideSimTwo && id == ResourcesUtils.normal_control_center_carrier_second_view
                        ) {
                            newArgs[1] = ""
                        }
                    }
                    else -> {}
                }
                result(proceed(newArgs))
            }
        }
    }
}