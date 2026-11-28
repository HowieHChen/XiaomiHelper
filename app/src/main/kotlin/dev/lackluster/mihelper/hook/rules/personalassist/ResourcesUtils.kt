package dev.lackluster.mihelper.hook.rules.personalassist

import dev.lackluster.mihelper.data.Scope
import dev.lackluster.mihelper.hook.base.ContextAwareHooker
import dev.lackluster.mihelper.hook.base.ContextScope

object ResourcesUtils : ContextAwareHooker() {
    override val targetPackage: String
        get() = Scope.PERSONAL_ASSIST

    var pa_home_content_width_padding_horizontal = 0
        private set
    var pa_content_width_ratio = 0
        private set
    var pa_cell_padding = 0
        private set
    var cell_header = 0
        private set

    override fun ContextScope.onReady() {
        pa_home_content_width_padding_horizontal = "pa_home_content_width_padding_horizontal".toDimenId()
        pa_content_width_ratio = "pa_content_width_ratio".toDimenId()
        pa_cell_padding = "pa_cell_padding".toDimenId()
        cell_header = "cell_header".toId()

    }
}
