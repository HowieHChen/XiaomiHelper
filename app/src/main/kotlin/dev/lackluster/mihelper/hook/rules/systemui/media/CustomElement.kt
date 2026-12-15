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

package dev.lackluster.mihelper.hook.rules.systemui.media

import android.util.TypedValue
import android.widget.TextView
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.MediaControl.NotifCenter
import dev.lackluster.mihelper.data.preference.Preferences.SystemUI.MediaControl.Shared
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.clzMiuiMediaNotificationControllerImpl
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils.getMediaViewHolderField
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.toTyped

object CustomElement : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = false

    private var ncAlbum: Int? = null
    private var ncAlbumShadow: Boolean? = null
    private var albumFlip: Boolean? = null

    private var ncModifyTextSize: Boolean? = null
    private var ncTitleSize: Float? = null
    private var ncArtistSize: Float? = null
    private var ncTimeSize: Float? = null

    private var diModifyTextSize: Boolean? = null
    private var diTitleSize: Float? = null
    private var diArtistSize: Float? = null
    private var diTimeSize: Float? = null

    private val ncTitleText by lazy {
        getMediaViewHolderField("titleText", false)?.toTyped<TextView>()
    }
    private val ncArtistText by lazy {
        getMediaViewHolderField("artistText", false)?.toTyped<TextView>()
    }
    private val ncElapsedTimeView by lazy {
        getMediaViewHolderField("elapsedTimeView", false)?.toTyped<TextView>()
    }
    private val ncTotalTimeView by lazy {
        getMediaViewHolderField("totalTimeView", false)?.toTyped<TextView>()
    }
    private val diTitleText by lazy {
        getMediaViewHolderField("titleText", true)?.toTyped<TextView>()
    }
    private val diArtistText by lazy {
        getMediaViewHolderField("artistText", true)?.toTyped<TextView>()
    }
    private val diElapsedTimeView by lazy {
        getMediaViewHolderField("elapsedTimeView", true)?.toTyped<TextView>()
    }
    private val diTotalTimeView by lazy {
        getMediaViewHolderField("totalTimeView", true)?.toTyped<TextView>()
    }

    override fun onInit() {
        ncAlbum = ncAlbum ?: Shared.LYT_ALBUM.notif.get()
        ncAlbumShadow = ncAlbumShadow ?: NotifCenter.ELM_ALBUM_SHADOW.get()
        albumFlip = albumFlip ?: Shared.ELM_ALBUM_FLIP.get()

        ncModifyTextSize = ncModifyTextSize ?: Shared.ELM_CUSTOM_TEXT_SIZE.notif.get()
        ncTitleSize = ncTitleSize ?: Shared.ELM_TITLE_SIZE.notif.get()
        ncArtistSize = ncArtistSize ?: Shared.ELM_ARTIST_SIZE.notif.get()
        ncTimeSize = ncTimeSize ?: Shared.ELM_TIME_SIZE.notif.get()

        diModifyTextSize = diModifyTextSize ?: Shared.ELM_CUSTOM_TEXT_SIZE.island.get()
        diTitleSize = diTitleSize ?: Shared.ELM_TITLE_SIZE.island.get()
        diArtistSize = diArtistSize ?: Shared.ELM_ARTIST_SIZE.island.get()
        diTimeSize = diTimeSize ?: Shared.ELM_TIME_SIZE.island.get()

        updateSelfState(true)
    }

    override fun onSaveReloadState(): Any = hashMapOf(
        "ncAlbum" to ncAlbum,
        "ncAlbumShadow" to ncAlbumShadow,
        "albumFlip" to albumFlip,
        "ncModifyTextSize" to ncModifyTextSize,
        "ncTitleSize" to ncTitleSize,
        "ncArtistSize" to ncArtistSize,
        "ncTimeSize" to ncTimeSize,
        "diModifyTextSize" to diModifyTextSize,
        "diTitleSize" to diTitleSize,
        "diArtistSize" to diArtistSize,
        "diTimeSize" to diTimeSize,
    )

    override fun onRestoreReloadState(state: Any?) {
        val config = state as? Map<*, *> ?: return
        ncAlbum = config["ncAlbum"] as? Int
        ncAlbumShadow = config["ncAlbumShadow"] as? Boolean
        albumFlip = config["albumFlip"] as? Boolean
        ncModifyTextSize = config["ncModifyTextSize"] as? Boolean
        ncTitleSize = config["ncTitleSize"] as? Float
        ncArtistSize = config["ncArtistSize"] as? Float
        ncTimeSize = config["ncTimeSize"] as? Float
        diModifyTextSize = config["diModifyTextSize"] as? Boolean
        diTitleSize = config["diTitleSize"] as? Float
        diArtistSize = config["diArtistSize"] as? Float
        diTimeSize = config["diTimeSize"] as? Float
    }

    override fun onStart() {
        if (ncAlbumShadow == false && ncAlbum != 2) {
            "com.android.systemui.statusbar.notification.utils.NotificationUtil".toClassOrNull()?.apply {
                resolve().firstMethodOrNull {
                    name = "applyViewShadowForMediaAlbum"
                }?.hook(id = "media-custom-element.album-shadow") {
                    result(null)
                }
            }
        }
        if (albumFlip == false) {
            "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaAlbumAnimationUtils".toClassOrNull()?.apply {
                resolve().firstMethodOrNull {
                    name = "startFlipAnimation"
                }?.hook(id = "media-custom-element.album-flip") {
                    val newArgs = args.toTypedArray()
                    newArgs[2] = false
                    result(proceed(newArgs))
                }
            }
        }
        if (ncModifyTextSize == true) {
            val titleSize = checkNotNull(ncTitleSize)
            val artistSize = checkNotNull(ncArtistSize)
            val timeSize = checkNotNull(ncTimeSize)
            clzMiuiMediaNotificationControllerImpl?.apply {
                val fldMediaViewHolder = resolve().firstFieldOrNull {
                    name = "mediaViewHolder"
                }?.toTyped<Any>()
                resolve().firstMethodOrNull {
                    name {
                        it.startsWith("updateLayout")
                    }
                }?.hook(id = "media-custom-element.notification-text-size") {
                    val ori = proceed()
                    val mediaViewHolder = fldMediaViewHolder?.get(thisObject)
                    if (mediaViewHolder != null) {
                        val titleText = ncTitleText?.get(mediaViewHolder)
                        val artistText = ncArtistText?.get(mediaViewHolder)
                        val elapsedTimeView = ncElapsedTimeView?.get(mediaViewHolder)
                        val totalTimeView = ncTotalTimeView?.get(mediaViewHolder)
                        titleText?.setTextSize(TypedValue.COMPLEX_UNIT_SP, titleSize)
                        artistText?.setTextSize(TypedValue.COMPLEX_UNIT_SP, artistSize)
                        elapsedTimeView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, timeSize)
                        totalTimeView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, timeSize)
                    }
                    result(ori)
                }
            }
        }
        if (diModifyTextSize == true) {
            val titleSize = checkNotNull(diTitleSize)
            val artistSize = checkNotNull(diArtistSize)
            val timeSize = checkNotNull(diTimeSize)
            $$"com.android.systemui.statusbar.notification.mediaisland.MiuiIslandMediaViewHolder$Companion".toClassOrNull()?.apply {
                resolve().firstMethodOrNull {
                    name = "create"
                }?.hook(id = "media-custom-element.island-text-size") {
                    val ori = proceed()
                    val titleText = diTitleText?.get(ori)
                    val artistText = diArtistText?.get(ori)
                    val elapsedTimeView = diElapsedTimeView?.get(ori)
                    val totalTimeView = diTotalTimeView?.get(ori)
                    titleText?.setTextSize(TypedValue.COMPLEX_UNIT_SP, titleSize)
                    artistText?.setTextSize(TypedValue.COMPLEX_UNIT_SP, artistSize)
                    elapsedTimeView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, timeSize)
                    totalTimeView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, timeSize)
                    result(ori)
                }
            }
        }
    }
}
