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

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped

object NotifFreeform : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.NotifCenter.ALWAYS_ALLOW_FREEFORM.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        val clzMiuiFreeFormManager = "miui.app.MiuiFreeFormManager".toClassOrNull()
        val metGetAllFreeFormStackInfosOnDisplay = clzMiuiFreeFormManager?.resolve()?.firstMethodOrNull {
            name = "getAllFreeFormStackInfosOnDisplay"
            modifiers(Modifiers.STATIC)
            parameters(Int::class)
        }?.toTyped<List<*>>()
        val metHasMiuiFreeformOnShellFeature = clzMiuiFreeFormManager?.resolve()?.firstMethodOrNull {
            name = "hasMiuiFreeformOnShellFeature"
            modifiers(Modifiers.STATIC)
            parameterCount = 0
        }?.toTyped<Boolean>()
        val metGetIntent = PendingIntent::class.resolve().firstMethod {
            name = "getIntent"
            parameterCount = 0
        }.toTyped<Intent>()
        val fldPackageName = $$"miui.app.MiuiFreeFormManager$MiuiFreeFormStackInfo".toClassOrNull()?.resolve()?.firstFieldOrNull {
            name = "packageName"
        }?.toTyped<String>()
        "com.android.systemui.statusbar.notification.policy.AppMiniWindowManagerImpl".toClassOrNull()?.apply {
            val fldIsDeskModeOn = resolve().firstFieldOrNull {
                name = "isDeskModeOn"
            }?.toTyped<Boolean>()
            val fldHasSmallWindow = resolve().firstFieldOrNull {
                name = "mHasSmallWindow"
            }?.toTyped<Boolean>()
            val fldTopActivity = resolve().firstFieldOrNull {
                name = "mTopActivity"
            }?.toTyped<ComponentName>()
            val fldBaseActivity = resolve().firstFieldOrNull {
                name = "mBaseActivity"
            }?.toTyped<ComponentName>()
            val fldTopWindowPackage = resolve().firstFieldOrNull {
                name = "mTopWindowPackage"
            }?.toTyped<String>()
            resolve().firstMethodOrNull {
                name = "canNotificationSlide"
            }?.hook {
                val pkgName = getArg(0) as? String
                val pendingIntent = getArg(1) as? PendingIntent
                if (pendingIntent == null || !pendingIntent.isActivity) {
                    return@hook result(false)
                }
                val intent = metGetIntent.invoke(pendingIntent)
                try {
                    val usesShellFreeform = metHasMiuiFreeformOnShellFeature?.invoke(null)
                    val stacks = metGetAllFreeFormStackInfosOnDisplay?.invoke(null, 0)
                    if (
                        usesShellFreeform == true &&
                        !stacks.isNullOrEmpty() &&
                        intent != null &&
                        stacks.any { pkgName == fldPackageName?.get(it) }
                    ) {
                        return@hook result(false)
                    }
                } catch (t: Throwable) {
                    e(t)
                }
                if (fldIsDeskModeOn?.get(thisObject) == true) {
                    return@hook result(false)
                }
                val targetComponent = intent?.component
                val topActivity = fldTopActivity?.get(thisObject)
                val baseActivity = fldBaseActivity?.get(thisObject)
                if ("com.tencent.mm.framework.app.UIPageFragmentActivity" == topActivity?.className) {
                    return@hook result(false)
                }
                if ("com.tencent.mm" == pkgName) {
                    val target = targetComponent ?: return@hook result(false)
                    if (target.className == topActivity?.className) {
                        return@hook result(false)
                    }
                    val sameForegroundPackage = target.packageName == topActivity?.packageName
                    result(!sameForegroundPackage || fldHasSmallWindow?.get(thisObject) == false)
                } else {
                    result(pkgName != baseActivity?.packageName && pkgName != fldTopWindowPackage?.get(thisObject))
                }
            }
        }
    }
}