package dev.lackluster.mihelper.hook.rules.music

import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

object DisableUpdateCheck : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.Music.BLOCK_UPDATE.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "com.tencent.qqmusiclite.activity.main.viewmodel.MainActivityViewModel".toClassOrNull()?.apply {
            resolve().firstFieldOrNull {
                name = "hasCheckUpdate"
                modifiers(Modifiers.STATIC)
            }?.set(true)
        }
        "com.tencent.qqmusiclite.business.update.UpdateInfo".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "isNeedUpdate"
            }?.hook {
                result(false)
            }
        }
    }
}
