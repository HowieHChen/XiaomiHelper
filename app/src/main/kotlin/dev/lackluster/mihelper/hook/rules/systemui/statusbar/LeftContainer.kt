package dev.lackluster.mihelper.hook.rules.systemui.statusbar

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.annotation.MainThread
import androidx.core.view.isGone
import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import com.highcapable.kavaref.extension.classOf
import com.highcapable.kavaref.extension.isSubclassOf
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.data.Constants.COMPOUND_ICON_REAL_SLOTS
import dev.lackluster.mihelper.data.Constants.IconSlots
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.notification_icon_area
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.status_bar_clock_margin_new
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.status_bar_view_state_tag
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiKeyguardStatusBarView
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.FlowCompat.collectFlow
import dev.lackluster.mihelper.hook.rules.systemui.compat.MutableStateFlowCompat
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.lazyGet
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.extraOf
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.factory.dp
import java.util.WeakHashMap

object LeftContainer : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private data class StatusBarLeftSnapshot(
        val leftStatusIconContainer: ViewGroup,
        val islandColliding: Boolean,
    ) {
        var proxyFlow: MutableStateFlowCompat<List<String>>? = null
    }
    private data class KeyguardLeftSnapshot(
        val leftStatusIconHost: LinearLayout,
        val leftStatusIconContainer: ViewGroup,
        val miuiIconManager: Any?,
        val coroutineDispatcher: Any?,
    ) {
        var disposableHandle: Any? = null
    }

    private var Any.leftStatusIconContainer by extraOf<ViewGroup>("KEY_LEFT_STATUS_ICON_CONTAINER")
    private var Any.leftStatusIconManager by extraOf<Any>("KEY_LEFT_STATUS_ICON_MANAGER")
    private var Any.leftStatusIconHost by extraOf<LinearLayout>("KEY_LEFT_STATUS_ICON_HOST")
    private var ViewGroup.initialized by extraOf<Boolean>("KEY_KEYGUARD_INITED")
    private var ViewGroup.islandRect by extraOf<Rect>("KEY_ISLAND_RECT")
    private var ViewGroup.islandShowing by extraOf("KEY_ISLAND_SHOWING", false)
    private var ViewGroup.needUpdateViewState by extraOf<Boolean>("KEY_STATUS_ICON_UPDATE_STATE")
    private var ViewGroup.flagLeftContainer by extraOf<Boolean>("KEY_LEFT_STATUS_ICON_CONTAINER")

    private val leftContainerMode by Preferences.SystemUI.StatusBar.IconTuner.LEFT_CONTAINER.lazyGet()

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val clzMiuiStatusIconContainer by "com.android.systemui.statusbar.views.MiuiStatusIconContainer".lazyClassOrNull()
    private val ctorMiuiStatusIconContainer by lazy {
        clzMiuiStatusIconContainer?.resolve()?.firstConstructorOrNull {
            parameters(Context::class)
            parameterCount = 1
        }?.toTyped()
    }
    private val metSetIgnoredSlots by lazy {
        clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "setIgnoredSlots"
        }?.toTyped<Unit>()
    }

    private val leftIconBlockList by lazy { MutableStateFlowCompat<List<String>>(emptyList()) }

    private val statusBarLeftContainerMap: WeakHashMap<ViewGroup, StatusBarLeftSnapshot> = WeakHashMap()
    private val keyguardLeftMap: WeakHashMap<ViewGroup, KeyguardLeftSnapshot> = WeakHashMap()

    override fun onInit() {
        updateSelfState(leftContainerMode != 0)
    }

    override fun onStart() {
        val token = captureActivation()

        val restoredKeyguardHosts = synchronized(this) {
            if (statusBarLeftContainerMap.isNotEmpty()) {
                statusBarLeftContainerMap.forEach { (statusBar, snapshot) ->
                    statusBar.leftStatusIconContainer = snapshot.leftStatusIconContainer
                    snapshot.leftStatusIconContainer.flagLeftContainer = true
                }
            }
            if (keyguardLeftMap.isNotEmpty()) {
                mainHandler.post {
                    keyguardLeftMap.forEach { (keyguardStatusBar, snapshot) ->
                        initFlows(snapshot)
                        keyguardStatusBar.leftStatusIconContainer = snapshot.leftStatusIconContainer
                        keyguardStatusBar.leftStatusIconHost = snapshot.leftStatusIconHost
                        keyguardStatusBar.leftStatusIconManager = snapshot.miuiIconManager
                    }
                }
            }
            keyguardLeftMap.values.map { it.leftStatusIconHost }
        }
        if (restoredKeyguardHosts.isNotEmpty()) {
            mainHandler.post {
                if (isCurrentActivation(token)) {
                    restoredKeyguardHosts.forEach { it.visibility = View.VISIBLE }
                }
            }
        }

        listOf(
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_COMPOUND_ICON,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_LOCATION,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_ALARM_CLOCK,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_ZEN,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_VOLUME,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_HOTSPOT,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_NET_SPEED,
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_EXT_BLOCK_LIST,
            Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION,
            Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION_VAL,
        ).forEach {
            registerStopCleanup(
                it.observe(false) {
                    checkState()
                }
            )
        }
        checkState()

        val metUpdateLayoutFrom = clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "updateLayoutFrom"
        }?.toTyped<Unit>()
        val metSetNeedLimitIcon = clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "setNeedLimitIcon"
        }?.toTyped<Unit>()
        val metGetIslandMonitor = clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "getIslandMonitor"
        }?.toTyped<Any?>()
        val metSetIslandController = clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "setIslandController"
        }?.toTyped<Unit>()
        val metSetAnimatable = clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "setAnimatable"
        }?.toTyped<Unit>()
        val metSetAnimatorController = clzMiuiStatusIconContainer?.resolve()?.firstMethodOrNull {
            name = "setAnimatorController"
        }?.toTyped<Unit>()
        val fldAnimatable = clzMiuiStatusIconContainer?.resolve()?.firstFieldOrNull {
            name = "animatable"
        }?.toTyped<Any>()
        val fldAnimatorController = clzMiuiStatusIconContainer?.resolve()?.firstFieldOrNull {
            name = "animatorController"
        }?.toTyped<Any>()
        val metInit = "com.android.systemui.statusbar.IslandMonitor".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "init"
        }?.toTyped<Unit>()
        val clzStatusBarIconControllerImpl = "com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl".toClassOrNull()
        val metAddIconGroup = clzStatusBarIconControllerImpl?.resolve()?.firstMethodOrNull {
            name = "addIconGroup"
            parameterCount = 1
        }?.toTyped<Unit>()
