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

package dev.lackluster.mihelper.hook.rules.systemui.media

import android.content.Context
import android.content.res.Configuration
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiMediaViewControllerImpl
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.toTyped

object AlwaysDark : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private var ncBackgroundStyle: Int? = null
    private var ncAlwaysDark: Boolean? = null

    override fun onInit() {
        ncBackgroundStyle = ncBackgroundStyle ?: Preferences.SystemUI.MediaControl.Shared.BG_STYLE.get(false).get()
        ncAlwaysDark = ncAlwaysDark ?: Preferences.SystemUI.MediaControl.NotifCenter.BG_ALWAYS_DARK.get()

        updateSelfState(ncBackgroundStyle == 0 && ncAlwaysDark == true)
    }

    override fun onStart() {
        clzMiuiMediaViewControllerImpl?.apply {
            val fldContext = resolve().firstFieldOrNull {
                name = "context"
            }?.toTyped<Context>()
            val fldMediaFullAodListener = resolve().firstFieldOrNull {
                name = "mediaFullAodListener"
            }?.toTyped<Any>()
            val fldFullAodController = resolve().firstFieldOrNull {
                name = "fullAodController"
            }?.toTyped<Any>()
            val fldListeners = "com.android.systemui.statusbar.notification.fullaod.NotifiFullAodController".toClassOrNull()
                ?.resolve()?.firstFieldOrNull {
                    name = "mListeners"
                }?.toTyped<ArrayList<*>>()
            val metGet = "dagger.Lazy".toClassOrNull()?.resolve()?.firstMethodOrNull {
                name = "get"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "updateForegroundColors"
            }?.hook {
                val context = fldContext?.get(thisObject)
                if (context != null) {
                    val oriConfiguration = context.resources.configuration
                    if (oriConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES) {
                        val configuration = Configuration(oriConfiguration).apply {
                            uiMode = (oriConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                        }
                        val wrappedContext = context.createConfigurationContext(configuration)
                        fldContext.set(thisObject, wrappedContext)
                    }
                }
                try {
                    result(proceed())
                } finally {
                    fldContext?.set(thisObject, context)
                }
            }
            resolve().firstMethodOrNull {
                name = "attach"
            }?.hook {
                val ori = proceed()
                val mediaFullAodListener = fldMediaFullAodListener?.get(thisObject)
                val fullAodControllerLazy = fldFullAodController?.get(thisObject)
                val fullAodController = fullAodControllerLazy?.let { it1 -> metGet?.invoke(it1) }
                if (mediaFullAodListener != null && fullAodController != null) {
                    fldListeners?.get(fullAodController)?.remove(mediaFullAodListener)
                }
                result(ori)
            }
        }
        val clzMiuiMediaHeaderView = "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaHeaderView".toClassOrNull()
        listOf(
            "com.android.systemui.statusbar.notification.style.vieweffect.MediaViewBlurEffect",
            "com.android.systemui.statusbar.notification.style.vieweffect.MediaViewBlurOnKeyguardEffect",
            "com.android.systemui.statusbar.notification.style.vieweffect.MediaViewGlassEffect",
            "com.android.systemui.statusbar.notification.style.vieweffect.MediaViewGlassFullAodEffect",
            "com.android.systemui.statusbar.notification.style.vieweffect.MediaViewGlassOnKeyguardEffect",
            "com.android.systemui.statusbar.notification.style.vieweffect.MediaViewGlassOnKeyguardLightWallPaperEffect",
            "com.android.systemui.statusbar.notification.style.vieweffect.MediaViewNormalEffect",
        ).forEach {
            it.toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "apply"
                parameters("java.lang.Object", "android.content.Context")
            }?.hook {
                val newArgs = args.toTypedArray()
                val context = newArgs[1] as? Context
                if (clzMiuiMediaHeaderView?.isInstance(newArgs[0]) == true && context != null) {
                    val oriConfiguration = context.resources.configuration
                    if (oriConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES) {
                        val configuration = Configuration(oriConfiguration).apply {
                            uiMode = (oriConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                        }
                        val wrappedContext = context.createConfigurationContext(configuration)
                        newArgs[1] = wrappedContext
                    }
                }
                result(proceed(newArgs))
            }
        }
        }
    }

    override fun onSaveReloadState(): Any = hashMapOf(
        "ncBackgroundStyle" to ncBackgroundStyle,
        "ncAlwaysDark" to ncAlwaysDark,
    )

    override fun onRestoreReloadState(state: Any?) {
        val config = state as? Map<*, *> ?: return
        ncBackgroundStyle = config["ncBackgroundStyle"] as? Int
        ncAlwaysDark = config["ncAlwaysDark"] as? Boolean
    }
}