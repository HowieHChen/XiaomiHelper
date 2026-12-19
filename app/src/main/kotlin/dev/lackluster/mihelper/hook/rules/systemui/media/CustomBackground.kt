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

import android.app.WallpaperColors
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintSet
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.Scope
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.MediaControl.Shared
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.notification_item_bg_radius
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiIslandMediaViewBinderImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiMediaViewControllerImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getMediaViewHolderField
import dev.lackluster.mihelper.hook.rules.systemui.compat.ConstraintSetCompat
import dev.lackluster.mihelper.hook.rules.systemui.compat.PairCompat
import dev.lackluster.mihelper.hook.rules.systemui.media.CustomProgressBar.realSeekBar
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.ENUM_STYLE_CONTENT
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.clzMediaData
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.ctorColorScheme
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.defaultColorConfig
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.fldColorSchemeAccent1
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.fldColorSchemeAccent2
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.fldColorSchemeNeutral1
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.fldColorSchemeNeutral2
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.fldTonalPaletteAllShades
import dev.lackluster.mihelper.hook.rules.systemui.media.MediaControlBgFactory.getCachedWallpaperColor
import dev.lackluster.mihelper.hook.rules.systemui.media.bg.BgProcessor
import dev.lackluster.mihelper.hook.rules.systemui.media.bg.BlurredCoverProcessor
import dev.lackluster.mihelper.hook.rules.systemui.media.bg.CoverArtProcessor
import dev.lackluster.mihelper.hook.rules.systemui.media.bg.LinearGradientProcessor
import dev.lackluster.mihelper.hook.rules.systemui.media.bg.RadialGradientProcessor
import dev.lackluster.mihelper.hook.rules.systemui.media.data.MediaViewColorConfig
import dev.lackluster.mihelper.hook.rules.systemui.media.drawable.MediaControlBgDrawable
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.factory.getResId
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import androidx.core.view.isInvisible

object CustomBackground : BaseHooker() {
    override val supportsHotReload = true
    override val supportsRuntimeToggle = false

    private class BackgroundPreferences {
        var style: Int? = null
        var animation: Boolean? = null
        var blurRadius: Int? = null
        var allowReverse: Boolean? = null

        fun load(island: Boolean) {
            style = style ?: Shared.BG_STYLE.get(island).get()
            animation = animation ?: Shared.BG_COLOR_ANIM.get(island).get()
            blurRadius = blurRadius ?: Shared.BG_BLUR_RADIUS.get(island).get()
            allowReverse = allowReverse ?: Shared.BG_ALLOW_REVERSE.get(island).get()
        }

        fun save(state: MutableMap<String, Any?>, prefix: String) {
            state["${prefix}BackgroundStyle"] = style
            state["${prefix}BackgroundAnim"] = animation
            state["${prefix}BlurRadius"] = blurRadius
            state["${prefix}AllowReverse"] = allowReverse
        }

        fun restore(state: Map<*, *>, prefix: String) {
            style = state["${prefix}BackgroundStyle"] as? Int
            animation = state["${prefix}BackgroundAnim"] as? Boolean
            blurRadius = state["${prefix}BlurRadius"] as? Int
            allowReverse = state["${prefix}AllowReverse"] as? Boolean
        }

        fun createProcessor(): BgProcessor? {
            val animate = animation ?: return null
            return when (style) {
                1 -> CoverArtProcessor(useAnim = animate)
                2 -> BlurredCoverProcessor(blurRadius = checkNotNull(blurRadius), useAnim = animate)
                3 -> RadialGradientProcessor(useAnim = animate)
                4 -> LinearGradientProcessor(allowReverse = checkNotNull(allowReverse), useAnim = animate)
                else -> null
            }
        }
    }

    private val notificationPrefs = BackgroundPreferences()
    private val islandPrefs = BackgroundPreferences()
    internal val ncBackgroundStyle: Int? get() = notificationPrefs.style
    internal val diBackgroundStyle: Int? get() = islandPrefs.style

