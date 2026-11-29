/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This file is part of XiaomiHelper project

 * This file references HyperCeiler <https://github.com/ReChronoRain/HyperCeiler/blob/main/library/hook/src/main/java/com/sevtinge/hyperceiler/hook/module/hook/systemui/other/MonetThemeOverlay.java>
 * Copyright (C) 2023-2025 HyperCeiler Contributions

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

package dev.lackluster.mihelper.hook.rules.systemui

import android.graphics.Color
import androidx.core.graphics.toColorInt
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.toTyped
import java.lang.ref.WeakReference

object MonetOverlay : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    @Volatile
    private var overlayColor = Color.BLACK

    private var capturedThemeController: WeakReference<Any>? = null

    private val clzThemeOverlayController by "com.android.systemui.theme.ThemeOverlayController".lazyClassOrNull()
    private val metReevaluateSystemTheme by lazy {
        clzThemeOverlayController?.resolve()?.firstMethodOrNull {
            name = "reevaluateSystemTheme"
            parameters(Boolean::class)
        }?.toTyped<Unit>()
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.NotifCenter.ENABLE_MONET_OVERLAY.observe {
                updateSelfState(it)
            }
        )
        metReevaluateSystemTheme
        clzThemeOverlayController?.apply {
            resolve().firstMethodOrNull {
                name = "start"
            }?.hook {
                capturedThemeController = WeakReference(thisObject)
                result(proceed())
            }
        }
    }

    override fun onStart() {
        clzThemeOverlayController?.apply {
            resolve().firstMethodOrNull {
                name = "createOverlays"
                parameters(Int::class)
            }?.hook {
                val newArgs = args.toTypedArray()
                d { "createOverlays oriColor=${(newArgs[0] as? Int)?.toHexString()} overwriteColor=${overlayColor.toHexString()}" }
                newArgs[0] = overlayColor
                result(proceed(newArgs))
            }
        }
        registerStopCleanup(
            Preferences.SystemUI.NotifCenter.MONET_OVERLAY_COLOR.observe {
                overlayColor = try {
                    it.toColorInt()
                } catch (_: Exception) {
                    "#FF3482FF".toColorInt()
                }.let { colorInt ->
                    val color = Color.valueOf(colorInt)
                    Color.valueOf(color.red(), color.green(), color.blue(), 1.0f).toArgb()
                }
                invokeReevaluate()
            }
        )
    }

    override fun onSaveReloadState(): Any? {
        return capturedThemeController?.get()
    }

    override fun onRestoreReloadState(state: Any?) {
        state?.let {
            capturedThemeController = WeakReference(it)
        }
    }

    private fun invokeReevaluate() {
        if (!isRunning) return
        val reevaluateSystemTheme = metReevaluateSystemTheme
        val controller = capturedThemeController?.get()
        if (reevaluateSystemTheme != null && controller != null) {
            HostExecutor.runOnMain {
                if (!isRunning) return@runOnMain
                reevaluateSystemTheme.invoke(controller, true)
            }
        }
    }
}