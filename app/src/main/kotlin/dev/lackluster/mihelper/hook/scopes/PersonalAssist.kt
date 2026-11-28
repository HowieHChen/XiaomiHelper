package dev.lackluster.mihelper.hook.scopes

import dev.lackluster.mihelper.hook.base.StaticHooker
import dev.lackluster.mihelper.hook.rules.personalassist.CustomizePadding
import dev.lackluster.mihelper.hook.rules.personalassist.ForceColorScheme
import dev.lackluster.mihelper.hook.rules.personalassist.ResourcesUtils

object PersonalAssist : StaticHooker() {
    override val requireDexKit: Boolean = true

    override fun onInit() {
        attach(ResourcesUtils)
        attach(CustomizePadding)
        attach(ForceColorScheme)
    }
}