    private fun Class<*>.field(key: String) = resolve().optional(true).firstFieldOrNull { name = key }

    private class Host(val type: Class<*>, val processor: BgProcessor, val island: Boolean) {
        val holder = type.field("holder")?.toTyped<Any>()
        val dummyHolder = if (island) type.field("dummyHolder")?.toTyped<Any>() else null
        val context = type.field("context")?.toTyped<Context>()
        val mediaData = type.field("mediaData")?.toTyped<Any>()
        val artworkUpdated = type.field("isArtWorkUpdate")?.toTyped<Boolean>()
        val offset = if (island) type.field("mediaBgTransYOffset")?.toTyped<Float>() else null
        val hookId = if (island) "custom-background.island" else "custom-background.notification"
    }

    private var notificationHost: Host? = null
    private var islandHost: Host? = null
    private val artworkField by lazy { clzMediaData?.field("artwork")?.toTyped<Icon>() }
    private val packageField by lazy { clzMediaData?.field("packageName")?.toTyped<String>() }
    private val sameIcon by lazy {
        Icon::class.resolve().optional(true).firstMethodOrNull {
            name = "sameAs"
            parameters(Icon::class)
        }?.toTyped<Boolean>()
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private class Player(val owner: WeakReference<Any>, val island: Boolean) {
        // Surface mutations are confined to the main thread.
        var main: Surface? = null
        var dummy: Surface? = null

        fun restore() {
            main?.release()
            dummy?.release()
            main = null
            dummy = null
        }
    }

    // Reload snapshots may be collected from a different thread than the UI hooks.
    private val players = CopyOnWriteArrayList<Player>()
    @Volatile private var awaitingRebind = false

    override fun onInit() {
        notificationPrefs.load(false)
        islandPrefs.load(true)
        attach(MediaControlBgFactory)
        attach(AlwaysDark)
        attach(AmbientLight)
        updateSelfState(true)
    }

    override fun onSaveReloadState(): Any = hashMapOf<String, Any?>().apply {
        notificationPrefs.save(this, "nc")
        islandPrefs.save(this, "di")
        put("notificationOwners", players.filter { !it.island }.mapTo(ArrayList()) { it.owner })
        put("islandOwners", players.filter { it.island }.mapTo(ArrayList()) { it.owner })
    }

    override fun onRestoreReloadState(state: Any?) {
        val saved = state as? Map<*, *> ?: return
        notificationPrefs.restore(saved, "nc")
        islandPrefs.restore(saved, "di")
        restoreOwners(saved["notificationOwners"], island = false)
        restoreOwners(saved["islandOwners"], island = true)
    }

    private fun restoreOwners(state: Any?, island: Boolean) {
        (state as? List<*>)?.forEach {
            val owner = (it as? WeakReference<*>)?.get() ?: return@forEach
            players.add(Player(WeakReference(owner), island))
        }
    }

    override fun onStart() {
        awaitingRebind = session.isReload
        val nc = clzMiuiMediaViewControllerImpl
        val di = clzMiuiIslandMediaViewBinderImpl
        notificationHost = notificationPrefs.createProcessor()?.let { processor ->
            nc?.let { Host(it, processor, island = false).also(::hookPlayer) }
        }
        islandHost = islandPrefs.createProcessor()?.let { processor ->
            di?.let { Host(it, processor, island = true).also(::hookPlayer) }
        }
        islandHost?.let(::hookPullDown)
    }

    override fun onStop() {
        // Queue cleanup before the next generation posts its rebind. HostExecutor drops its own callbacks on reload.
        mainHandler.post {
            players.forEach(::releasePlayer)
        }
    }

    override fun onReloadReady() {
        onMain(post = true) {
            awaitingRebind = false
            players.forEach { player ->
                val host = if (player.island) islandHost else notificationHost
                val owner = player.owner.get()
                if (host == null || owner == null) releasePlayer(player)
                else bind(host, owner, skipIntro = true)
            }
        }
    }

    private fun onMain(post: Boolean = false, action: () -> Unit) {
        val activation = captureActivation()
        if (!isCurrentActivation(activation)) return
        if (!post && Looper.myLooper() == Looper.getMainLooper()) action()
        else mainHandler.post { if (isCurrentActivation(activation)) action() }
    }

    private fun playerFor(owner: Any) = players.firstOrNull { it.owner.get() === owner }

    private fun releasePlayer(player: Player) {
        if (players.remove(player)) player.restore()
    }

    private fun hookPlayer(host: Host) {
        val members = host.type.resolve().optional(true)
        members.firstMethodOrNull {
            name = "attach"
            parameterCount = if (host.island) 2 else 1
        }?.hook(id = "${host.hookId}.attach") {
            val value = proceed()
            val owner = thisObject
            if (owner != null) onMain { bind(host, owner) }
            result(value)
        }
        members.firstMethodOrNull {
            name = "detach"
            parameterCount = 0
        }?.hook(id = "${host.hookId}.detach") {
            val player = thisObject?.let(::playerFor)
            try {
                result(proceed())
            } finally {
                if (player != null) onMain { releasePlayer(player) }
            }
        }
        members.firstMethodOrNull {
            name = "bindMediaData"
            parameterCount = 1
        }?.hook(id = "${host.hookId}.bind-media") {
            val value = proceed()
            val owner = thisObject
            val media = getArg(0)
            if (owner != null) {
                val artworkChanged = host.artworkUpdated?.get(owner)
                onMain { bind(host, owner, media, artworkChanged) }
            }
            result(value)
        }
        members.firstMethodOrNull {
            name = "updateForegroundColors"
            parameterCount = if (host.island) 1 else 0
        }?.hook(id = "${host.hookId}.foreground") {
            val value = proceed()
            val owner = thisObject
            if (owner != null) {
                val target = if (host.island) getArg(0) else host.holder?.get(owner)
                onMain {
                    val player = playerFor(owner)
                    player?.main?.takeIf { it.holder === target }?.applyForeground()
                    player?.dummy?.takeIf { it.holder === target }?.applyForeground()
                }
            }
            result(value)
        }
    }

    private fun hookPullDown(host: Host) {
        val collector = $$"com.android.systemui.statusbar.notification.mediaisland.MiuiIslandMediaViewBinderImpl$attach$4$1"
            .toClassOrNull() ?: return
        val binder = collector.field("this$0")?.toTyped<Any>() ?: return
        collector.resolve().optional(true).firstMethodOrNull {
            name = "emit"
            parameterCount = 2
        }?.hook(id = "${host.hookId}.pull-down") {
            val value = proceed()
            val owner = binder.get(thisObject)
            val event = getArg(0) ?: return@hook result(value)
            val action = PairCompat.getFirst(event) as? String
            val data = PairCompat.getSecond(event) as? Bundle
            if (owner != null) onMain {
                val dummy = playerFor(owner)?.dummy ?: return@onMain
                when (action) {
                    "pull_down_type_start", "pull_down_type_finish" -> dummy.setPullDownOffset(0f)
                    "pull_down_type_update" -> dummy.setPullDownOffset(data?.getFloat("pull_down_action_offset_y") ?: 0f)
                }
            }
            result(value)
        }
    }

    private fun bind(
        host: Host, owner: Any, boundMedia: Any? = null, artworkChanged: Boolean? = null, skipIntro: Boolean = false,
    ) {
        val current = playerFor(owner)
        val holder = host.holder?.get(owner)
        if (holder == null) {
            current?.let(::releasePlayer)
            return
        }
        players.filter { it.owner.get() == null }.forEach(::releasePlayer)
        val player = current ?: Player(WeakReference(owner), host.island).also { players.add(it) }
        if (awaitingRebind) return

        val dummyHolder = host.dummyHolder?.get(owner)
        player.main = bindSurface(player.main, holder, host.island)
        player.dummy = bindSurface(player.dummy, dummyHolder, host.island)
        player.dummy?.setPullDownOffset(host.offset?.get(owner) ?: 0f)

        val media = host.mediaData?.get(owner) ?: boundMedia
        val context = host.context?.get(owner)
        val packageName = media?.let { packageField?.get(it) }
        val artwork = media?.let { artworkField?.get(it) }
        // A queued callback can see newer media. Its artwork flag belongs only to the original bind.
        val currentArtworkChanged = artworkChanged.takeIf { media === boundMedia }
        listOfNotNull(player.main, player.dummy).forEach { surface ->
            if (context == null || packageName == null) surface.clearArtwork()
            else if (!surface.hasRequestedArtwork(packageName, artwork, currentArtworkChanged)) {
                render(host, player, surface, context, packageName, artwork, skipIntro)
            }
        }
    }

    private fun bindSurface(current: Surface?, holder: Any?, island: Boolean): Surface? {
        if (current?.holder === holder) return current
        current?.release()
        holder ?: return null
        val field = if (island) "mediaBgView" else "mediaBg"
        val background = getMediaViewHolderField(field, island)?.get(holder) as? View ?: return null
        if (!island && background !is ImageView) return null
        return Surface(holder, background, island)
    }

    private class Tint(
        private val read: () -> ColorStateList?,
        private val write: (ColorStateList?) -> Unit,
    ) {
        private var original: ColorStateList? = null
        private var applied: ColorStateList? = null

        fun apply(color: ColorStateList) {
            val current = read()
            if (applied == null || current != applied) original = current
            applied = color
            write(color)
        }

        fun restore() {
            if (applied != null && read() == applied) write(original)
            applied = null
            original = null
        }
    }

    private class NotificationOutline(private val radiusId: Int) : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, view.resources.getDimension(radiusId))
        }
    }

    private class Surface(val holder: Any, val background: View, private val island: Boolean) {
        val taskTag = Any()
        var request = 0L
            private set
        private var requestedPackage: String? = null
        private var requestedArtwork: Icon? = null
        private var image: ImageView? = null
        private var drawable: MediaControlBgDrawable? = null
        private var originalVisibility: Int? = null
        private var colors: MediaViewColorConfig? = null
        private var pullDownOffset = 0f

        private fun field(name: String) = getMediaViewHolderField(name, island)?.get(holder)
        private fun textTint(name: String) = (field(name) as? TextView)?.let { view ->
            Tint({ view.textColors }, { color -> color?.let { view.setTextColor(it) } })
        }

        private val title = textTint("titleText")
        private val artist = textTint("artistText")
        private val timeTints = listOfNotNull(textTint("elapsedTimeView"), textTint("totalTimeView"))
        private val iconTints = (listOf("seamlessIcon") + (0..4).map { "action$it" })
            .mapNotNull { field(it) as? ImageView }
            .map { view -> Tint({ view.imageTintList }, { view.imageTintList = it }) }
        private val nativeSeekBar = field("seekBar") as? SeekBar
        private var coloredSeekBar: SeekBar? = null
        private var seekBarTints = emptyList<Tint>()

        fun hasRequestedArtwork(packageName: String, artwork: Icon?, artworkChanged: Boolean?): Boolean {
            val previous = requestedArtwork
            if (previous == null || artwork == null) {
                return previous == null && artwork == null && requestedPackage == packageName
            }
            if (previous === artwork) return true
            if (previous.type != artwork.type) return false
            return when (artwork.type) {
                Icon.TYPE_BITMAP, Icon.TYPE_ADAPTIVE_BITMAP -> artworkChanged == false
                Icon.TYPE_URI, Icon.TYPE_URI_ADAPTIVE_BITMAP -> previous.uri == artwork.uri
                Icon.TYPE_RESOURCE -> previous.resPackage == artwork.resPackage && previous.resId == artwork.resId
                else -> sameIcon?.invoke(previous, artwork) ?: (artworkChanged == false)
            }
        }

        fun beginRequest(packageName: String, artwork: Icon?): Long {
            requestedPackage = packageName
            requestedArtwork = artwork
            return ++request
        }

        fun applyForeground() {
            val config = colors ?: return
            val primary = ColorStateList.valueOf(config.textPrimary)
            title?.apply(primary)
            artist?.apply(ColorStateList.valueOf(config.textSecondary))
            iconTints.forEach { it.apply(primary) }
            timeTints.forEach { it.apply(primary) }

            val seekBar = holder.realSeekBar ?: nativeSeekBar
            if (coloredSeekBar !== seekBar) {
                seekBarTints.forEach(Tint::restore)
                coloredSeekBar = seekBar
                seekBarTints = seekBar?.let { view ->
                    listOf(
                        Tint({ view.thumbTintList }, { view.thumbTintList = it }),
                        Tint({ view.progressTintList }, { view.progressTintList = it }),
                        Tint({ view.progressBackgroundTintList }, { view.progressBackgroundTintList = it }),
                    )
                }.orEmpty()
            }
            seekBarTints.forEach { it.apply(primary) }
        }

        fun setPullDownOffset(offset: Float) {
            pullDownOffset = offset
            val overlay = image ?: return
            if (!island) return
            val height = background.height
            overlay.pivotY = 0f
            overlay.scaleY = if (height > 0) (height + offset) / height else 1f
        }

        private fun addOverlay(): ImageView? {
            val parent = background.parent as? ViewGroup ?: return null
            val index = parent.indexOfChild(background)
            if (index < 0 || background.id == View.NO_ID) return null
            val clone = ConstraintSetCompat.clone ?: return null
            val connect = ConstraintSetCompat.connect ?: return null
            val apply = ConstraintSetCompat.applyTo ?: return null
            val outline = if (island) background.outlineProvider else notificationOutline()
            val overlay = ImageView(background.context).apply {
                id = View.generateViewId()
                scaleType = ImageView.ScaleType.CENTER_CROP
                outlineProvider = outline
                clipToOutline = true
                if (!island && notificationPrefs.animation == true) setLayerType(View.LAYER_TYPE_HARDWARE, null)
            }
            try {
                parent.addView(overlay, index + 1, ViewGroup.LayoutParams(0, 0))
                val constraints = ConstraintSetCompat.ctorConstraintSet.newInstance()
                clone.invoke(constraints, parent)
                for (edge in intArrayOf(ConstraintSet.START, ConstraintSet.END, ConstraintSet.TOP, ConstraintSet.BOTTOM)) {
                    connect.invoke(constraints, overlay.id, edge, background.id, edge)
                }
                apply.invoke(constraints, parent)
            } catch (failure: Throwable) {
                if (overlay.parent === parent) parent.removeView(overlay)
                throw failure
            }
            return overlay
        }

        fun display(processor: BgProcessor, frame: Frame, skipIntro: Boolean): Boolean {
            val target = image ?: addOverlay() ?: return false
            image = target
            val existing = drawable
            val custom = existing ?: processor.createBackground(frame.artwork, frame.colors).apply {
                setResizeAnim(!island)
            }
            custom.setBounds(0, 0, frame.width, frame.height)
            drawable = custom
            target.setImageDrawable(custom)
            if (existing != null) custom.updateAlbumCover(frame.artwork, frame.colors, skipIntro || !target.isShown)
            // SystemUI keeps updating the original material underneath. Hide it while the custom frame is visible.
            if (!background.isInvisible) originalVisibility = background.visibility
            background.visibility = View.INVISIBLE
            if (island) setPullDownOffset(pullDownOffset)
            colors = frame.colors
            applyForeground()
            return true
        }

        private fun notificationOutline(): ViewOutlineProvider? {
            val radius = notification_item_bg_radius.takeIf { it != 0 }
                ?: background.context.getResId("notification_item_bg_radius", "dimen", Scope.SYSTEM_UI)
            return if (radius != 0) NotificationOutline(radius) else background.outlineProvider
        }

        fun clearArtwork() {
            if (requestedPackage == null && image == null) return
            ++request
            HostExecutor.cancel(taskTag)
            requestedPackage = null
            requestedArtwork = null
            image?.let { target ->
                target.setImageDrawable(null)
                (target.parent as? ViewGroup)?.removeView(target)
                originalVisibility?.let {
                    if (background.isInvisible) background.visibility = it
                }
            }
            image = null
            drawable = null
            originalVisibility = null
            colors = null
            title?.restore()
            artist?.restore()
            (iconTints + timeTints + seekBarTints).forEach(Tint::restore)
            seekBarTints = emptyList()
            coloredSeekBar = null
        }

        fun release() {
            runCatching(::clearArtwork).onFailure { e(it) { "Failed to restore a media background" } }
        }
    }

    private class Frame(val artwork: Drawable, val colors: MediaViewColorConfig, val width: Int, val height: Int)

    private fun render(
        host: Host, player: Player, surface: Surface, context: Context,
        packageName: String, artwork: Icon?, skipIntro: Boolean,
    ) {
        val activation = captureActivation()
        val request = surface.beginRequest(packageName, artwork)
        val width = surface.background.measuredWidth
        val height = surface.background.measuredHeight
        HostExecutor.execute(tag = surface.taskTag, backgroundTask = {
            runCatching { prepareFrame(host.processor, context, packageName, artwork, width, height) }
        }) { prepared ->
            if (!isCurrentActivation(activation) || request != surface.request) return@execute
            val owner = player.owner.get() ?: return@execute
            val currentHolder = when (surface) {
                player.main -> host.holder?.get(owner)
                player.dummy -> host.dummyHolder?.get(owner)
                else -> null
            }
            if (currentHolder !== surface.holder) return@execute
            val frame = prepared.onFailure { e(it) { "Failed to prepare a custom media background" } }.getOrNull()
            val displayed = frame != null && runCatching { surface.display(host.processor, frame, skipIntro) }
                .onFailure { e(it) { "Failed to display a custom media background" } }.getOrDefault(false)
            if (!displayed) surface.clearArtwork()
        }
    }

    private fun prepareFrame(
        processor: BgProcessor, context: Context, packageName: String, artwork: Icon?, measuredWidth: Int, measuredHeight: Int,
    ): Frame? {
        val cover = artwork?.let { runCatching { it.loadDrawable(context) }.getOrNull() }
        val source = cover ?: runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
            ?: return null
        val width = measuredWidth.takeIf { it > 0 } ?: source.intrinsicWidth.coerceAtLeast(1)
        val height = measuredHeight.takeIf { it > 0 } ?: source.intrinsicHeight.coerceAtLeast(1)
        val colors = runCatching {
            val wallpaper = (if (cover != null) context.getCachedWallpaperColor(artwork) else null)
                ?: WallpaperColors.fromDrawable(source)
            getColors(processor, source, wallpaper)
        }.getOrDefault(defaultColorConfig)
        val processed = processor.processAlbumCover(source, colors, context, width, height)
        return Frame(processed, colors, width, height)
    }

    private fun getColors(processor: BgProcessor, artwork: Drawable, wallpaper: WallpaperColors): MediaViewColorConfig {
        val scheme = ctorColorScheme?.newInstance(wallpaper, true, ENUM_STYLE_CONTENT) ?: return defaultColorConfig
        val shades = fldTonalPaletteAllShades ?: return defaultColorConfig
        val palettes = listOf(fldColorSchemeNeutral1, fldColorSchemeNeutral2, fldColorSchemeAccent1, fldColorSchemeAccent2)
            .map { field ->
                val palette = field?.get(scheme) ?: return defaultColorConfig
                val colors = shades.get(palette) ?: return defaultColorConfig
                if (colors.size < 10 || colors.any { it == null }) return defaultColorConfig
                colors.filterNotNull()
            }
        return processor.convertToColorConfig(artwork, palettes[0], palettes[1], palettes[2], palettes[3])
    }
}
