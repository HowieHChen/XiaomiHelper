package dev.lackluster.mihelper.hook.scopes

import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.mishare.AlwaysOn
import dev.lackluster.mihelper.hook.rules.mishare.AlwaysOnOption

object MiShare : BaseHooker() {
    override val supportsHotReload = true
    override val supportsRuntimeToggle = true

    override fun onInit() {
        attach(AlwaysOn)
        attach(AlwaysOnOption)
    }
}
