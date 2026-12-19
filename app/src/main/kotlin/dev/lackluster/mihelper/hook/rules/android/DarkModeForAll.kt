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

package dev.lackluster.mihelper.hook.rules.android

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Process
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.Device

object DarkModeForAll : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private val clzDarkModeAppData by "com.miui.darkmode.DarkModeAppData".lazyClassOrNull()
    private val clzDarkModeAppDetailInfo by "com.miui.darkmode.DarkModeAppDetailInfo".lazyClassOrNull()
    private val clzDarkModeAppSettingsInfo by "com.android.server.DarkModeAppSettingsInfo".lazyClassOrNull()
    private val defaultDarkModeAppSettingsInfo by lazy {
        clzDarkModeAppSettingsInfo?.resolve()?.firstConstructor()?.create()
    }

    override fun onInit() {
        if (Device.isInternationalBuild) return
        registerDisposeCleanup(
            Preferences.System.DISABLE_FORCE_DARK_WHITELIST.observe {
                updateSelfState(it && !Device.isInternationalBuild)
            }
        )
    }

    override fun onStart() {
        val metGetPkgName = clzDarkModeAppDetailInfo?.resolve()?.firstMethodOrNull {
            name = "getPkgName"
            emptyParameters()
        }?.toTyped<String>()
        val metGetDarkModeAppDetailInfoList = clzDarkModeAppData?.resolve()?.firstMethodOrNull {
            name = "getDarkModeAppDetailInfoList"
            parameterCount = 0
        }?.toTyped<List<Any?>>()
        val ctorDarkModeAppData = clzDarkModeAppData?.resolve()?.firstConstructor {
            emptyParameters()
        }?.toTyped()
        val metSetDarkModeAppDetailInfoList = clzDarkModeAppData?.resolve()?.firstMethodOrNull {
            name = "setDarkModeAppDetailInfoList"
            parameterCount = 1
        }?.toTyped<Unit>()
        val metSetCreateTime = clzDarkModeAppData?.resolve()?.firstMethodOrNull {
            name = "setCreateTime"
            parameterCount = 1
        }?.toTyped<Unit>()
        "com.android.server.ForceDarkAppListManager".toClassOrNull()?.apply {
            val fldForceDarkAppSettings = resolve().firstFieldOrNull {
                name = "mForceDarkAppSettings"
            }?.toTyped<HashMap<String, Any?>>()
            val fldPackageManager = resolve().firstFieldOrNull {
                name = "mPackageManager"
            }?.toTyped<PackageManager>()
            val metGetAppInfo = resolve().firstMethodOrNull {
                name = "getAppInfo"
                parameters("com.android.server.DarkModeAppSettingsInfo", ApplicationInfo::class, Int::class)
            }?.toTyped<Any?>()
            val metGetInstalledPkgList = resolve().firstMethodOrNull {
                name = "getInstalledPkgList"
                emptyParameters()
            }?.toTyped<List<PackageInfo?>>()
            resolve().optional().firstMethodOrNull {
                name = "getDarkModeAppList"
                parameters(Long::class, Int::class)
            }?.hook {
                val ori = proceed()
                if (
                    Binder.getCallingPid() == Process.myPid() ||
                    Binder.getCallingUid() != Process.SYSTEM_UID ||
                    getArg(1) != 0 || ori == null
                ) return@hook result(ori)
                val existing = metGetDarkModeAppDetailInfoList?.invoke(ori) ?: emptyList()
                val expanded = ArrayList(existing)
                val seen = existing.mapNotNullTo(HashSet()) { metGetPkgName?.invoke(it) }
                val configured = fldForceDarkAppSettings?.get(thisObject) ?: emptyMap()
                val packages = metGetInstalledPkgList?.invoke(thisObject) ?: emptyList()
                val launchablePackages = fldPackageManager?.get(thisObject)?.let { getLaunchablePackages(it) }

                for (pkg in packages) {
                    val app = pkg?.applicationInfo ?: continue
                    if (
                        !eligible(app) ||
                        launchablePackages?.contains(app.packageName) == false ||
                        configured.containsKey(app.packageName) ||
                        !seen.add(app.packageName)
                    ) continue
                    metGetAppInfo?.invoke(
                        thisObject,
                        defaultDarkModeAppSettingsInfo, app, getArg(1)
                    )?.let { expanded.add(it) }
                }
                val appData = ctorDarkModeAppData?.newInstance()?.also {
                    metSetDarkModeAppDetailInfoList?.invoke(it, expanded)
                    metSetCreateTime?.invoke(it, 0L)
                }
                result(appData ?: ori)
            }
            resolve().firstMethodOrNull {
                name = "getAppForceDarkOrigin"
                parameters(String::class)
            }?.hook {
                val ori = proceed()
                val pkg = getArg(0) as? String
                val pm = fldPackageManager?.get(thisObject)
                if (ori != true || pkg.isNullOrEmpty() || pm == null) return@hook result(ori)
                val useMiui = try {
                    val configured = fldForceDarkAppSettings?.get(thisObject) ?: emptyMap()
                    pkg !in configured && eligible(
                        pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA)
                    )
                } catch (_: PackageManager.NameNotFoundException) {
                    false
                } catch (e: Exception) {
                    e(e) { "DarkModeForAll: Cannot check app eligibility" }
                    false
                }
                result(if (useMiui) false else ori)
            }
        }
    }

    private fun eligible(app: ApplicationInfo) =
        app.uid >= Process.FIRST_APPLICATION_UID &&
                app.enabled &&
                app.flags and (
                    ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
                ) == 0 &&
                app.metaData?.getBoolean("force_dark_google") != true

    private fun getLaunchablePackages(pm: PackageManager): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        return pm.queryIntentActivities(intent, 0)
            .mapNotNullTo(HashSet()) {
                it.activityInfo?.packageName
            }
    }
}