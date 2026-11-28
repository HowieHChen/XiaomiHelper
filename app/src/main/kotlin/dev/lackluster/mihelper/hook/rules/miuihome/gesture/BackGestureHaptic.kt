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

package dev.lackluster.mihelper.hook.rules.miuihome.gesture

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

class BackGestureHaptic(private val nativeControl: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle get() = true
    override val supportsHotReload get() = true
    private var requestedMode = 0

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.MiuiHome.BACK_GESTURE_HAPTIC.observe { mode ->
                synchronized(session.lock) {
                    if (!isActive) return@synchronized
                    requestedMode = mode.takeIf { it in 0..2 } ?: 0
                    updateSelfState(requestedMode != 0)
                    nativeControl.setHapticMode(if (isRunning) requestedMode else 0)
                }
            }
        )
    }

    override fun onStart() {
        nativeControl.setHapticMode(requestedMode)
    }

    override fun onStop() {
        nativeControl.setHapticMode(0)
    }
}