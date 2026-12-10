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

package dev.lackluster.mihelper.hook.rules.milink

import android.content.Context
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.mishare.MiShareState
import dev.lackluster.mihelper.hook.rules.mishare.fragmentContext
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.utils.MLog
import org.luckypray.dexkit.query.enums.StringMatchType

/**
 * “设备互联”页只读取 mishare_switch_status，2 会被固定显示为“所有人（10分钟）”。
 * 选中“所有人（始终）”时 mishare_switch_status 仍为 2，因此需在该页刷新结束后覆盖文案。
 */
object MiShareAlwaysLabel : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true
    override val requireDexKit: Boolean = true

    private val updateMiShareState by lazy {
        DexKit.findMethodWithCache("milink_mishare_state_text") {
            matcher {
                paramCount = 0
                addUsingString("MiShareTextPreference: state: ", StringMatchType.Equals)
            }
        }
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.MiShare.ADD_ALWAYS_OPTION.observe {
                updateSelfState(it)
            }
        )
        updateMiShareState
    }

    override fun onStart() {
        val method = runCatching {
            updateMiShareState?.getMethodInstance(classLoader)
        }.getOrNull()
        if (method == null) {
            MLog.w { "MiLink MiShare state method not found" }
            return
        }
        val preferenceField = generateSequence(method.declaringClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { it.type.name == "miuix.preference.TextPreference" }
            ?.apply { isAccessible = true }
        if (preferenceField == null) {
            MLog.w { "MiLink MiShare TextPreference field not found" }
            return
        }
        method.hook {
            val original = proceed()
            val preference = runCatching { preferenceField.get(thisObject) }.getOrNull()
            val context = preference?.fragmentContext()
            if (
                preference != null && context != null &&
                MiShareState.switchStatus(context) == 2 &&
                MiShareState.isAlwaysSelected(context)
            ) {
                val label = if (context.isChinese()) "所有人（始终）" else "Everyone (always)"
                runCatching {
                    preference.javaClass.methods.firstOrNull {
                        it.name == "setText" && it.parameterCount == 1 &&
                            it.parameterTypes[0].isAssignableFrom(String::class.java)
                    }?.invoke(preference, label)
                }.onFailure {
                    MLog.w { "Failed to update MiLink MiShare label: ${it.message}" }
                }
            }
            result(original)
        }
    }

    private fun Context.isChinese(): Boolean =
        resources.configuration.locales[0].language.startsWith("zh")
}
