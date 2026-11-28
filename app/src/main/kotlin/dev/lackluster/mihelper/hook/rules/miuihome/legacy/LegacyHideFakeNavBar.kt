///*
// * SPDX-License-Identifier: GPL-3.0-or-later
// *
// * This file is part of XiaomiHelper project
// * Copyright (C) 2023 HowieHChen, howie.dev@outlook.com
// *
// * This program is free software: you can redistribute it and/or modify
// * it under the terms of the GNU General Public License as published by
// * the Free Software Foundation, either version 3 of the License, or
// * (at your option) any later version.
// *
// * This program is distributed in the hope that it will be useful,
// * but WITHOUT ANY WARRANTY; without even the implied warranty of
// * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// * GNU General Public License for more details.
// *
// * You should have received a copy of the GNU General Public License
// * along with this program. If not, see <https://www.gnu.org/licenses/>.
// */
//
//package dev.lackluster.mihelper.hook.rules.miuihome.recent
//
//import com.highcapable.kavaref.KavaRef.Companion.resolve
//import dev.lackluster.mihelper.data.preference.Preferences
//import dev.lackluster.mihelper.hook.base.StaticHooker
//import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
//
//internal object LegacyHideFakeNavBar : StaticHooker() {
//    override fun onInit() {
//        updateSelfState(Preferences.MiuiHome.DISABLE_RECENT_FAKE_NAVBAR.get())
//    }
//
//    override fun onHook() {
//        "com.miui.home.recents.views.RecentsContainer".toClassOrNull()?.apply {
//            resolve().firstMethodOrNull {
//                name = "showLandscapeOverviewGestureView"
//            }?.hook {
//                result(null)
//            }
//        }
//    }
//}
