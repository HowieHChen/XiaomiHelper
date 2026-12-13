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
//import android.content.Context
//import android.graphics.Color
//import android.graphics.drawable.Drawable
//import android.view.Gravity
//import android.view.View
//import android.view.ViewGroup
//import android.widget.FrameLayout
//import android.widget.ImageView
//import androidx.appcompat.content.res.AppCompatResources
//import androidx.core.graphics.drawable.toDrawable
//import androidx.core.view.updatePadding
//import com.highcapable.kavaref.KavaRef.Companion.resolve
//import dev.lackluster.mihelper.BuildConfig
//import dev.lackluster.mihelper.R
//import dev.lackluster.mihelper.data.preference.Preferences
//import dev.lackluster.mihelper.hook.base.BaseHooker
//import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
//import dev.lackluster.mihelper.hook.utils.toTyped
//import dev.lackluster.mihelper.utils.factory.dp
//
//object MiuiXExpandButton : BaseHooker() {
//    override val supportsHotReload: Boolean = true
//    override val supportsRuntimeToggle: Boolean = true
//
//    private var expandButtonSizePx: Int? = null
//    private var expandDrawable: Drawable? = null
//    private var shrinkDrawable: Drawable? = null
//
//    private val pillDrawable by lazy {
//        Color.TRANSPARENT.toDrawable()
//    }
//
//    override fun onInit() {
//        updateSelfState(Preferences.SystemUI.NotifCenter.MIUIX_EXPAND_BUTTON.get())
//    }
//
//    override fun onStart() {
//        "com.android.internal.widget.NotificationExpandButton".toClassOrNull()?.apply {
//            val mIconView = resolve().firstFieldOrNull {
//                name = "mIconView"
//            }?.toTyped<ImageView>()
//            val mPillDrawable = resolve().firstFieldOrNull {
//                name = "mPillDrawable"
//            }?.toTyped<Drawable>()
//            val mExpanded = resolve().firstFieldOrNull {
//                name = "mExpanded"
//            }?.toTyped<Boolean>()
//            resolve().firstMethodOrNull {
//                name = "onFinishInflate"
//            }?.hook {
//                val ori = proceed()
//                val iconView = mIconView?.get(thisObject)
//                if (iconView != null) {
//                    mPillDrawable?.set(thisObject, pillDrawable)
//                    (iconView.parent as? ViewGroup)?.background = null
//                    iconView.setPadding(0, 0, 0, 0)
//                    if (expandButtonSizePx == null || expandDrawable == null || shrinkDrawable == null) {
//                        val context = iconView.context.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_IGNORE_SECURITY)
//                        expandDrawable = AppCompatResources.getDrawable(context, R.drawable.miuix_notification_btn_expand)
//                        shrinkDrawable = AppCompatResources.getDrawable(context, R.drawable.miuix_notification_btn_shrink)
//                        expandButtonSizePx = context.resources.getDimensionPixelSize(R.dimen.miuix_btn_size)
//                    }
//                    expandButtonSizePx?.let {
//                        iconView.layoutParams = iconView.layoutParams.apply {
//                            width = it
//                            height = it
//                        }
//                    }
//                    (thisObject as? View)?.apply {
//                        val verticalPadding = 11.dp(context)
//                        updatePadding(
//                            top = verticalPadding,
//                            bottom = verticalPadding
//                        )
//                    }
//                }
//                result(ori)
//            }
//            resolve().firstMethodOrNull {
//                name = "updateExpandedState"
//            }?.hook {
//                val ori = proceed()
//                val expanded = mExpanded?.get(thisObject)
//                val iconView = mIconView?.get(thisObject)
//                if (expanded != null && iconView != null && shrinkDrawable != null && expandDrawable != null) {
//                    iconView.setImageDrawable(if (expanded) shrinkDrawable else expandDrawable)
//                }
//                result(ori)
//            }
//        }
//
//        val showGoogleStyle = "com.miui.systemui.notification.NotificationSettingsHelper"
//            .toClassOrNull()?.resolve()?.firstMethodOrNull {
//                name = "showGoogleStyle"
//                parameterCount = 0
//            }?.toTyped<Boolean>() ?: return
//        hookContractedLayout { showGoogleStyle.invoke(null) == true }
//        hookGroupHeader { showGoogleStyle.invoke(null) == true }
//    }
//
//    private fun hookContractedLayout(showGoogleStyle: () -> Boolean) {
//        val contractedChild = "com.android.systemui.statusbar.notification.row.NotificationContentView"
//            .toClassOrNull()?.resolve()?.firstFieldOrNull {
//                name = "mContractedChild"
//            }?.toTyped<View>() ?: return
//        "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow"
//            .toClassOrNull()?.resolve()?.apply {
//                val privateLayout = firstFieldOrNull {
//                    name = "mPrivateLayout"
//                }?.toTyped<Any>() ?: return@apply
//                firstMethodOrNull {
//                    name = "onNotificationUpdated"
//                    parameterCount = 0
//                }?.hook {
//                    val original = proceed()
//                    if (showGoogleStyle()) {
//                        contractedChild.get(privateLayout.get(thisObject))?.let(::layoutContractedButton)
//                    }
//                    result(original)
//                }
//            }
//    }
//
//    private fun hookGroupHeader(showGoogleStyle: () -> Boolean) {
//        val centerTopLine = "android.view.NotificationHeaderView".toClassOrNull()
//            ?.resolve()?.firstMethodOrNull {
//                name = "centerTopLine"
//                parameters(Boolean::class)
//            }?.toTyped<Unit>() ?: return
//        "com.android.systemui.statusbar.notification.stack.NotificationChildrenContainer"
//            .toClassOrNull()?.resolve()?.optional(true)?.method {
//                name { it == "setGroupHeader" || it == "setLowPriorityGroupHeader" }
//                parameters("android.view.NotificationHeaderView", "android.view.View\$OnClickListener")
//            }?.hookAll {
//                val original = proceed()
//                val header = getArg(0) as? View
//                // The framework centers both the title and the button within the group header.
//                if (header != null && showGoogleStyle()) centerTopLine.invoke(header, true)
//                result(original)
//            }
//    }
//
//    private fun layoutContractedButton(root: View) {
//        val row = root.findFrameworkView("notification_headerless_view_row") as? FrameLayout ?: return
//        val touchContainer = row.findFrameworkView("expand_button_touch_container") as? FrameLayout ?: return
//        val button = touchContainer.findFrameworkView("expand_button") ?: return
//        val pill = button.findFrameworkView("expand_button_pill") ?: return
//        val iconWidth = pill.findFrameworkView("expand_button_icon")?.layoutParams?.width ?: return
//        if (button.visibility != View.VISIBLE || iconWidth <= 0 || iconWidth != expandButtonSizePx) return
//        val topLine = row.findFrameworkView("notification_top_line") ?: return
//        val mainColumn = row.findFrameworkView("notification_main_column") ?: return
//        val buttonParams = button.layoutParams as? FrameLayout.LayoutParams ?: return
//        val gravity = Gravity.END or Gravity.CENTER_VERTICAL
//        if (buttonParams.height != ViewGroup.LayoutParams.MATCH_PARENT || buttonParams.gravity != gravity) {
//            buttonParams.height = ViewGroup.LayoutParams.MATCH_PARENT
//            buttonParams.gravity = gravity
//            button.layoutParams = buttonParams
//        }
//
//        // RemoteViews budgets space for the stock expander and only reserves it on the first line.
//        val pillWidth = maxOf(pill.minimumWidth, iconWidth + pill.paddingStart + pill.paddingEnd)
//        val buttonWidth = pillWidth + button.paddingStart + button.paddingEnd
//        val rightIcon = row.findFrameworkView("right_icon")
//        val rightIconParams = rightIcon?.layoutParams as? ViewGroup.MarginLayoutParams
//        val occupiedEnd = if (rightIcon != null && rightIcon.visibility == View.VISIBLE && rightIconParams != null) {
//            rightIcon.reserveEndSpace(buttonWidth)
//            rightIconParams.marginEnd + maxOf(rightIconParams.width, rightIcon.measuredWidth) + rightIconParams.marginStart
//        } else {
//            buttonWidth
//        }
//        val stockTopLineMargin = (topLine.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd ?: 0
//        val contentMargin = maxOf(occupiedEnd, stockTopLineMargin)
//        topLine.reserveEndSpace(contentMargin)
//        mainColumn.reserveEndSpace(contentMargin)
//    }
//
//    @SuppressLint("DiscouragedApi")
//    private fun View.findFrameworkView(name: String): View? {
//        val id = resources.getIdentifier(name, "id", "android")
//        return if (id != 0) findViewById(id) else null
//    }
//
//    private fun View.reserveEndSpace(width: Int) {
//        val params = layoutParams as? ViewGroup.MarginLayoutParams ?: return
//        if (params.marginEnd >= width) return
//        params.marginEnd = width
//        layoutParams = params
//    }
//}
