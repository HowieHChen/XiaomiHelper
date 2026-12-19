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
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.constraintlayout.widget.ConstraintSet
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.media_bg_view
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiIslandMediaViewBinderImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiMediaViewControllerImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getMediaViewHolderField
import dev.lackluster.mihelper.hook.rules.systemui.compat.ConstraintSetCompat.applyTo
import dev.lackluster.mihelper.hook.rules.systemui.compat.ConstraintSetCompat.clone
import dev.lackluster.mihelper.hook.rules.systemui.compat.ConstraintSetCompat.connect
import dev.lackluster.mihelper.hook.rules.systemui.compat.ConstraintSetCompat.ctorConstraintSet
import dev.lackluster.mihelper.hook.rules.systemui.compat.PairCompat
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.clzMediaData
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.getArtworkAmbientColor
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.getCachedArtworkAmbientColor
import dev.lackluster.mihelper.hook.rules.systemui.media.drawable.AmbientLightDrawable
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.factory.isSystemInDarkMode
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

internal object AmbientLight : BaseHooker() {
    override val supportsHotReload = true
    override val supportsRuntimeToggle = false

    private val fldIsPlaying by lazy {
        clzMediaData?.resolve()?.firstFieldOrNull {
            name = "isPlaying"
        }?.toTyped<Boolean>()
    }
    private val clzMiPalette by "miuix.mipalette.MiPalette".lazyClassOrNull()
    private val metGetMainColorHCT by lazy {
        clzMiPalette?.resolve()?.firstMethodOrNull {
            name = "getMainColorHCT"
            parameters(Bitmap::class)
            modifiers(Modifiers.STATIC)
        }?.toTyped<Int>()
    }
    private val metDrawable2Bitmap by lazy {
        "com.miui.utils.DrawableUtils".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "drawable2Bitmap"
            parameters(Drawable::class, Int::class, Int::class)
            modifiers(Modifiers.STATIC)
        }?.toTyped<Bitmap>()
    }
    val metAcquireApplicationIcon by lazy {
        "com.android.systemui.statusbar.notification.utils.NotificationUtil".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "acquireApplicationIcon"
            parameterCount = 2
            modifiers(Modifiers.STATIC)
        }?.toTyped<Drawable>()
    }
    private val fldArtwork by lazy {
        clzMediaData?.resolve()?.firstFieldOrNull {
            name = "artwork"
        }?.toTyped<Icon>()
    }
    private val fldPackageName by lazy {
        clzMediaData?.resolve()?.firstFieldOrNull {
            name = "packageName"
        }?.toTyped<String>()
    }

    fun getMainColorHCT(drawable: Drawable): Int? {
        return metDrawable2Bitmap?.invoke(null, drawable, 64, 64)?.let { bitmap ->
            metGetMainColorHCT?.invoke(null, bitmap)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var ncEnabled: Boolean? = null
    private var diType: Int? = null
    private var ncColorOpt: Boolean? = null
    private var diColorOpt: Boolean? = null
    private var alwaysDark: Boolean? = null

    // Reads during the reload snapshot may run off the main thread. Only the main thread edits views.
    private val players = CopyOnWriteArrayList<Player>()

    internal class Player(owner: Any, val island: Boolean) {
        val owner = WeakReference(owner)
        @Volatile var inFullAod = false
        @Volatile var pullingDown = false
        var main: Background? = null
        var dummy: Background? = null
        var playing = false
        var packageName: String? = null
        var artwork: Icon? = null
        private var request = 0L
        val task = Any()

        val animateMain get() = playing && !inFullAod && !pullingDown
        val animateDummy get() = island && playing

        fun nextRequest() = ++request
        fun accepts(result: Long) = request == result && owner.get() != null

        fun snapshot() = hashMapOf(
            "owner" to owner, "island" to island, "aod" to inFullAod, "pull" to pullingDown,
        )

        companion object {
            fun restore(state: Any?): Player? {
                val record = state as? Map<*, *> ?: return null
                val owner = (record["owner"] as? WeakReference<*>)?.get() ?: return null
                return Player(owner, record["island"] == true).apply {
                    inFullAod = record["aod"] == true
                    pullingDown = record["pull"] == true
                }
            }
        }

        fun updatePlayback() {
            main?.drawable?.apply {
                if (animateMain) resume() else pause()
            }
            dummy?.drawable?.apply { if (animateDummy) resume() else pause() }
        }
    }

    internal class Background(
        holder: Any, parent: ViewGroup, original: View, val index: Int,
        val replaced: Boolean, overlay: ImageView?,
    ) {
        val holder = WeakReference(holder)
        private val parent = WeakReference(parent)
        private val original = WeakReference(original)
        private val params = WeakReference(original.layoutParams)
        val overlay = WeakReference(overlay)
        val drawable get() = overlay.get()?.drawable as? AmbientLightDrawable

        fun restore() {
            drawable?.stop()
            overlay.get()?.let {
                it.setImageDrawable(null)
                (it.parent as? ViewGroup)?.removeView(it)
            }
            if (!replaced) return
            val host = parent.get() ?: return
            val view = original.get() ?: return
            if (view.parent == null) {
                host.addView(view, index.coerceIn(0, host.childCount), params.get() ?: view.layoutParams)
            }
        }
    }

    private fun Class<*>.field(key: String) = resolve().optional(true).firstFieldOrNull { name = key }

    override fun onInit() {
        ncEnabled = ncEnabled ?: Preferences.SystemUI.MediaControl.NotifCenter.BG_AMBIENT_LIGHT.get()
        diType = diType ?: Preferences.SystemUI.MediaControl.DynamicIsland.BG_AMBIENT_LIGHT_TYPE.get()
        ncColorOpt = ncColorOpt ?: Preferences.SystemUI.MediaControl.Shared.BG_AMBIENT_LIGHT_OPT.get(false).get()
        diColorOpt = diColorOpt ?: Preferences.SystemUI.MediaControl.Shared.BG_AMBIENT_LIGHT_OPT.get(true).get()
        alwaysDark = alwaysDark ?: Preferences.SystemUI.MediaControl.NotifCenter.BG_ALWAYS_DARK.get()
        if (CustomBackground.ncBackgroundStyle != 0) ncEnabled = false
        if (CustomBackground.diBackgroundStyle != 0) diType = 0
        updateSelfState(ncEnabled == true || (diType ?: 0) != 0)
    }

    override fun onSaveReloadState(): Any = hashMapOf(
        "ncEnabled" to ncEnabled, "diType" to diType,
        "ncColorOpt" to ncColorOpt, "diColorOpt" to diColorOpt, "alwaysDark" to alwaysDark,
        "players" to players.mapTo(ArrayList()) { it.snapshot() },
    )

    override fun onRestoreReloadState(state: Any?) {
        val saved = state as? Map<*, *> ?: return
        ncEnabled = saved["ncEnabled"] as? Boolean
        diType = saved["diType"] as? Int
        ncColorOpt = saved["ncColorOpt"] as? Boolean
        diColorOpt = saved["diColorOpt"] as? Boolean
        alwaysDark = saved["alwaysDark"] as? Boolean
        (saved["players"] as? List<*>)?.mapNotNullTo(players) { Player.restore(it) }
    }

    override fun onStop() {
        players.forEach { HostExecutor.cancel(it.task) }
        // HostExecutor.shutdown() removes its own pending callbacks. Queue cleanup independently.
        mainHandler.post {
            players.forEach { release(it) }
            players.clear()
        }
    }

    override fun onReloadReady() {
        if (!isRunning) return
        val restoredPlayers = players.toList()
        if (restoredPlayers.isEmpty()) return
        val token = captureActivation()
        mainHandler.post {
            if (!isCurrentActivation(token)) return@post
            restoredPlayers.forEach { player ->
                // Skip players detached while this task was queued.
                if (player !in players) return@forEach
                val owner = player.owner.get()
                if (owner == null) {
                    removePlayer(player)
                    return@forEach
                }
                runCatching {
                    if (player.island) bindDynamicIsland(owner, reload = true)
                    else bindNotificationCenter(owner, reload = true)
                }.onFailure { e(it) { "Failed to restore ambient light" } }
            }
        }
    }

    private fun release(player: Player) {
        player.nextRequest()
        HostExecutor.cancel(player.task)
        listOfNotNull(player.main, player.dummy).forEach { background ->
            runCatching { background.restore() }.onFailure { e(it) { "Failed to restore media background" } }
        }
        player.main = null
        player.dummy = null
        player.packageName = null
        player.artwork = null
    }

    private fun find(owner: Any) = players.firstOrNull { it.owner.get() === owner }

    private fun onMain(action: () -> Unit) {
        val token = captureActivation()
        if (!isCurrentActivation(token)) return
        if (Looper.myLooper() == Looper.getMainLooper()) action()
        else mainHandler.post { if (isCurrentActivation(token)) action() }
    }

    private fun removePlayer(player: Player) {
        if (players.remove(player)) release(player)
    }

    override fun onStart() {
        if (ncEnabled == true) hookNotificationCenter()
        if ((diType ?: 0) != 0) hookDynamicIsland()
    }

    private val ncHolder by lazy { clzMiuiMediaViewControllerImpl?.field("holder")?.toTyped<Any>() }
    private val ncContext by lazy { clzMiuiMediaViewControllerImpl?.field("context")?.toTyped<Context>() }
    private val ncMediaData by lazy { clzMiuiMediaViewControllerImpl?.field("mediaData")?.toTyped<Any>() }
    private val ncArtworkUpdated by lazy { clzMiuiMediaViewControllerImpl?.field("isArtWorkUpdate")?.toTyped<Boolean>() }
    private val ncFullAodController by lazy { clzMiuiMediaViewControllerImpl?.field("fullAodController")?.toTyped<Any>() }

    private val lazyGet by lazy {
        "dagger.Lazy".toClassOrNull()?.resolve()?.firstMethodOrNull { name = "get" }?.toTyped<Any>()
    }
    private val enableFullAod by lazy {
        "com.android.systemui.statusbar.notification.fullaod.NotifiFullAodController"
            .toClassOrNull()?.resolve()?.firstFieldOrNull { name = "mEnableFullAod" }?.toTyped<Boolean>()
    }

    private fun hookNotificationCenter() {
        val type = clzMiuiMediaViewControllerImpl ?: return
        type.resolve().firstMethodOrNull {
            name = "attach"
            parameterCount = 1
        }?.hook(id = "ambient-light.notification.attach") {
            val ori = proceed()
            val controller = thisObject
            if (controller != null) onMain { bindNotificationCenter(controller) }
            result(ori)
        }
        type.resolve().firstMethodOrNull {
            name = "detach"
            parameterCount = 0
        }?.hook(id = "ambient-light.notification.detach") {
            val player = thisObject?.let(::find)
            try {
                result(proceed())
            } finally {
                if (player != null) onMain { removePlayer(player) }
            }
        }
        type.resolve().firstMethodOrNull {
            name = "bindMediaData"
            parameterCount = 1
        }?.hook(id = "ambient-light.notification.bindMediaData") {
            val ori = proceed()
            val controller = thisObject
            val media = getArg(0)
            if (controller != null) onMain { bindNotificationCenter(controller, media) }
            result(ori)
        }
        type.resolve().firstMethodOrNull {
            name = "onFullAodStateChanged"
            parameterCount = 1
        }?.hook(id = "ambient-light.notification.onFullAodStateChanged") {
            val ori = proceed()
            val controller = thisObject
            val aod = getArg(0) == true
            if (controller != null) onMain {
                val player = find(controller) ?: return@onMain
                if (aod != player.inFullAod) player.main?.drawable?.animateNextResize()
                player.inFullAod = aod
                updateNotificationMode(controller, player)
                player.updatePlayback()
            }
            result(ori)
        }
        type.resolve().firstMethodOrNull {
            name = "updateForegroundColors"
            parameterCount = 0
        }?.hook(id = "ambient-light.notification.updateForegroundColors") {
            val controller = thisObject
            if (controller != null) onMain { find(controller)?.let { updateNotificationMode(controller, it) } }
            result(proceed())
        }
    }

    private fun bindNotificationCenter(controller: Any, boundMedia: Any? = null, reload: Boolean = false) {
        val holder = ncHolder?.get(controller) ?: return removeOwner(controller)
        val media = ncMediaData?.get(controller) ?: boundMedia
        val player = find(controller) ?: Player(controller, island = false).also { players.add(it) }
        if (!ensureBackgrounds(player, holder, null, media, reload)) return
        updateNotificationMode(controller, player)
        if (media != null) {
            val updated = boundMedia != null && ncArtworkUpdated?.get(controller) == true
            updateMedia(player, ncContext?.get(controller), media, updated)
        }
    }

    private fun updateNotificationMode(controller: Any, player: Player) {
        val context = ncContext?.get(controller) ?: return
        val fullAod = ncFullAodController?.get(controller)?.let { lazyGet?.invoke(it) }
        val dark = alwaysDark == true || player.inFullAod || context.isSystemInDarkMode ||
            (fullAod != null && enableFullAod?.get(fullAod) == true)
        player.main?.drawable?.apply {
            setLightMode(!dark)
            invalidateSelf()
        }
    }

    private val diHolder by lazy { clzMiuiIslandMediaViewBinderImpl?.field("holder")?.toTyped<Any>() }
    private val diDummyHolder by lazy { clzMiuiIslandMediaViewBinderImpl?.field("dummyHolder")?.toTyped<Any>() }
    private val diContext by lazy { clzMiuiIslandMediaViewBinderImpl?.field("context")?.toTyped<Context>() }
    private val diMediaData by lazy { clzMiuiIslandMediaViewBinderImpl?.field("mediaData")?.toTyped<Any>() }
    private val diArtworkUpdated by lazy { clzMiuiIslandMediaViewBinderImpl?.field("isArtWorkUpdate")?.toTyped<Boolean>() }
    private val diOffset by lazy { clzMiuiIslandMediaViewBinderImpl?.field("mediaBgTransYOffset")?.toTyped<Float>() }

    private fun hookDynamicIsland() {
        val type = clzMiuiIslandMediaViewBinderImpl ?: return
        type.resolve().firstMethodOrNull {
            name = "attach"
            parameterCount = 2
        }?.hook(id = "ambient-light.island.attach") {
            val ori = proceed()
            val binder = thisObject
            if (binder != null) onMain { bindDynamicIsland(binder) }
            result(ori)
        }
        type.resolve().firstMethodOrNull {
            name = "detach"
            parameterCount = 0
        }?.hook(id = "ambient-light.island.detach") {
            val player = thisObject?.let(::find)
            try {
                result(proceed())
            } finally {
                if (player != null) onMain { removePlayer(player) }
            }
        }
        if (diType == 1) return
        type.resolve().firstMethodOrNull {
            name = "bindMediaData"
            parameterCount = 1
        }?.hook(id = "ambient-light.island.bindMediaData") {
            val ori = proceed()
            val binder = thisObject
            val media = getArg(0)
            if (binder != null) onMain { bindDynamicIsland(binder, media) }
            result(ori)
        }
        if ((diType ?: 0) > 1) hookPullDown()
    }

    private fun bindDynamicIsland(binder: Any, boundMedia: Any? = null, reload: Boolean = false) {
        val holder = diHolder?.get(binder) ?: return removeOwner(binder)
        val dummy = diDummyHolder?.get(binder)
        val media = diMediaData?.get(binder) ?: boundMedia
        val player = find(binder) ?: Player(binder, island = true).also { players.add(it) }
        if (!ensureBackgrounds(player, holder, dummy, media, reload)) return
        if (diType == 1) return

        player.dummy?.overlay?.get()?.translationY = diOffset?.get(binder) ?: 0f
        if (media != null) {
            val updated = boundMedia != null && diArtworkUpdated?.get(binder) == true
            updateMedia(player, diContext?.get(binder), media, updated)
        }
    }

    private fun hookPullDown() {
        val collector = $$"com.android.systemui.statusbar.notification.mediaisland.MiuiIslandMediaViewBinderImpl$attach$4$1"
            .toClassOrNull() ?: return
        val binder = collector.resolve().firstFieldOrNull { name = "this$0" }?.toTyped<Any>() ?: return
        collector.resolve().firstMethodOrNull {
            name = "emit"
            parameterCount = 2
        }?.hook(id = "ambient-light.pull-down") {
            val ori = proceed()
            val owner = binder.get(thisObject) ?: return@hook result(ori)
            val pair = getArg(0) ?: return@hook result(ori)
            val action = PairCompat.getFirst(pair) as? String
            val data = PairCompat.getSecond(pair) as? Bundle
            onMain {
                val player = find(owner) ?: return@onMain
                when (action) {
                    "pull_down_type_start" -> {
                        player.pullingDown = true
                        player.updatePlayback()
                    }
                    "pull_down_type_update" -> {
                        player.dummy?.overlay?.get()?.translationY = data?.getFloat("pull_down_action_offset_y") ?: 0f
                    }
                    "pull_down_type_finish" -> {
                        player.pullingDown = false
                        player.dummy?.overlay?.get()?.translationY = 0f
                        player.updatePlayback()
                    }
                }
            }
            result(ori)
        }
    }

    private fun removeOwner(owner: Any) {
        find(owner)?.let(::removePlayer)
    }

    private fun ensureBackgrounds(
        player: Player, holder: Any, dummy: Any?, media: Any?, reload: Boolean,
    ): Boolean {
        players.filter { it.owner.get() == null }.forEach(::removePlayer)
        player.playing = media != null && fldIsPlaying?.get(media) == true
        if (player.main?.holder?.get() === holder && player.dummy?.holder?.get() === dummy) return true

        release(player)
        val skipIntro = reload || (media != null && !player.playing)
        try {
            player.main = installBackground(holder, player.island, skipIntro) ?: return false
            if (dummy != null) {
                player.dummy = installBackground(dummy, true, skipIntro)
                if (player.dummy == null) {
                    release(player)
                    return false
                }
            }
            return true
        } catch (failure: Throwable) {
            release(player)
            e(failure) { "Failed to install media background" }
            return false
        }
    }

    private fun updateMedia(player: Player, context: Context?, media: Any, artworkUpdated: Boolean) {
        player.updatePlayback()
        val pkg = fldPackageName?.get(media) ?: return
        val artwork = fldArtwork?.get(media)
        if (context != null && (artworkUpdated || player.packageName != pkg || player.artwork !== artwork)) {
            updateColor(player, context, media, pkg, artwork)
        }
    }

    private fun addAmbientLightView(parent: ViewGroup, overlay: ImageView, index: Int) {
        parent.addView(overlay, index, ViewGroup.LayoutParams(0, 0))
        val constraintSet = ctorConstraintSet.newInstance()
        clone?.invoke(constraintSet, parent)
        connect?.invoke(constraintSet, overlay.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
        connect?.invoke(constraintSet, overlay.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
        connect?.invoke(constraintSet, overlay.id, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
        connect?.invoke(constraintSet, overlay.id, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
        applyTo?.invoke(constraintSet, parent)
    }

    private fun installBackground(holder: Any, island: Boolean, skipIntro: Boolean): Background? {
        val field = if (island) "mediaBgView" else "mediaBg"
        val original = getMediaViewHolderField(field, island)?.get(holder) as? View ?: return null
        val parent = original.parent as? ViewGroup ?: return null
        val index = parent.indexOfChild(original)
        if (index < 0) return null
        val overlay = if (island && diType == 1) null else ImageView(original.context).apply {
            id = media_bg_view
            clipToOutline = true
            outlineProvider = original.outlineProvider
            setImageDrawable(AmbientLightDrawable().apply {
                start(skipIntro)
                if (skipIntro) pause()
            })
        }
        val background = Background(holder, parent, original, index, island, overlay)
        try {
            if (island) parent.removeView(original)
            if (overlay != null) {
                addAmbientLightView(parent, overlay, if (island) index else index + 1)
            }
            return background
        } catch (failure: Throwable) {
            background.restore()
            throw failure
        }
    }

    private fun updateColor(player: Player, context: Context, media: Any, pkg: String, artwork: Icon?) {
        val activation = captureActivation()
        val request = player.nextRequest()
        val optimized = if (player.island) diColorOpt else ncColorOpt
        player.packageName = pkg
        player.artwork = artwork
        HostExecutor.execute(
            tag = player.task,
            backgroundTask = {
                if (optimized == true) {
                    context.getCachedArtworkAmbientColor(artwork) ?: runCatching {
                        getArtworkAmbientColor(context.packageManager.getApplicationIcon(pkg))
                    }.getOrNull() ?: Color.TRANSPARENT
                } else {
                    val drawable = artwork?.loadDrawable(context)
                        ?: metAcquireApplicationIcon?.invoke(null, context, media)
                    drawable?.let(::getMainColorHCT) ?: Color.TRANSPARENT
                }
            }
        ) { color ->
            if (!isCurrentActivation(activation) || !player.accepts(request) || player !in players) return@execute
            listOfNotNull(player.main, player.dummy).forEach {
                it.drawable?.setGradientColor(color, it.overlay.get()?.isShown != true)
            }
            player.updatePlayback()
        }
    }
}
