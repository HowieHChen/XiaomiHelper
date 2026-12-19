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
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.updateMargins
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import com.highcapable.kavaref.extension.classOf
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.MediaControl.Shared
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiIslandMediaViewBinderImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiMediaNotificationControllerImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiMediaViewControllerImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getMediaViewHolderField
import dev.lackluster.mihelper.hook.rules.systemui.media.view.CometSeekBar
import dev.lackluster.mihelper.hook.rules.systemui.media.view.SquigglySeekBar
import dev.lackluster.mihelper.hook.rules.systemui.media.view.ThumbStyle
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.factory.dp
import dev.lackluster.mihelper.utils.factory.dpFloat
import dev.lackluster.mihelper.utils.factory.isSystemInDarkMode
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

internal object CustomProgressBar : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private class SeekBarBinding(
        original: SeekBar,
        replacement: SeekBar,
        parent: ViewGroup,
        layoutParams: ViewGroup.LayoutParams,
        val index: Int,
        val isDynamicIsland: Boolean,
    ) {
        val original = WeakReference(original)
        val replacement = WeakReference(replacement)
        val parent = WeakReference(parent)
        val originalLayoutParams = WeakReference(layoutParams)
        private val topMargin = (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin
        private val bottomMargin = (layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin
        var renderedOnReplacement = false
        var appliedRenderState = false
        var isBound = false

        fun restoreMargins(layoutParams: ViewGroup.LayoutParams) {
            val margins = layoutParams as? ViewGroup.MarginLayoutParams ?: return
            margins.updateMargins(top = topMargin ?: margins.topMargin, bottom = bottomMargin ?: margins.bottomMargin)
        }
    }

    private val seekBarBindings = Collections.synchronizedMap(WeakHashMap<Any, SeekBarBinding>())
    // 进度回调只有原生 SeekBar，用同一把锁维护反向索引。
    private val seekBarBindingsByOriginal = WeakHashMap<SeekBar, SeekBarBinding>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var restoredNotificationHolders = emptyList<WeakReference<*>>()
    private var restoredIslandHolders = emptyList<WeakReference<*>>()
    @Volatile private var seekBarProgressOwner: WeakReference<Any>? = null

    val Any.realSeekBar: SeekBar?
        get() = seekBarBindings[this]?.replacement?.get()

    private var ncThumbStyle: Int? = null
    private var ncProgressStyle: Int? = null
    private var ncProgressWidth: Float? = null
    private var ncProgressRound: Boolean? = null
    private var ncProgressComet: Boolean? = null
    private var ncHyperProgressWidth: Float? = null
    private var ncHyperProgressComet: Boolean? = null

    private var diThumbStyle: Int? = null
    private var diProgressStyle: Int? = null
    private var diProgressWidth: Float? = null
    private var diProgressRound: Boolean? = null
    private var diProgressComet: Boolean? = null
    private var diHyperProgressWidth: Float? = null
    private var diHyperProgressComet: Boolean? = null

    private val ncCustomThumbStyle by lazy {
        when (ncThumbStyle) {
            1 -> if (ncProgressStyle == 1 && ncProgressRound == true) ThumbStyle.RoundRect else ThumbStyle.Hidden
            2 -> ThumbStyle.VerticalBar
            else -> ThumbStyle.Circle
        }
    }
    private val diCustomThumbStyle by lazy {
        when (diThumbStyle) {
            1 -> if (diProgressStyle == 1 && diProgressRound == true) ThumbStyle.RoundRect else ThumbStyle.Hidden
            2 -> ThumbStyle.VerticalBar
            else -> ThumbStyle.Circle
        }
    }

    private val clzHyperProgressSeekBar by "miuix.miuixbasewidget.widget.HyperProgressSeekBar".lazyClassOrNull()
    private val clzProgress by $$"com.android.systemui.media.controls.ui.viewmodel.SeekBarViewModel$Progress".lazyClassOrNull()
    private val clzSeekBarProgressOwner by "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaSeekBarProgressOwner".lazyClassOrNull()
    private val clzSeekBarViewModel by "com.android.systemui.media.controls.ui.viewmodel.SeekBarViewModel".lazyClassOrNull()

    private val fldProgressSeekBarMinHeight by lazy {
        clzHyperProgressSeekBar?.resolve()?.firstFieldOrNull {
            name = "mProgressSeekBarMinHeight"
        }?.toTyped<Int>()
    }
    private val fldProgressHeight by lazy {
        clzHyperProgressSeekBar?.resolve()?.firstFieldOrNull {
            name = "mProgressHeight"
        }?.toTyped<Int>()
    }
    private val fldListening by lazy {
        clzProgress?.resolve()?.firstFieldOrNull {
            name = "listening"
        }?.toTyped<Boolean>()
    }
    private val fldSeekAvailable by lazy {
        clzProgress?.resolve()?.firstFieldOrNull {
            name = "seekAvailable"
        }?.toTyped<Boolean>()
    }
    private val fldPlaying by lazy {
        clzProgress?.resolve()?.firstFieldOrNull {
            name = "playing"
        }?.toTyped<Boolean>()
    }
    private val fldScrubbing by lazy {
        clzProgress?.resolve()?.firstFieldOrNull {
            name = "scrubbing"
        }?.toTyped<Boolean>()
    }
    private val fldEnabled by lazy {
        clzProgress?.resolve()?.firstFieldOrNull {
            name = "enabled"
        }?.toTyped<Boolean>()
    }
    private val fldSeekBarViewModel by lazy {
        clzSeekBarProgressOwner?.resolve()?.firstFieldOrNull {
            name = "seekBarViewModel"
        }?.toTyped<Any>()
    }
    private val fldLiveProgress by lazy {
        clzSeekBarViewModel?.resolve()?.firstFieldOrNull {
            name = "_progress"
        }?.toTyped<Any>()
    }
    private val metGetLiveDataValue by lazy {
        "androidx.lifecycle.LiveData".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "getValue"
            parameterCount = 0
        }?.toTyped<Any>()
    }
    private val fldHyperSeekBarChangeListener by lazy {
        clzHyperProgressSeekBar?.resolve()?.firstFieldOrNull {
            name = "mOnSeekBarChangeListener"
        }?.toTyped<SeekBar.OnSeekBarChangeListener>()
    }
    private val fldSeekBarChangeListener by lazy {
        classOf<SeekBar>().resolve().firstFieldOrNull {
            name = "mOnSeekBarChangeListener"
        }?.toTyped<SeekBar.OnSeekBarChangeListener>()
    }
    private val ncSeekBar by lazy {
        getMediaViewHolderField("seekBar", false)?.toTyped<SeekBar>()
    }
    private val diSeekBar by lazy {
        getMediaViewHolderField("seekBar", true)?.toTyped<SeekBar>()
    }

    override fun onInit() {
        ncThumbStyle = ncThumbStyle ?: Shared.ELM_THUMB_STYLE.notif.get()
        ncProgressStyle = ncProgressStyle ?: Shared.ELM_PROGRESS_STYLE.notif.get()
        ncProgressWidth = ncProgressWidth ?: Shared.ELM_PROGRESS_WIDTH.notif.get()
        ncProgressRound = ncProgressRound ?: Shared.ELM_PROGRESS_ROUND.notif.get()
        ncProgressComet = ncProgressComet ?: Shared.ELM_PROGRESS_COMET.notif.get()
        ncHyperProgressWidth = ncHyperProgressWidth ?: Shared.ELM_HYPER_PROGRESS_WIDTH.notif.get()
        ncHyperProgressComet = ncHyperProgressComet ?: Shared.ELM_HYPER_PROGRESS_COMET.notif.get()

        diThumbStyle = diThumbStyle ?: Shared.ELM_THUMB_STYLE.island.get()
        diProgressStyle = diProgressStyle ?: Shared.ELM_PROGRESS_STYLE.island.get()
        diProgressWidth = diProgressWidth ?: Shared.ELM_PROGRESS_WIDTH.island.get()
        diProgressRound = diProgressRound ?: Shared.ELM_PROGRESS_ROUND.island.get()
        diProgressComet = diProgressComet ?: Shared.ELM_PROGRESS_COMET.island.get()
        diHyperProgressWidth = diHyperProgressWidth ?: Shared.ELM_HYPER_PROGRESS_WIDTH.island.get()
        diHyperProgressComet = diHyperProgressComet ?: Shared.ELM_HYPER_PROGRESS_COMET.island.get()

        updateSelfState(true)
    }

    override fun onSaveReloadState(): Any {
        val notificationHolders = ArrayList<WeakReference<Any>>()
        val islandHolders = ArrayList<WeakReference<Any>>()
        synchronized(seekBarBindings) {
            seekBarBindings.forEach { (holder, binding) ->
                val holders = if (binding.isDynamicIsland) islandHolders else notificationHolders
                holders.add(WeakReference(holder))
            }
        }
        return hashMapOf(
            "ncThumbStyle" to ncThumbStyle,
            "ncProgressStyle" to ncProgressStyle,
            "ncProgressWidth" to ncProgressWidth,
            "ncProgressRound" to ncProgressRound,
            "ncProgressComet" to ncProgressComet,
            "ncHyperProgressWidth" to ncHyperProgressWidth,
            "ncHyperProgressComet" to ncHyperProgressComet,
            "diThumbStyle" to diThumbStyle,
            "diProgressStyle" to diProgressStyle,
            "diProgressWidth" to diProgressWidth,
            "diProgressRound" to diProgressRound,
            "diProgressComet" to diProgressComet,
            "diHyperProgressWidth" to diHyperProgressWidth,
            "diHyperProgressComet" to diHyperProgressComet,
            "notificationHolders" to notificationHolders,
            "islandHolders" to islandHolders,
            "seekBarProgressOwner" to seekBarProgressOwner,
        )
    }

    override fun onRestoreReloadState(state: Any?) {
        val config = state as? Map<*, *> ?: return
        ncThumbStyle = config["ncThumbStyle"] as? Int
        ncProgressStyle = config["ncProgressStyle"] as? Int
        ncProgressWidth = config["ncProgressWidth"] as? Float
        ncProgressRound = config["ncProgressRound"] as? Boolean
        ncProgressComet = config["ncProgressComet"] as? Boolean
        ncHyperProgressWidth = config["ncHyperProgressWidth"] as? Float
        ncHyperProgressComet = config["ncHyperProgressComet"] as? Boolean
        diThumbStyle = config["diThumbStyle"] as? Int
        diProgressStyle = config["diProgressStyle"] as? Int
        diProgressWidth = config["diProgressWidth"] as? Float
        diProgressRound = config["diProgressRound"] as? Boolean
        diProgressComet = config["diProgressComet"] as? Boolean
        diHyperProgressWidth = config["diHyperProgressWidth"] as? Float
        diHyperProgressComet = config["diHyperProgressComet"] as? Boolean
        restoredNotificationHolders = (config["notificationHolders"] as? List<*>)
            ?.filterIsInstance<WeakReference<*>>().orEmpty()
        restoredIslandHolders = (config["islandHolders"] as? List<*>)
            ?.filterIsInstance<WeakReference<*>>().orEmpty()
        rememberSeekBarProgressOwner((config["seekBarProgressOwner"] as? WeakReference<*>)?.get())
    }

    override fun onStop() {
        // 旧代先向主线程排队还原，新代 onReloadReady 随后排队重建。
        mainHandler.post {
            val bindings = synchronized(seekBarBindings) {
                seekBarBindings.values.toList().also {
                    seekBarBindings.clear()
                    seekBarBindingsByOriginal.clear()
                }
            }
            bindings.forEach { binding ->
                runCatching { restoreOriginalSeekBar(binding) }
                    .onFailure { e(it) { "Failed to restore the original media seek bar" } }
            }
        }
    }

    override fun onReloadReady() {
        val notificationHolders = restoredNotificationHolders
        val islandHolders = restoredIslandHolders
        restoredNotificationHolders = emptyList()
        restoredIslandHolders = emptyList()
        if (notificationHolders.isEmpty() && islandHolders.isEmpty()) return

        val activation = captureActivation()
        mainHandler.post {
            if (!isCurrentActivation(activation)) return@post
            rebindRestoredHolders(notificationHolders, false)
            rebindRestoredHolders(islandHolders, true)
        }
    }

    private fun rebindRestoredHolders(holders: List<WeakReference<*>>, isDynamicIsland: Boolean) {
        val style = if (isDynamicIsland) diProgressStyle else ncProgressStyle
        if (style == null || style == 0) return
        holders.forEach { reference ->
            val holder = reference.get() ?: return@forEach
            runCatching { bindSeekBarChangeListener(holder, isDynamicIsland) }
                .onFailure { e(it) { "Failed to rebind a media seek bar after reload" } }
        }
    }

    override fun onStart() {
        if ((ncProgressStyle ?: 0) != 0 || (diProgressStyle ?: 0) != 0) {
            hookSeekBarRenderStateApplier()
            hookSeekBarAnimation()
        }

        if (
            (ncProgressStyle == 0 && (ncHyperProgressComet == true || ncHyperProgressWidth != Shared.ELM_HYPER_PROGRESS_WIDTH.get(false).default)) ||
            (diProgressStyle == 0 && (diHyperProgressComet == false || diHyperProgressWidth != Shared.ELM_HYPER_PROGRESS_WIDTH.get(true).default))
        ) {
            clzHyperProgressSeekBar?.apply {
                val fldProgressMode = resolve().firstFieldOrNull {
                    name = "mProgressMode"
                }?.toTyped<Int>()
                val fldTrainsOnSeekBarChangeListener = resolve().firstFieldOrNull {
                    name = "mTrainsOnSeekBarChangeListener"
                }?.toTyped<SeekBar.OnSeekBarChangeListener>()
                resolve().firstMethodOrNull {
                    name = "setOnSeekBarChangeListener"
                }?.hook {
                    val view = thisObject as? SeekBar
                    val mode = fldProgressMode?.get(thisObject)
                    val trainsListener = fldTrainsOnSeekBarChangeListener?.get(thisObject)
                    if (view != null && mode != null && trainsListener != null && trainsListener === getArg(0)) {
                        when (mode) {
                            -1 -> { // DynamicIsland
                                if (diProgressStyle == 0) {
                                    if (diHyperProgressComet == false) {
                                        fldProgressMode.set(thisObject, 0)
                                    }
                                    diHyperProgressWidth?.let {
                                        val context = view.context
                                        var height = it.dp(context)
                                        if (height % 2 != 0) {
                                            height -= 1
                                        }
                                        fldProgressSeekBarMinHeight?.set(thisObject, height)
                                        fldProgressHeight?.set(thisObject, height)
                                        view.minHeight = height
                                        view.maxHeight = height
                                    }
                                }
                            }
                            0 -> { // NotificationCenter
                                if (ncProgressStyle == 0) {
                                    if (ncHyperProgressComet == true) {
                                        fldProgressMode.set(thisObject, -1)
                                    }
                                    ncHyperProgressWidth?.let {
                                        val context = view.context
                                        var height = it.dp(context)
                                        if (height % 2 != 0) {
                                            height -= 1
                                        }
                                        fldProgressSeekBarMinHeight?.set(thisObject, height)
                                        fldProgressHeight?.set(thisObject, height)
                                        view.minHeight = height
                                        view.maxHeight = height
                                    }
                                }
                            }
                        }
                    }
                    result(proceed())
                }
                resolve().firstConstructorOrNull {
                    parameterCount = 3
                }?.hook {
                    result(proceed())
                }
            }
        }
        if (ncProgressStyle != null && ncProgressStyle != 0) {
            clzMiuiMediaNotificationControllerImpl?.apply {
                val fldMediaViewHolder = resolve().firstFieldOrNull {
                    name = "mediaViewHolder"
                }?.toTyped<Any>()
                resolve().firstMethodOrNull {
                    name {
                        it.startsWith("updateLayout")
                    }
                }?.hook(id = "media-custom-progress.notification-create-seek-bar") {
                    val ori = proceed()
                    val mediaViewHolder = fldMediaViewHolder?.get(thisObject)
                    if (mediaViewHolder != null) {
                        getRealSeekBar(mediaViewHolder, false)
                    }
                    result(ori)
                }
            }
            clzMiuiMediaViewControllerImpl?.apply {
                val fldContext = resolve().firstFieldOrNull {
                    name = "context"
                }?.toTyped<Context>()
                val fldHolder = resolve().firstFieldOrNull {
                    name = "holder"
                }?.toTyped<Any>()
                val fldProgressOwner = resolve().firstFieldOrNull {
                    name = "seekBarProgressOwner"
                }?.toTyped<Any>()
                val fldFullAodController = resolve().firstFieldOrNull {
                    name = "fullAodController"
                }?.toTyped<Any>()
                val fldEnableFullAod = "com.android.systemui.statusbar.notification.fullaod.NotifiFullAodController".toClassOrNull()
                    ?.resolve()?.firstFieldOrNull {
                        name = "mEnableFullAod"
                    }?.toTyped<Boolean>()
                val metGet = "dagger.Lazy".toClassOrNull()?.resolve()?.firstMethodOrNull {
                    name = "get"
                }?.toTyped<Any>()
                resolve().firstMethodOrNull {
                    name = "detach"
                }?.hook(id = "media-custom-progress.notification-detach") {
                    fldHolder?.get(thisObject)?.let(::unbindSeekBar)
                    result(proceed())
                }
                resolve().firstMethodOrNull {
                    name = "attach"
                }?.hook(id = "media-custom-progress.notification-attach") {
                    val ori = proceed()
                    rememberSeekBarProgressOwner(fldProgressOwner?.get(thisObject))
                    fldHolder?.get(thisObject)?.let { holder ->
                        bindSeekBarChangeListener(holder, false)
                    }
                    result(ori)
                }
                resolve().firstMethodOrNull {
                    name = "onFullAodStateChanged"
                }?.hook(id = "media-custom-progress.notification-aod-visibility") {
                    val ori = proceed()
                    val mediaViewHolder = fldHolder?.get(thisObject)
                    val toFullAod = getArg(0) as? Boolean
                    if (mediaViewHolder != null && toFullAod != null) {
                        getRealSeekBar(mediaViewHolder, false)?.visibility = if (toFullAod) View.GONE else View.VISIBLE
                    }
                    result(ori)
                }
                resolve().firstMethodOrNull {
                    name = "updateForegroundColors"
                }?.hook(id = "media-custom-progress.notification-foreground-colors") {
                    val ori = proceed()
                    val mediaViewHolder = fldHolder?.get(thisObject)
                    val context = fldContext?.get(thisObject)
                    val fullAodControllerLazy = fldFullAodController?.get(thisObject)
                    val fullAodController = fullAodControllerLazy?.let { it1 -> metGet?.invoke(it1) }
                    if (mediaViewHolder != null && context != null && fullAodController != null) {
                        val enableFullAod = fldEnableFullAod?.get(fullAodController) ?: false
                        val isDark = enableFullAod || context.isSystemInDarkMode
                        getRealSeekBar(mediaViewHolder, false)?.progressTintList = ColorStateList.valueOf(
                            if (isDark) Color.WHITE else Color.BLACK
                        )
                    }
                    result(ori)
                }
            }
        }
        if (diProgressStyle != null && diProgressStyle != 0) {
            $$"com.android.systemui.statusbar.notification.mediaisland.MiuiIslandMediaViewHolder$Companion".toClassOrNull()?.apply {
                resolve().firstMethodOrNull {
                    name = "create"
                }?.hook(id = "media-custom-progress.island-holder-create") {
                    val ori = proceed()
                    getRealSeekBar(ori, true)
                    result(ori)
                }
            }
            clzMiuiIslandMediaViewBinderImpl?.apply {
                val fldHolder = resolve().firstFieldOrNull {
                    name = "holder"
                }?.toTyped<Any>()
                val fldDummyHolder = resolve().firstFieldOrNull {
                    name = "dummyHolder"
                }?.toTyped<Any>()
                val fldProgressOwner = resolve().firstFieldOrNull {
                    name = "seekBarProgressOwner"
                }?.toTyped<Any>()
                resolve().firstMethodOrNull {
                    name = "detach"
                }?.hook(id = "media-custom-progress.island-detach") {
                    fldHolder?.get(thisObject)?.let(::unbindSeekBar)
                    fldDummyHolder?.get(thisObject)?.let(::unbindSeekBar)
                    result(proceed())
                }
                resolve().firstMethodOrNull {
                    name = "attach"
                }?.hook(id = "media-custom-progress.island-attach") {
                    val ori = proceed()
                    rememberSeekBarProgressOwner(fldProgressOwner?.get(thisObject))
                    fldHolder?.get(thisObject)?.let { holder ->
                        bindSeekBarChangeListener(holder, true)
                    }
                    fldDummyHolder?.get(thisObject)?.let { holder ->
                        bindSeekBarChangeListener(holder, true)
                    }
                    result(ori)
                }
            }
        }
    }

    private fun hookSeekBarRenderStateApplier() {
        val stateClass = "com.android.systemui.statusbar.notification.mediacontrol.MiuiSeekBarRenderState"
        val applier = "com.android.systemui.statusbar.notification.mediacontrol.MiuiSeekBarRenderStateApplier"
            .toClassOrNull()?.resolve()?.firstMethodOrNull {
                name = "apply"
                modifiers(Modifiers.STATIC)
                returnType = Void.TYPE
                parameters(SeekBar::class, TextView::class, TextView::class, stateClass, stateClass)
            } ?: return
        applier.hook(id = "media-custom-progress.apply-render-state") {
            val original = getArg(0) as? SeekBar ?: return@hook result(proceed())
            val binding = synchronized(seekBarBindings) { seekBarBindingsByOriginal[original] }
                ?: return@hook result(proceed())
            if (binding.original.get() !== original) return@hook result(proceed())
            val replacement = binding.replacement.get()
            val parent = binding.parent.get()
            if (original.parent != null || replacement == null || parent == null ||
                replacement.parent !== parent
            ) {
                val originalResult = proceed()
                binding.appliedRenderState = false
                binding.renderedOnReplacement = false
                return@hook result(originalResult)
            }

            val newArgs = args.toTypedArray()
            newArgs[0] = replacement
            // 宿主的上一帧可能写在原生条上，新条第一次渲染需要完整同步。
            if (!binding.appliedRenderState) newArgs[4] = null
            val originalResult = proceed(newArgs)
            binding.appliedRenderState = true
            binding.renderedOnReplacement = true
            result(originalResult)
        }
    }

    private fun hookSeekBarAnimation() {
        val observer = $$"com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaSeekBarProgressOwner$progressObserver$1"
            .toClassOrNull()?.resolve() ?: return
        val fldOwner = observer.firstFieldOrNull { name = "this$0" }?.toTyped<Any>()
        observer.firstMethodOrNull {
            name = "onChanged"
            parameters(Any::class)
            returnType = Void.TYPE
        }?.hook(id = "media-custom-progress.animate-seek-bars") {
            val progress = getArg(0)
            val originalResult = proceed()
            if (isActive && isRunning && progress != null) {
                rememberSeekBarProgressOwner(fldOwner?.get(thisObject))
                val bindings = synchronized(seekBarBindings) { seekBarBindings.values.filter { it.isBound } }
                updateSeekBarAnimations(progress, bindings)
            }
            result(originalResult)
        }
    }

    private fun rememberSeekBarProgressOwner(owner: Any?) {
        if (owner != null && seekBarProgressOwner?.get() !== owner) {
            seekBarProgressOwner = WeakReference(owner)
        }
    }

    private fun updateSeekBarAnimations(progress: Any, bindings: List<SeekBarBinding>) {
        if (bindings.isEmpty() || clzProgress?.isInstance(progress) != true) return
        val animate = fldEnabled?.get(progress) == true && fldPlaying?.get(progress) == true &&
            fldListening?.get(progress) == true && fldScrubbing?.get(progress) == false
        val transitionEnabled = fldSeekAvailable?.get(progress) == false
        bindings.forEach { binding ->
            val seekBar = binding.replacement.get() ?: return@forEach
            val parent = binding.parent.get() ?: return@forEach
            if (!binding.isBound || seekBar.parent !== parent) return@forEach
            when (seekBar) {
                is SquigglySeekBar -> {
                    if (seekBar.transitionEnabled != transitionEnabled) {
                        seekBar.transitionEnabled = transitionEnabled
                    }
                    seekBar.animate = animate
                }
                is CometSeekBar -> seekBar.animate = animate
            }
        }
    }

    private fun bindSeekBarChangeListener(holder: Any, isDynamicIsland: Boolean) {
        val field = if (isDynamicIsland) diSeekBar else ncSeekBar
        val original = seekBarBindings[holder]?.original?.get() ?: field?.get(holder) ?: return
        // HyperProgressSeekBar 在 SeekBar 父类里装的是内部转发器，媒体监听器保存在子类字段。
        val listener = if (clzHyperProgressSeekBar?.isInstance(original) == true) {
            fldHyperSeekBarChangeListener?.get(original)
        } else {
            fldSeekBarChangeListener?.get(original)
        }
        if (listener == null) return
        val replacement = getRealSeekBar(holder, isDynamicIsland) ?: return
        val binding = seekBarBindings[holder] ?: return
        replacement.setOnSeekBarChangeListener(listener)
        binding.isBound = true

        val owner = seekBarProgressOwner?.get() ?: return
        val viewModel = fldSeekBarViewModel?.get(owner) ?: return
        val liveProgress = fldLiveProgress?.get(viewModel) ?: return
        val progress = metGetLiveDataValue?.invoke(liveProgress) ?: return
        updateSeekBarAnimations(progress, listOf(binding))
    }

    private fun unbindSeekBar(holder: Any) {
        val binding = seekBarBindings[holder] ?: return
        binding.isBound = false
        binding.replacement.get()?.let(::releaseSeekBar)
    }

    private fun releaseSeekBar(seekBar: SeekBar) {
        seekBar.setOnSeekBarChangeListener(null)
        when (seekBar) {
            is CometSeekBar -> seekBar.stopAnimations()
            is SquigglySeekBar -> seekBar.stopAnimations()
        }
    }

    private fun restoreOriginalSeekBar(binding: SeekBarBinding) {
        val replacement = binding.replacement.get() ?: return
        try {
            val parent = binding.parent.get() ?: return
            val original = binding.original.get() ?: return
            val layoutParams = binding.originalLayoutParams.get() ?: return
            if (replacement.parent !== parent || original.parent != null) return

            parent.removeView(replacement)
            binding.restoreMargins(layoutParams)
            parent.addView(original, binding.index.coerceAtMost(parent.childCount), layoutParams)
            // 只有替换条收到过渲染时才回填，避免覆盖宿主更新过的原生进度。
            if (binding.renderedOnReplacement) copyPlaybackState(replacement, original)
        } finally {
            releaseSeekBar(replacement)
        }
    }

    private fun copyPlaybackState(from: SeekBar, to: SeekBar) {
        to.max = from.max
        to.min = from.min
        to.progress = from.progress
        to.isEnabled = from.isEnabled
        to.contentDescription = from.contentDescription
    }

    private fun getRealSeekBar(mediaViewHolder: Any, isDynamicIsland: Boolean): SeekBar? {
        if (!isRunning || !isActive || Looper.myLooper() != Looper.getMainLooper()) return null
        mediaViewHolder.realSeekBar?.let {
            return it
        }
        val style = if (isDynamicIsland) diProgressStyle else ncProgressStyle
        if (style == null || style == 0) return null
        val fldSeekBar = if (isDynamicIsland) diSeekBar else ncSeekBar
        val seekBar = fldSeekBar?.get(mediaViewHolder)
        val parent = seekBar?.parent as? ViewGroup ?: return null
        val layoutParams = seekBar.layoutParams ?: return null
        val context = seekBar.context
        val index = parent.indexOfChild(seekBar)
        if (index < 0) return null
        val height = checkNotNull(if (isDynamicIsland) diProgressWidth else ncProgressWidth).dp(context)
        val comet = style == 1 && (if (isDynamicIsland) diProgressComet else ncProgressComet) == true
        val thumb = if (isDynamicIsland) diCustomThumbStyle else ncCustomThumbStyle
        val realSeekBar = if (style == 2) {
            SquigglySeekBar(context).apply {
                thumbStyle = thumb
                waveLength = 20.dpFloat(context)
                lineAmplitude = 1.5.dpFloat(context)
                phaseSpeed = 8.dpFloat(context)
                strokeWidth = 2.dpFloat(context)
            }
        } else {
            CometSeekBar(context).apply {
                progressHeight = height
                cometEffect = comet
                thumbStyle = thumb
            }
        }
        realSeekBar.id = seekBar.id
        realSeekBar.visibility = seekBar.visibility
        seekBar.progressTintList?.let { realSeekBar.progressTintList = it }
        copyPlaybackState(seekBar, realSeekBar)
        val binding = SeekBarBinding(seekBar, realSeekBar, parent, layoutParams, index, isDynamicIsland)

        parent.removeView(seekBar)
        try {
            (layoutParams as? ViewGroup.MarginLayoutParams)?.updateMargins(top = 0, bottom = 0)
            parent.addView(realSeekBar, index, layoutParams)
        } catch (failure: RuntimeException) {
            if (realSeekBar.parent === parent) parent.removeView(realSeekBar)
            binding.restoreMargins(layoutParams)
            parent.addView(seekBar, index.coerceAtMost(parent.childCount), layoutParams)
            e(failure) { "Failed to replace the media seek bar" }
            return null
        }
        synchronized(seekBarBindings) {
            val previous = seekBarBindings.put(mediaViewHolder, binding)
            previous?.original?.get()?.let(seekBarBindingsByOriginal::remove)
            seekBarBindingsByOriginal[seekBar] = binding
        }
        return realSeekBar
    }
}
