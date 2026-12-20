package dev.lackluster.mihelper.hook.scopes

import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.mitype.ChineseLowercase
import dev.lackluster.mihelper.hook.rules.mitype.DisableSpaceVoice
import dev.lackluster.mihelper.hook.rules.mitype.ResourcesUtils

object MiType : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override val requireDexKit: Boolean = true

    override fun onInit() {
        attach(ResourcesUtils)
        attach(ChineseLowercase)
        attach(DisableSpaceVoice)
    }
}