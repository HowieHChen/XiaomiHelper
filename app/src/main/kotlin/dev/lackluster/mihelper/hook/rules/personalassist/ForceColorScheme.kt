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

package dev.lackluster.mihelper.hook.rules.personalassist

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

object ForceColorScheme : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    @Volatile
    private var colorMode = 0

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.MiuiHome.FORCE_COLOR_MINUS.observe {
                colorMode = it.convertToColorMode()
                updateSelfState(it > -1)
            }
        )
    }

    override fun onStart() {
        "com.miui.personalassistant.utils.wallpaper.WallpaperUtils".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "setCurrentWallpaperColorMode"
            }?.hook {
                val newArgs = args.toTypedArray()
                newArgs[0] = colorMode
                result(proceed(newArgs))
            }
            resolve().firstMethodOrNull {
                name = "setCurrentStatusBarAreaColorMode"
            }?.hook {
                val newArgs = args.toTypedArray()
                newArgs[0] = colorMode
                result(proceed(newArgs))
            }
            resolve().firstMethodOrNull {
                name = "setCurrentWallPaperHeadColorMode"
            }?.hook {
                val newArgs = args.toTypedArray()
                newArgs[0] = colorMode
                result(proceed(newArgs))
            }
        }
    }

    private fun Int.convertToColorMode(): Int {
        return when(this) {
            1 -> 0
            2 -> 2
            else -> -1
        }
    }
}