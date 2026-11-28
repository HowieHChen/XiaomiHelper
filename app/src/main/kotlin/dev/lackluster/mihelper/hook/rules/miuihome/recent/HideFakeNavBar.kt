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

package dev.lackluster.mihelper.hook.rules.miuihome.recent

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.nativebridge.NativeHomeControl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

class HideFakeNavBar(private val control: NativeHomeControl) : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true

    override fun onInit() {
        registerDisposeCleanup(Preferences.MiuiHome.DISABLE_RECENT_FAKE_NAVBAR.observe { enabled ->
            updateSelfState(enabled)
        })
    }

    override fun onStart() {
        control.setHideFakeNavBar(true)
    }

    override fun onStop() {
        control.setHideFakeNavBar(false)
    }
}
