package dev.lackluster.mihelper.hook.rules.mitype

import dev.lackluster.mihelper.data.Scope
import dev.lackluster.mihelper.hook.base.ContextAwareHooker
import dev.lackluster.mihelper.hook.base.ContextScope

object ResourcesUtils : ContextAwareHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override val targetPackage: String
        get() = Scope.MI_TYPE

    var ic_key_space = 0
    var ic_key_space_number = 0

    override fun ContextScope.onReady() {
        ic_key_space_number = "ic_key_space_number".toDrawableId()
        ic_key_space = "ic_key_space".toDrawableId()
    }
}
