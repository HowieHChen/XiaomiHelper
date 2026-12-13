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

package dev.lackluster.mihelper.hook.rules.systemui.lockscreen

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiKeyguardStatusBarView
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped

object ForceColorScheme : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    @Volatile
    private var forceColorScheme = 0

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.LockScreen.FORCE_COLOR_STATUS_BAR.observe {
                forceColorScheme = it
                updateSelfState(forceColorScheme != 0)
            }
        )
    }

    override fun onStart() {
        clzMiuiKeyguardStatusBarView?.apply {
            val fldLightLockScreenWallpaper = resolve().firstFieldOrNull {
                name = "mLightLockScreenWallpaper"
            }?.toTyped<Boolean>()
            resolve().firstMethodOrNull {
                name = "updateIconsAndTextColors"
            }?.hook {
                fldLightLockScreenWallpaper?.set(thisObject, forceColorScheme == 2)
                result(proceed())
            }
        }
    }
}