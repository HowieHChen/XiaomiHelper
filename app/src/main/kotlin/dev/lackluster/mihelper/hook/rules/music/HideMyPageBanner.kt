package dev.lackluster.mihelper.hook.rules.music

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

object HideMyPageBanner: BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.Music.HIDE_MY_BANNER.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "com.tencent.qqmusiclite.fragment.my.MyViewModel".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "getMyBannerCard"
            }?.hook {
                result(null)
            }
        }
    }
}