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

package dev.lackluster.mihelper.hook.rules.systemui.notif

import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import com.highcapable.kavaref.extension.makeAccessible
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.setStaticFinalWithUnsafe
import dev.lackluster.mihelper.utils.Device

object NotifWhitelist : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private val fldUseWhiteLists by lazy {
        "com.miui.systemui.notification.NotificationSettingsManager".toClassOrNull()?.resolve()?.firstFieldOrNull {
            name = "USE_WHITE_LISTS"
            modifiers(Modifiers.STATIC)
        }?.self?.apply {
            makeAccessible()
        }
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.NotifCenter.DISABLE_NOTIF_WHITELIST.observe {
                updateSelfState(it && !Device.isInternationalBuild)
            }
        )
    }

    override fun onStart() {
        fldUseWhiteLists?.setStaticFinalWithUnsafe(false)
    }

    override fun onStop() {
        fldUseWhiteLists?.setStaticFinalWithUnsafe(!Device.isInternationalBuild)
    }
}