//        val metRemoveIconGroup = clzStatusBarIconControllerImpl?.resolve()?.firstMethodOrNull {
//            name = "removeIconGroup"
//            parameterCount = 1
//        }?.toTyped<Unit>()
        val enumValueOf = "com.android.systemui.statusbar.phone.StatusBarLocation".toClassOrNull()?.let {
            it.resolve().firstMethodOrNull {
                name = "valueOf"
                parameters(String::class)
                modifiers(Modifiers.STATIC)
            }
        }
        val enumStatusBarLocationHome = enumValueOf?.invoke("HOME")
        val enumStatusBarLocationKeyguard = enumValueOf?.invoke("KEYGUARD")

        // StatusBar
        val clzMiuiPhoneStatusBarView = "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView".toClassOrNull()
        val fldStatusBarStatusIcons = clzMiuiPhoneStatusBarView?.resolve()?.firstFieldOrNull {
            name = "mStatusBarStatusIcons"
        }?.toTyped<Any?>()
        val fldNotificationIconAreaInner = clzMiuiPhoneStatusBarView?.resolve()?.firstFieldOrNull {
            name = "mNotificationIconAreaInner"
        }?.toTyped<View>()
        val metBindStatusBarIconBlockList = "com.android.systemui.statusbar.pipeline.shared.ui.binder.HomeStatusBarIconBlockListBinder".toClassOrNull()
            ?.resolve()?.firstMethodOrNull {
                name = "bind"
                parameterCount = 4
                modifiers(Modifiers.STATIC)
            }?.toTyped<Unit>()
        $$"com.android.systemui.dagger.DaggerReferenceGlobalRootComponent$ReferenceSysUIDisplaySubcomponentImpl$SwitchingProvider".toClassOrNull()
            ?.resolve()?.firstMethodOrNull {
                name = "get"
            }
        $$$$"com.android.systemui.statusbar.pipeline.shared.ui.composable.StatusBarRootKt$$ExternalSyntheticLambda3".toClassOrNull()?.apply {
            val fldDarkIconDispatcher = resolve().firstFieldOrNull {
                type("com.android.systemui.plugins.DarkIconDispatcher")
            }?.toTyped<Any?>()
            val fldDarkIconManagerFactory = resolve().firstFieldOrNull {
                type {
                    it.name.startsWith($$"com.android.systemui.dagger.DaggerReferenceGlobalRootComponent$ReferenceSysUIDisplaySubcomponentImpl$SwitchingProvider")
                }
            }?.toTyped<Any?>()
            val fldStatusBarIconController = resolve().firstFieldOrNull {
                type("com.android.systemui.statusbar.phone.ui.StatusBarIconController")
            }?.toTyped<Any?>()
            resolve().firstMethodOrNull {
                name = "invoke"
            }?.hook {
                val ori = proceed()
                val mStatusBar = ori as? ViewGroup
                val leftStatusIcons = mStatusBar?.let { getOrPutStatusIconContainer(it, it.context, true) }
                val notificationContainer = mStatusBar?.findViewById<ViewGroup>(notification_icon_area)
                if (
                    mStatusBar == null || leftStatusIcons == null || notificationContainer == null ||
                    leftStatusIcons.parent == notificationContainer.parent
                ) {
                    return@hook result(ori)
                }
                val parent = notificationContainer.parent as? ViewGroup
                parent?.apply {
                    addView(
                        leftStatusIcons,
                        indexOfChild(notificationContainer),
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
                    )
                }

                val darkIconDispatcher = fldDarkIconDispatcher?.get(thisObject)
                val darkIconManager = fldDarkIconManagerFactory?.get(thisObject)?.let {
                    it.asResolver().firstMethodOrNull {
                        name = "create"
                        parameterCount = 3
                    }?.invoke(leftStatusIcons, enumStatusBarLocationHome, darkIconDispatcher)
                }
                metSetIgnoredSlots?.invoke(leftStatusIcons, leftIconBlockList.getValue())
                val statusBarIconController = fldStatusBarIconController?.get(thisObject) ?: return@hook result(ori)
                synchronized(this@LeftContainer) {
                    val flow = MutableStateFlowCompat(leftIconBlockList.getValue())
                    metBindStatusBarIconBlockList?.invoke(null, leftStatusIcons, darkIconManager, flow.real, statusBarIconController)
                    statusBarLeftContainerMap[mStatusBar]?.proxyFlow = flow
                }

                fldStatusBarStatusIcons?.get(mStatusBar)?.let { container ->
                    fldAnimatable?.get(container)?.let {
                        metSetAnimatable?.invoke(leftStatusIcons, it)
                    }
                    fldAnimatorController?.get(container)?.let {
                        metSetAnimatorController?.invoke(leftStatusIcons, it)
                    }
                }

                fldNotificationIconAreaInner?.get(mStatusBar)?.visibility?.let {
                    leftStatusIcons.visibility = it
                }
                result(ori)
            }
        }
        $$$$"com.android.systemui.statusbar.pipeline.shared.ui.composable.StatusBarRootKt$$ExternalSyntheticLambda4".toClassOrNull()?.apply {
          resolve().firstMethodOrNull {
              name = "invoke"
          }?.hook {
              val ori = proceed()
              val statusBarView = getArg(0) as? ViewGroup
              if (statusBarView != null) {
                  synchronized(this@LeftContainer) {
                      statusBarLeftContainerMap.remove(statusBarView)
                      statusBarView.leftStatusIconContainer = null
                  }
              }
              result(ori)
          }
        }
        "com.android.systemui.statusbar.pipeline.shared.ui.binder.HomeStatusBarViewBinderInjector".toClassOrNull()?.apply {
            val fldStatusBar = resolve().firstFieldOrNull {
                name = "mStatusBar"
            }?.toTyped<ViewGroup>()
            val metAnimateShow = resolve().firstMethodOrNull {
                name = "animateShow"
                parameters(View::class, Boolean::class)
            }?.toTyped<Unit>()
            val metAnimateHide = resolve().firstMethodOrNull {
                name = "animateHide"
                parameters(View::class, Boolean::class)
            }?.toTyped<Unit>()
            val metCancelAnimate = resolve().firstMethodOrNull {
                name = "cancelAnimate"
                parameters(View::class)
            }?.toTyped<Unit>()
            resolve().firstMethodOrNull {
                name = "showNotificationIconArea"
            }?.hook {
                val ori = proceed()
                fldStatusBar?.get(thisObject)?.let {
                    getOrPutStatusIconContainer(it, it.context, true)
                }?.let { container ->
                    metAnimateShow?.invoke(thisObject, container, getArg(0))
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "hideNotificationIconArea"
            }?.hook {
                val ori = proceed()
                fldStatusBar?.get(thisObject)?.let {
                    getOrPutStatusIconContainer(it, it.context, true)
                }?.let { container ->
                    metAnimateHide?.invoke(thisObject, container, getArg(0))
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onUnbind"
            }?.hook {
                val ori = proceed()
                fldStatusBar?.get(thisObject)?.let {
                    getOrPutStatusIconContainer(it, it.context, true)
                }?.let { container ->
                    metCancelAnimate?.invoke(thisObject, container)
                }
                result(ori)
            }
        }
        "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "onAttachedToWindow"
            }?.hook {
                val ori = proceed()
                val view = thisObject as? ViewGroup
                val leftStatusIcons = view?.let {
                    getOrPutStatusIconContainer(it, it.context, true)
                }
                if (leftStatusIcons != null) {
                    metUpdateLayoutFrom?.invoke(leftStatusIcons, 0)
                    metSetNeedLimitIcon?.invoke(leftStatusIcons, true)
                }
                result(ori)
            }
        }
        $$"com.android.systemui.statusbar.StatusBarIslandControllerImpl$IslandStateHandler".toClassOrNull()?.apply {
            val fldIslandRect = resolve().firstFieldOrNull {
                name = "islandRect"
            }?.toTyped<Rect>()
            val fldIslandShowing = resolve().firstFieldOrNull {
                name = "islandShowing"
            }?.toTyped<Boolean>()
            resolve().firstMethodOrNull {
                name = "islandUpdate"
            }?.hook {
                val ori = proceed()
                val islandRect = fldIslandRect?.get(thisObject)
                val islandShowing = fldIslandShowing?.get(thisObject) ?: false
                if (islandRect != null) {
                    synchronized(this@LeftContainer) {
                        if (!isCurrentActivation(token)) return@hook result(ori)
                        statusBarLeftContainerMap.values.forEach {
                            if (!it.islandColliding) return@forEach
                            it.leftStatusIconContainer.apply {
                                if (this.isAttachedToWindow) {
                                    this.islandRect = islandRect
                                    this.islandShowing = islandShowing
                                    this.requestLayout()
                                }
                            }
                        }
                    }
                }
                result(ori)
            }
        }
        clzMiuiStatusIconContainer?.apply {
            val clzStatusIconDisplayable = "com.android.systemui.statusbar.StatusIconDisplayable".toClassOrNull()
            val metIsIconVisible = clzStatusIconDisplayable?.resolve()?.firstMethodOrNull {
                name = "isIconVisible"
            }?.toTyped<Boolean>()
            val metGetRemoveFlag = clzStatusIconDisplayable?.resolve()?.firstMethodOrNull {
                name = "getRemoveFlag"
            }?.toTyped<Boolean>()
            val clzNewStatusIconState = "com.android.systemui.statusbar.views.NewStatusIconState".toClassOrNull()
            val fldLayoutTranslationX = clzNewStatusIconState?.resolve()?.firstFieldOrNull {
                name = "layoutTranslationX"
            }?.toTyped<Float>()
            val fldVisibleState = clzNewStatusIconState?.resolve()?.firstFieldOrNull {
                name = "visibleState"
            }?.toTyped<Int>()
            val fldInIslandState = clzNewStatusIconState?.resolve()?.firstFieldOrNull {
                name = "inIslandState"
            }?.toTyped<Int>()
            val fldBeforeInIslandState = clzNewStatusIconState?.resolve()?.firstFieldOrNull {
                name = "beforeInIslandState"
            }?.toTyped<Int>()
            val fldIslandChanged = clzNewStatusIconState?.resolve()?.firstFieldOrNull {
                name = "islandChanged"
            }?.toTyped<Boolean>()
            resolve().firstMethodOrNull {
                name { it.startsWith("enableAnimation") }
            }?.hook {
                val ori = proceed()
                val container = thisObject as? ViewGroup
                if (container?.flagLeftContainer == true && container.needUpdateViewState == true) {
                    container.needUpdateViewState = false
                    val islandRect = container.islandRect ?: return@hook result(ori)
                    val islandShowing = container.islandShowing ?: false
                    val containerLoc = IntArray(2)
                    container.getLocationOnScreen(containerLoc)
                    val islandPadding = 2.dp(container.context)
                    for (i in (container.childCount - 1) downTo 0) {
                        val iconView = container.getChildAt(i)
                        val viewState = iconView.getTag(status_bar_view_state_tag) ?: continue
                        val isVisible = metIsIconVisible?.invoke(iconView) ?: false
                        val removeFlag = metGetRemoveFlag?.invoke(iconView) ?: false

                        if (iconView.isGone || !isVisible || removeFlag) {
                            continue
                        }

                        val layoutTx = fldLayoutTranslationX?.get(viewState) ?: 0.0f
                        val iconLeftAbsolute = containerLoc[0] + layoutTx
                        val iconRightAbsolute = iconLeftAbsolute + iconView.width
                        val isColliding = islandShowing && !islandRect.isEmpty &&
                                iconRightAbsolute > (islandRect.left - islandPadding) &&
                                iconLeftAbsolute < (islandRect.right + islandPadding)
                        val originallyVisible = fldVisibleState?.get(viewState) != 2
                        val wasOccluded = fldBeforeInIslandState?.get(viewState) == 10
                        val occluded = originallyVisible && isColliding
                        if (occluded) {
                            fldVisibleState?.set(viewState, 2) // 2 = 隐藏
                            fldInIslandState?.set(viewState, 10) // 10 = 在岛下方
                        }
                        if (originallyVisible && wasOccluded != occluded) {
                            fldIslandChanged?.set(viewState, true)
                        }
                    }
                }
                result(ori)
            }
            resolve().firstMethodOrNull {
                name = "onLayout"
            }?.hook {
                val container = thisObject as? ViewGroup
                try {
                    if (container?.flagLeftContainer == true) {
                        container.needUpdateViewState = true
                    }
                    proceed()
                } finally {
                    if (container?.flagLeftContainer == true) {
                        container.needUpdateViewState = false
                    }
                }
                result(null)
            }
        }

        // Lockscreen
        if (leftContainerMode != 2) return
        val fldLeftFrame = clzMiuiKeyguardStatusBarView?.resolve()?.firstFieldOrNull {
            name = "mLeftFrame"
            type { it isSubclassOf classOf<View>() }
        }?.toTyped<View>()
        "com.android.systemui.statusbar.phone.KeyguardStatusBarViewController".toClassOrNull()?.apply {
            val fldView = resolve().firstFieldOrNull {
                name = "mView"
                superclass()
            }?.toTyped<ViewGroup>()
            val fldCoroutineDispatcher = resolve().firstFieldOrNull {
                name = "mCoroutineDispatcher"
            }?.toTyped<Any?>()
            val fldLightLockScreenWallpaper = clzMiuiKeyguardStatusBarView?.resolve()?.firstFieldOrNull {
                name = "mLightLockScreenWallpaper"
            }?.toTyped<Boolean>()
            val fldDep = clzMiuiKeyguardStatusBarView?.resolve()?.firstFieldOrNull {
                name = "mDep"
            }?.toTyped<Any>()
            val clzKeyguardStatusBarViewControllerInject = "com.android.systemui.statusbar.phone.KeyguardStatusBarViewControllerInject".toClassOrNull()
            val fldIconDispatcher = clzKeyguardStatusBarViewControllerInject?.resolve()?.firstFieldOrNull {
                name = "iconDispatcher"
            }?.toTyped<Any>()
            val fldIslandController = clzKeyguardStatusBarViewControllerInject?.resolve()?.firstFieldOrNull {
                name = "islandController"
            }?.toTyped<Any>()
            val metGetLightModeIconColorSingleTone = "com.android.systemui.plugins.DarkIconDispatcher".toClassOrNull()
                ?.resolve()?.firstMethodOrNull {
                    name = "getLightModeIconColorSingleTone"
                }?.toTyped<Int>()
            val fldIconManagerFactory = clzMiuiKeyguardStatusBarView?.resolve()?.firstFieldOrNull {
                name = "mIconManagerFactory"
            }?.toTyped<Any>()
            val metCreateMiuiIconManager = $$"com.android.systemui.statusbar.phone.ui.TintedIconManager$Factory".toClassOrNull()
                ?.resolve()?.firstMethodOrNull {
                    name = "createMiuiIconManager"
                    parameterCount = 4
                }?.toTyped<Any>()
            val fldIconController = clzMiuiKeyguardStatusBarView?.resolve()?.firstFieldOrNull {
                name = "mIconController"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "onViewAttached"
            }?.hook {
                val ori = proceed()
                val miuiKeyguardStatusBarView = fldView?.get(thisObject) ?: return@hook result(ori)

                synchronized(this@LeftContainer) {
                    if (!isCurrentActivation(token) ||
                        keyguardLeftMap.containsKey(miuiKeyguardStatusBarView)
                    ) {
                        return@hook result(ori)
                    }
                }

                val leftStatusIcons = getOrPutStatusIconContainer(miuiKeyguardStatusBarView, miuiKeyguardStatusBarView.context, false) ?: return@hook result(ori)
                val leftFrame = fldLeftFrame?.get(miuiKeyguardStatusBarView)
                val parent = leftFrame?.parent as? ViewGroup
                val leftStatusIconHost = miuiKeyguardStatusBarView.leftStatusIconHost ?: LinearLayout(miuiKeyguardStatusBarView.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_INHERIT
                    val params = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    layoutParams = params
                }.also {
                    miuiKeyguardStatusBarView.leftStatusIconHost = it
                }
                if (parent != null && parent != leftStatusIconHost) {
                    val lp = ViewGroup.MarginLayoutParams(
                        ViewGroup.MarginLayoutParams.WRAP_CONTENT,
                        ViewGroup.MarginLayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = status_bar_clock_margin_new.takeIf { it > 0 }?.let {
                            parent.resources.getDimensionPixelSize(status_bar_clock_margin_new)
                        } ?: 3.dp(parent.context)
                    }
                    parent.apply {
                        removeView(leftFrame)
                        leftStatusIconHost.addView(leftFrame)
                        leftStatusIconHost.addView(leftStatusIcons, lp)
                        addView(leftStatusIconHost, 0)
                    }
                }
                // The appended icons can be visible even when mLeftFrame is hidden.
                leftStatusIconHost.visibility = View.VISIBLE
                val mLightLockScreenWallpaper = fldLightLockScreenWallpaper?.get(miuiKeyguardStatusBarView) ?: false
                val mDep = fldDep?.get(miuiKeyguardStatusBarView)
                val lightModeIconColorSingleTone = fldIconDispatcher?.get(mDep)?.let { iconDispatcher ->
                    metGetLightModeIconColorSingleTone?.invoke(iconDispatcher)
                }
                val createMiuiIconManager = fldIconManagerFactory?.get(miuiKeyguardStatusBarView)?.let { iconFactory ->
                    metCreateMiuiIconManager?.invoke(
                        iconFactory,
                        leftStatusIcons,
                        enumStatusBarLocationKeyguard,
                        mLightLockScreenWallpaper,
                        lightModeIconColorSingleTone
                    )
                }
                val statusBarIconController = fldIconController?.get(miuiKeyguardStatusBarView)
                if (createMiuiIconManager == null || statusBarIconController == null) {
                    return@hook result(ori)
                }

                synchronized(this@LeftContainer) {
                    if (!isCurrentActivation(token) ||
                        keyguardLeftMap.containsKey(miuiKeyguardStatusBarView)
                    ) {
                        return@hook result(ori)
                    }

                    metSetIgnoredSlots?.invoke(leftStatusIcons, leftIconBlockList.getValue())
                    metAddIconGroup?.invoke(statusBarIconController, createMiuiIconManager)
                    miuiKeyguardStatusBarView.leftStatusIconManager = createMiuiIconManager

                    val snapshot = KeyguardLeftSnapshot(
                        leftStatusIconHost = leftStatusIconHost,
                        leftStatusIconContainer = leftStatusIcons,
                        miuiIconManager = createMiuiIconManager,
                        coroutineDispatcher = fldCoroutineDispatcher?.get(thisObject),
                    )
                    keyguardLeftMap[miuiKeyguardStatusBarView] = snapshot
                    initFlows(snapshot)
                }

                metUpdateLayoutFrom?.invoke(leftStatusIcons, 1)
                val islandController = mDep?.let { fldIslandController?.get(it) }
                val islandMonitor = metGetIslandMonitor?.invoke(leftStatusIcons)
                if (islandMonitor != null) {
                    metInit?.invoke(islandMonitor)
                } else {
                    metSetIslandController?.invoke(
                        leftStatusIcons,
                        islandController,
                        1
                    )
                }
                result(ori)
            }
        }
        clzMiuiKeyguardStatusBarView?.apply {
            val fldInit = resolve().optional(true).firstFieldOrNull {
                name = "mInit"
            }?.toTyped<Boolean>()
            val fldStatusIconContainer = resolve().optional(true).firstFieldOrNull {
                name = "mStatusIconContainer"
                superclass()
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "initCallback"
            }?.hook {
                val ori = proceed()
                val view = thisObject as? ViewGroup
                if (view != null && view.initialized != true && fldInit?.get(thisObject) == true) {
                    val leftStatusIconContainer = getOrPutStatusIconContainer(view, view.context, false) ?: return@hook result(ori)
                    metSetNeedLimitIcon?.invoke(leftStatusIconContainer, true)
                    fldStatusIconContainer?.get(thisObject)?.let { container ->
                        fldAnimatable?.get(container)?.let {
                            metSetAnimatable?.invoke(leftStatusIconContainer, it)
                        }
                        fldAnimatorController?.get(container)?.let {
                            metSetAnimatorController?.invoke(leftStatusIconContainer, it)
                        }
                    }
                    view.initialized = true
                }
                result(ori)
            }
            val fldTintedIconManager = resolve().firstFieldOrNull {
                name = "mTintedIconManager"
                superclass()
            }?.toTyped<Any>()
            val clzMiuiLightDarkIconManager = "com.android.systemui.statusbar.phone.MiuiLightDarkIconManager".toClassOrNull()
            val metSetLight = clzMiuiLightDarkIconManager?.resolve()?.firstMethodOrNull {
                name = "setLight"
                parameters(Int::class, Boolean::class, Boolean::class)
            }?.toTyped<Unit>()
            val fldColor = clzMiuiLightDarkIconManager?.resolve()?.firstFieldOrNull {
                name = "mColor"
                type(Int::class)
            }?.toTyped<Int>()
            val fldLight = clzMiuiLightDarkIconManager?.resolve()?.firstFieldOrNull {
                name = "mLight"
                type(Boolean::class)
            }?.toTyped<Boolean>()
            resolve().firstMethodOrNull {
                name = "updateIconsAndTextColors"
            }?.hook {
                val ori = proceed()
                val view = thisObject as? View
                val leftStatusIconManager = view?.leftStatusIconManager
                val mTintedIconManager = fldTintedIconManager?.get(thisObject)
                val mColor = mTintedIconManager?.let { fldColor?.get(it) }
                val mLight = mTintedIconManager?.let { fldLight?.get(it) }
                if (leftStatusIconManager != null && mColor != null && mLight != null) {
                    metSetLight?.invoke(leftStatusIconManager, mColor, mLight, false)
                }
                result(ori)
            }
//            val fldKeyguardIconController = resolve().firstFieldOrNull {
//                name = "mIconController"
//            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "onDetachedFromWindow"
            }?.hook {
                val ori = proceed()
//                val view = thisObject as? ViewGroup ?: return@hook result(ori)
//
//                val snapshot = synchronized(this@LeftContainer) {
//                    if (!isCurrentActivation(token)) return@hook result(ori)
//                    keyguardLeftMap.remove(view)
//                }
//
//                FlowCompat.dispose(snapshot?.disposableHandle)
//
//                val leftManager = snapshot?.miuiIconManager ?: view.leftStatusIconManager
//                val iconController = fldKeyguardIconController?.get(view)
//                if (iconController != null && leftManager != null) {
//                    metRemoveIconGroup?.invoke(iconController, leftManager)
//                }
//                view.leftStatusIconManager = null
                d { "MiuiKeyguardStatusBArView.onDetachedFromWindow" }
                result(ori)
            }
        }
    }

    override fun onStop() {
        synchronized(this) {
            statusBarLeftContainerMap.keys.forEach {
                it.leftStatusIconContainer = null
            }
            statusBarLeftContainerMap.clear()
            keyguardLeftMap.mapNotNull {
                it.key?.apply {
                    leftStatusIconContainer = null
                    leftStatusIconHost = null
                    leftStatusIconManager = null
                }
                it.value.disposableHandle
            }.let { list ->
                mainHandler.post {
                    list.forEach {
                        FlowCompat.dispose(it)
                    }
                }
            }
            keyguardLeftMap.clear()
        }
    }

    override fun onSaveReloadState(): Any {
        return synchronized(this) {
            HashMap<String, List<*>>().apply {
                put(
                    KEY_CONTAINER_MAP,
                    statusBarLeftContainerMap.map {
                        HashMap<String, Any?>().apply {
                            put(KEY_STATUS_BAR_VIEW, it.key)
                            put(KEY_STATUS_ICON_CONTAINER, it.value.leftStatusIconContainer)
                            put(KEY_ISLAND_COLLIDING, it.value.islandColliding)
                            put(KEY_PROXY_FLOW, it.value.proxyFlow?.real)
                        }
                    }.toMutableList()
                )
                put(
                    KEY_KEYGUARD_MAP,
                    keyguardLeftMap.map {
                        HashMap<String, Any?>().apply {
                            put(KEY_KEY_GUARD_STATUS_BAR_VIEW, it.key)
                            put(KEY_LEFT_STATUS_ICON_HOST, it.value.leftStatusIconHost)
                            put(KEY_LEFT_STATUS_ICON_CONTAINER, it.value.leftStatusIconContainer)
                            put(KEY_MIUI_ICON_MANAGER, it.value.miuiIconManager)
                            put(KEY_COROUTINE_DISPATCHER, it.value.coroutineDispatcher)
                        }
                    }.toMutableList()
                )
            }
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        if (state !is HashMap<*, *>) return
        val containerList = (state[KEY_CONTAINER_MAP] as? List<*>)?.filterIsInstance<HashMap<*, *>>()
        containerList?.forEach {
            val statusBarView = it[KEY_STATUS_BAR_VIEW] as? ViewGroup
            val statusIconContainer = it[KEY_STATUS_ICON_CONTAINER] as? ViewGroup
            val islandColliding = it[KEY_ISLAND_COLLIDING] as? Boolean
            val proxyFlow = it[KEY_PROXY_FLOW]?.let { it1 -> MutableStateFlowCompat<List<String>>().of(it1) }
            it.clear()
            if (statusBarView != null && statusIconContainer != null && islandColliding != null) {
                synchronized(this) {
                    statusBarLeftContainerMap[statusBarView] = StatusBarLeftSnapshot(
                        leftStatusIconContainer = statusIconContainer,
                        islandColliding = islandColliding,
                    ).apply { this.proxyFlow = proxyFlow }
                }
            }
        }
        (state[KEY_CONTAINER_MAP] as? MutableList<*>)?.clear()
        val keyguardList = (state[KEY_KEYGUARD_MAP] as? List<*>)?.filterIsInstance<HashMap<*, *>>()
        keyguardList?.forEach {
            val statusBarView = it[KEY_KEY_GUARD_STATUS_BAR_VIEW] as? ViewGroup
            val host = it[KEY_LEFT_STATUS_ICON_HOST] as? LinearLayout
            val container = it[KEY_LEFT_STATUS_ICON_CONTAINER] as? ViewGroup
            val iconManager = it[KEY_MIUI_ICON_MANAGER]
            val dispatcher = it[KEY_COROUTINE_DISPATCHER]
            it.clear()
            if (statusBarView != null && host != null && container != null && iconManager != null && dispatcher != null) {
                val snapshot = KeyguardLeftSnapshot(
                    leftStatusIconHost = host,
                    leftStatusIconContainer = container,
                    miuiIconManager = iconManager,
                    coroutineDispatcher = dispatcher
                )
                synchronized(this) {
                    keyguardLeftMap[statusBarView] = snapshot
                }
            }
        }
        (state[KEY_KEYGUARD_MAP] as? MutableList<*>)?.clear()
        state.clear()
    }

    private fun getOrPutStatusIconContainer(statusBar: ViewGroup, context: Context, remember: Boolean): ViewGroup? {
        statusBar.leftStatusIconContainer?.let {
            return it
        }
        val container = ctorMiuiStatusIconContainer?.newInstance(context) as? LinearLayout
        if (container != null) {
            container.flagLeftContainer = true
            statusBar.leftStatusIconContainer = container
            if (remember) {
                synchronized(this@LeftContainer) {
                    statusBarLeftContainerMap[statusBar] = StatusBarLeftSnapshot(
                        leftStatusIconContainer = container,
                        islandColliding = true,
                    )
                }
            }
        }
        return container
    }

    @MainThread
    private fun initFlows(snapshot: KeyguardLeftSnapshot) {
        snapshot.disposableHandle?.let {
            FlowCompat.dispose(it)
        }
        snapshot.disposableHandle = null
        val leftStatusIcons = snapshot.leftStatusIconContainer
        leftStatusIcons.collectFlow(
            leftIconBlockList,
            snapshot.coroutineDispatcher
        ) {
            metSetIgnoredSlots?.invoke(leftStatusIcons, it)
        }.let {
            snapshot.disposableHandle = it
        }
    }

    private fun checkState() {
        val leftBlockList = when (Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION.get()) {
            1 -> Constants.STATUS_BAR_ICONS_SWAP
            2 -> {
                Preferences.SystemUI.StatusBar.IconTuner.ICON_POSITION_VAL.get().mapNotNull { str ->
                    str.split(":").takeIf { it.size == 2 }
                }.sortedBy {
                    it[0].toInt()
                }.map {
                    it[1]
                }.takeIf {
                    it.isNotEmpty()
                } ?: Constants.STATUS_BAR_ICONS_DEFAULT
            }
            else -> Constants.STATUS_BAR_ICONS_DEFAULT
        }.let { array ->
            val slotsList = array.toMutableList()
            if (!slotsList.contains(IconSlots.COMPOUND_ICON_STUB)) {
                slotsList.add(
                    slotsList.indexOf(IconSlots.ZEN),
                    IconSlots.COMPOUND_ICON_STUB
                )
            }
            if (!slotsList.contains(IconSlots.STACKED_MOBILE_ICON)) {
                slotsList.addAll(
                    slotsList.indexOf(IconSlots.MOBILE),
                    listOf(
                        IconSlots.STACKED_MOBILE_TYPE,
                        IconSlots.STACKED_MOBILE_ICON,
                        IconSlots.SINGLE_MOBILE_SIM1,
                        IconSlots.SINGLE_MOBILE_SIM2,
                    )
                )
            }
            if (!slotsList.contains(IconSlots.CUSTOM_WIFI_SIGNAL)) {
                val wifiIndex = slotsList.indexOf(IconSlots.WIFI)
                if (wifiIndex >= 0) {
                    slotsList.add(wifiIndex + 1, IconSlots.CUSTOM_WIFI_SIGNAL)
                }
            }
            slotsList.addAll(
                slotsList.indexOf(IconSlots.COMPOUND_ICON_STUB),
                COMPOUND_ICON_REAL_SLOTS
            )
            slotsList.remove(IconSlots.COMPOUND_ICON_STUB)
            if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_COMPOUND_ICON.get()) slotsList.removeAll(COMPOUND_ICON_REAL_SLOTS)
            if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_LOCATION.get()) slotsList.remove(IconSlots.LOCATION)
            if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_ALARM_CLOCK.get()) slotsList.remove(IconSlots.ALARM_CLOCK)
            if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_ZEN.get()) slotsList.remove(IconSlots.ZEN)
            if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_VOLUME.get()) slotsList.remove(IconSlots.VOLUME)
            if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_HOTSPOT.get()) slotsList.remove(IconSlots.HOTSPOT)
            if (Preferences.SystemUI.StatusBar.IconTuner.LEFT_NET_SPEED.get()) slotsList.remove(IconSlots.NETWORK_SPEED)
            Preferences.SystemUI.StatusBar.IconTuner.LEFT_EXT_BLOCK_LIST.get().split(',', ' ', '，').forEach {
                if (!slotsList.contains(it)) {
                    slotsList.add(it)
                }
            }
            slotsList.toList()
        }
        leftIconBlockList.setValue(leftBlockList)
        mainHandler.post {
            val blockList = leftIconBlockList.getValue()
            synchronized(this@LeftContainer) {
                statusBarLeftContainerMap.values.forEach { snapshot ->
                    snapshot.proxyFlow?.setValue(blockList)
                    metSetIgnoredSlots?.invoke(snapshot.leftStatusIconContainer, blockList)
                }
            }
        }
    }

    private const val KEY_CONTAINER_MAP = "KEY_CONTAINER_MAP"
    private const val KEY_STATUS_BAR_VIEW = "KEY_STATUS_BAR_VIEW"
    private const val KEY_STATUS_ICON_CONTAINER = "KEY_STATUS_ICON_CONTAINER"
    private const val KEY_ISLAND_COLLIDING = "KEY_ISLAND_COLLIDING"
    private const val KEY_PROXY_FLOW = "KEY_PROXY_FLOW"

    private const val KEY_KEYGUARD_MAP = "KEY_KEYGUARD_MAP"
    private const val KEY_KEY_GUARD_STATUS_BAR_VIEW = "KEY_KEY_GUARD_STATUS_BAR_VIEW"
    private const val KEY_COROUTINE_DISPATCHER = "KEY_COROUTINE_DISPATCHER"
    private const val KEY_LEFT_STATUS_ICON_HOST = "KEY_LEFT_STATUS_ICON_HOST"
    private const val KEY_LEFT_STATUS_ICON_CONTAINER = "KEY_LEFT_STATUS_ICON_CONTAINER"
    private const val KEY_MIUI_ICON_MANAGER = "KEY_MIUI_ICON_MANAGER"
}
