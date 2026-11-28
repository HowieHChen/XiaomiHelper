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

package dev.lackluster.mihelper.hook.rules.miuihome

import dev.lackluster.mihelper.data.preference.Preferences.MiuiHome
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

class ForceColorScheme(private val control: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private var options = 0

    override fun onInit() {
        val preferences = listOf(MiuiHome.FORCE_COLOR_TEXT_ICON, MiuiHome.FORCE_COLOR_STATUS_BAR)
        preferences.forEachIndexed { index, preference ->
            val shift = index * 2
            registerDisposeCleanup(preference.observe { mode ->
                synchronized(session.lock) {
                    if (!isActive) return@synchronized
                    val value = if (mode in 1..2) mode else 0
                    options = (options and (3 shl shift).inv()) or (value shl shift)
                    updateSelfState(options != 0)
                    if (isRunning) control.setColorScheme(options)
                }
            })
        }
    }

    override fun onStart() {
        control.setColorScheme(options)
    }

    override fun onStop() {
        control.setColorScheme(0)
    }
}
