///*
// * SPDX-License-Identifier: GPL-3.0-or-later
// *
// * This file is part of XiaomiHelper project
// * Copyright (C) 2025 HowieHChen, howie.dev@outlook.com
//
// * This program is free software: you can redistribute it and/or modify
// * it under the terms of the GNU General Public License as published by
// * the Free Software Foundation, either version 3 of the License, or
// * any later version.
//
// * This program is distributed in the hope that it will be useful,
// * but WITHOUT ANY WARRANTY; without even the implied warranty of
// * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// * GNU General Public License for more details.
//
// * You should have received a copy of the GNU General Public License
// * along with this program. If not, see <https://www.gnu.org/licenses/>.
// */
//
//package dev.lackluster.mihelper.hook.rules.systemui.notif
//
//import android.annotation.SuppressLint
//import android.app.Notification
//import android.service.notification.StatusBarNotification
//import com.highcapable.kavaref.KavaRef.Companion.resolve
//import dev.lackluster.mihelper.data.preference.Preferences
//import dev.lackluster.mihelper.hook.base.StaticHooker
//import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
//import dev.lackluster.mihelper.hook.utils.RemotePreferences.lazyGet
//import dev.lackluster.mihelper.hook.utils.extraOf
//import dev.lackluster.mihelper.hook.utils.toTyped
//import com.highcapable.kavaref.extension.classOf
//
//@SuppressLint("ReplaceWithKavaRefExtension")
//object LayoutAndRankOpt : StaticHooker() {
//    private var Any.priority by extraOf("KEY_PRIORITY", 0)
//    private var Any.peopleType by extraOf("KEY_PEOPLE_TYPE", 0)
//
//    private const val VAL_PEOPLE_ALERTING = 2
//    private const val VAL_PRIORITY_PEOPLE = 1
//
//    private val hideSectionHeader by Preferences.SystemUI.NotifCenter.LR_OPT_HIDE_SECTION_HEADER.lazyGet()
//    private val hideSectionGap by Preferences.SystemUI.NotifCenter.LR_OPT_HIDE_SECTION_GAP.lazyGet()
//    private val rerank by Preferences.SystemUI.NotifCenter.LR_OPT_RERANK.lazyGet()
//    private val pinnedAppsEnabled by Preferences.SystemUI.NotifCenter.LR_OPT_PINNED_APPS_ENABLED.lazyGet()
//    private val pinnedAppsOrder by Preferences.SystemUI.NotifCenter.LR_OPT_PINNED_APPS_ORDER.lazyGet()
//    private val pinnedAppPriorities by lazy {
//        buildMap {
//            pinnedAppsOrder.forEach { rule ->
//                val parts = rule.split(":", limit = 2)
//                val pkg = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
//                val index = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }
//                if (pkg != null && index != null) {
//                    put(pkg, index)
//                }
//            }
//        }
//    }
//
//    private val clzPipelineEntry by "com.android.systemui.statusbar.notification.collection.PipelineEntry".lazyClassOrNull()
//    private val metGetPeopleType by lazy {
//        "com.android.systemui.statusbar.notification.collection.coordinator.ConversationCoordinator".toClassOrNull()
//            ?.resolve()?.firstMethodOrNull {
//                name = "getPeopleType"
//            }?.toTyped<Int>()
//    }
//    private val getRepresentativeEntry by lazy {
//        clzPipelineEntry?.resolve()?.firstMethodOrNull {
//            name = "getRepresentativeEntry"
//        }?.toTyped<Any>()
//    }
//    private val mSbn by lazy {
//        "com.android.systemui.statusbar.notification.collection.NotificationEntry".toClassOrNull()
//            ?.resolve()?.firstFieldOrNull {
//                name = "mSbn"
//            }?.toTyped<StatusBarNotification>()
//    }
//    private val mIsFocusNotification by lazy {
//        "com.android.systemui.statusbar.notification.ExpandedNotification".toClassOrNull()
//            ?.resolve()?.firstFieldOrNull {
//                name = "mIsFocusNotification"
//            }?.toTyped<Boolean>()
//    }
//    private val mIsSystemApp by lazy {
//        "com.android.systemui.statusbar.notification.ExpandedNotification".toClassOrNull()
//            ?.resolve()?.firstFieldOrNull {
//                name = "mIsSystemApp"
//            }?.toTyped<Boolean>()
//    }
//    private val isStyle by lazy {
//        classOf<Notification>().resolve().firstMethod {
//            name = "isStyle"
//            parameters(Class::class.java)
//        }.toTyped<Boolean>()
//    }
//
//    override fun onInit() {
//        updateSelfState(Preferences.SystemUI.NotifCenter.ENABLE_LAYOUT_RANK_OPT.get())
//    }
//
//    override fun onHook() {
//        if (hideSectionHeader) {
//            "com.android.systemui.statusbar.notification.collection.provider.SectionHeaderVisibilityProvider".toClassOrNull()?.apply {
//                val neverShowSectionHeaders = resolve().firstFieldOrNull {
//                    name = "neverShowSectionHeaders"
//                }?.toTyped<Boolean>()
//                val sectionHeadersVisible = resolve().firstFieldOrNull {
//                    name = "sectionHeadersVisible"
//                }?.toTyped<Boolean>()
//                resolve().firstConstructor().hook {
//                    val ori = proceed()
//                    neverShowSectionHeaders?.set(thisObject, true)
//                    sectionHeadersVisible?.set(thisObject, true)
//                    result(ori)
//                }
//            }
//            $$"com.android.systemui.statusbar.notification.collection.coordinator.MiuiNotifCoordinator$trackNotifUnoccludedState$1$1".toClassOrNull()?.apply {
//                resolve().optional().firstMethodOrNull {
//                    name = "emit"
//                }?.hook {
//                    val newArgs = args.toTypedArray()
//                    newArgs[0] = true
//                    result(proceed(newArgs))
//                }
//            }
//        }
//        if (hideSectionGap) {
//            "com.android.systemui.statusbar.notification.stack.StackScrollAlgorithm".toClassOrNull()?.apply {
//                val mGapHeight = resolve().firstFieldOrNull {
//                    name = "mGapHeight"
//                }?.toTyped<Float>()
//                val mGapHeightOnLockscreen = resolve().firstFieldOrNull {
//                    name = "mGapHeightOnLockscreen"
//                }?.toTyped<Float>()
//                resolve().firstMethodOrNull {
//                    name = "initView"
//                }?.hook {
//                    val ori = proceed()
//                    mGapHeight?.set(thisObject, 0.0f)
//                    mGapHeightOnLockscreen?.set(thisObject, 0.0f)
//                    result(ori)
//                }
//            }
//        }
//        if (rerank) {
//            $$"com.android.systemui.statusbar.notification.collection.coordinator.ConversationCoordinator$peopleAlertingSectioner$1".toClassOrNull()?.apply {
//                val type = resolve().firstField {
//                    type(Int::class)
//                }.toTyped<Int>()
//                val conversationCoordinator = resolve().firstField {
//                    type("com.android.systemui.statusbar.notification.collection.coordinator.ConversationCoordinator")
//                }.toTyped<Any>()
//                resolve().firstMethodOrNull {
//                    name = "isInSection"
//                }?.hook {
//                    val ori = proceed()
//                    val pipelineEntry = getArg(0)
//                    val isConversation = ori as? Boolean ?: false
//                    if (isConversation) {
//                        val nowType = type.get(thisObject) ?: 0
//                        val peopleType = conversationCoordinator.get(thisObject)?.let {
//                            metGetPeopleType?.invoke(pipelineEntry)
//                        } ?: 0
//                        pipelineEntry?.priority = if (nowType == 1) VAL_PRIORITY_PEOPLE else VAL_PEOPLE_ALERTING
//                        pipelineEntry?.peopleType = peopleType
//                        result(false)
//                    } else {
//                        result(ori)
//                    }
//                }
//            }
//            $$"com.android.systemui.statusbar.notification.collection.legacy.NotificationRankingManagerInjectorImplKt$miuiRankingComparator$1".toClassOrNull()?.apply {
//                resolve().firstMethodOrNull {
//                    name = "compare"
//                }?.hook {
//                    val notification1 = getArg(0)?.let { pipelineEntry ->
//                        getRepresentativeEntry?.invoke(pipelineEntry)?.let { notificationEntry ->
//                            mSbn?.get(notificationEntry)
//                        }
//                    }
//                    val notification2 = getArg(1)?.let { pipelineEntry ->
//                        getRepresentativeEntry?.invoke(pipelineEntry)?.let { notificationEntry ->
//                            mSbn?.get(notificationEntry)
//                        }
//                    }
//                    val tail1 = notification1?.notification?.extras?.getBoolean("miui.showAtTail", false)
//                    val tail2 = notification2?.notification?.extras?.getBoolean("miui.showAtTail", false)
//                    val isSystemWarning1 = isSystemWarning(notification1)
//                    val isSystemWarning2 = isSystemWarning(notification2)
//                    val isFocusNotification1 = isFocusNotification(notification1)
//                    val isFocusNotification2 = isFocusNotification(notification2)
//                    val priorityMessage1 = priorityMessage(getArg(0))
//                    val priorityMessage2 = priorityMessage(getArg(1))
//                    val pinnedAppPriority1 = if (priorityMessage1 == 0) pinnedAppPriority(notification1) else Int.MAX_VALUE
//                    val pinnedAppPriority2 = if (priorityMessage2 == 0) pinnedAppPriority(notification2) else Int.MAX_VALUE
//                    result(
//                        if (tail1 != tail2) {
//                            if (tail2 == true) -1 else 1
//                        } else if (isSystemWarning1 != isSystemWarning2) {
//                            if (isSystemWarning1) -1 else 1
//                        } else if (isFocusNotification1 != isFocusNotification2) {
//                            if (isFocusNotification1) -1 else 1
//                        } else if (priorityMessage1 != priorityMessage2) {
//                            if (priorityMessage1 > priorityMessage2) -1 else 1
//                        } else if (pinnedAppPriority1 != pinnedAppPriority2) {
//                            if (pinnedAppPriority1 < pinnedAppPriority2) -1 else 1
//                        } else {
//                            0
//                        }
//                    )
//                }
//            }
//        }
//    }
//
//    private fun isSystemWarning(notification: Any?): Boolean {
//        return notification is StatusBarNotification && mIsSystemApp?.get(notification) == true &&
//                notification.notification?.extras?.getBoolean("miui.systemWarnings", false) == true
//    }
//
//    private fun isFocusNotification(notification: Any?): Boolean {
//        return notification != null && mIsFocusNotification?.get(notification) == true
//    }
//
//    private fun isMessagingStyle(pipelineEntry: Any?): Boolean {
//        val notification = pipelineEntry?.let {
//            getRepresentativeEntry?.invoke(it)
//        }?.let {
//            mSbn?.get(it)?.notification
//        } ?: return false
//        return isStyle.invoke(notification, classOf<Notification.MessagingStyle>()) == true
//    }
//
//    private fun priorityMessage(pipelineEntry: Any?): Int {
//        val conversationRank = (pipelineEntry?.priority ?: 0) * 10000 + (pipelineEntry?.peopleType ?: 0)
//        val messagingStyleRank = if (isMessagingStyle(pipelineEntry)) 10000 else 0
//        return maxOf(conversationRank, messagingStyleRank)
//    }
//
//    private fun pinnedAppPriority(notification: Any?): Int {
//        if (!pinnedAppsEnabled || notification !is StatusBarNotification) return Int.MAX_VALUE
//        return pinnedAppPriorities[notification.packageName] ?: Int.MAX_VALUE
//    }
//}