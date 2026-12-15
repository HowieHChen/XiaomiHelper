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

package dev.lackluster.mihelper.hook.rules.systemui.media

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.toTyped

object UnlockCustomAction : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private var enabled: Boolean? = null

    override fun onInit() {
        if (enabled == null) {
            enabled = Preferences.SystemUI.MediaControl.Shared.LYT_UNLOCK_ACTION.get()
        }
        updateSelfState(enabled != false)
    }

    override fun onStart() {
        "com.miui.systemui.notification.NotificationSettingsManager".toClassOrNull()?.apply {
            val fldHiddenCustomActionsList = resolve().firstFieldOrNull {
                name = "mHiddenCustomActionsList"
            }?.toTyped<List<String>>()
            val fldHiddenCustomActionsListLocal = resolve().firstFieldOrNull {
                name = "mHiddenCustomActionsListLocal"
            }?.toTyped<List<String>>()
            val emptyList = emptyList<String>()
            resolve().firstConstructor().hook {
                val ori = proceed()
                fldHiddenCustomActionsList?.set(thisObject, emptyList)
                fldHiddenCustomActionsListLocal?.set(thisObject, emptyList)
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onCloudDataUpdated"
            }?.hook {
                val ori = proceed()
                fldHiddenCustomActionsList?.set(thisObject, emptyList)
                fldHiddenCustomActionsListLocal?.set(thisObject, emptyList)
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onLocalDataUsed"
            }?.hook {
                val ori = proceed()
                fldHiddenCustomActionsList?.set(thisObject, emptyList)
                fldHiddenCustomActionsListLocal?.set(thisObject, emptyList)
                result(ori)
            }
        }
    }

    override fun onSaveReloadState(): Any? {
        return enabled
    }

    override fun onRestoreReloadState(state: Any?) {
        (state as? Boolean)?.let { enabled = it }
    }
}