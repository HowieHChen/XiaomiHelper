/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This file is part of XiaomiHelper project
 * Copyright (C) 2026 HowieHChen, howie.dev@outlook.com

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

class PredictiveBackProgress(private val nativeControl: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private var requested = false

    override fun onInit() {
        registerDisposeCleanup(Preferences.MiuiHome.FIX_PREDICTIVE_BACK_PROG.observe { enabled ->
            synchronized(session.lock) {
                if (!isActive) return@synchronized
                requested = enabled
                updateSelfState(enabled)
                nativeControl.setPredictiveProgress(isRunning && requested)
            }
        })
    }

    override fun onStart() {
        nativeControl.setPredictiveProgress(requested)
    }

    override fun onStop() {
        nativeControl.setPredictiveProgress(false)
    }
}
