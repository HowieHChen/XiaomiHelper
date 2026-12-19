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

package dev.lackluster.mihelper.hook.rules.music

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

object HideListenCount : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private val cachedResult by lazy {
        "kotlin.Pair".toClassOrNull()?.resolve()?.firstConstructor {
            parameterCount = 2
        }?.create(false, "")
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.Music.HIDE_LISTEN_COUNT.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "com.tencent.qqmusiclite.data.repo.playhistory.PlayHistoryRepo".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "shouldShowPlayCountAndGetPlayCount"
            }?.hook {
                result(cachedResult)
            }
        }
    }
}