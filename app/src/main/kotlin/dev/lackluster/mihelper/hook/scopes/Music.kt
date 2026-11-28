package dev.lackluster.mihelper.hook.scopes

import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.music.AdBlocker
import dev.lackluster.mihelper.hook.rules.music.HideBottomTab
import dev.lackluster.mihelper.hook.rules.music.HideFavNum
import dev.lackluster.mihelper.hook.rules.music.HideListenCount
import dev.lackluster.mihelper.hook.rules.music.HideMyPageElement
import dev.lackluster.mihelper.hook.rules.music.SkipSplash

object Music : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        attach(SkipSplash)
        attach(AdBlocker)
        return
        attach(HideBottomTab)
        attach(HideMyPageElement)
        attach(HideFavNum)
        attach(HideListenCount)
    }
}
