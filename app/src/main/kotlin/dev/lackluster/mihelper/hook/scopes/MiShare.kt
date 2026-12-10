package dev.lackluster.mihelper.hook.scopes

import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.mishare.AddAlwaysOption
import dev.lackluster.mihelper.hook.rules.mishare.AddAlwaysOptionUi

object MiShare : BaseHooker() {
    override val supportsHotReload = true
    override val supportsRuntimeToggle = true

    override fun onInit() {
        attach(AddAlwaysOption)
        attach(AddAlwaysOptionUi)
    }
}
