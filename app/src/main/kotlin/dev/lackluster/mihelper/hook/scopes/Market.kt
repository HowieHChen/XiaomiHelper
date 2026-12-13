package dev.lackluster.mihelper.hook.scopes

import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.market.AdBlocker
import dev.lackluster.mihelper.hook.rules.market.BlockUpdateDialog
import dev.lackluster.mihelper.hook.rules.market.DisableCustomizeIcon
import dev.lackluster.mihelper.hook.rules.market.HideAppSecurity
import dev.lackluster.mihelper.hook.rules.market.HideTabItem
import dev.lackluster.mihelper.hook.rules.market.SkipSplash
import dev.lackluster.mihelper.utils.MLog

object Market : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private const val TAG = "Market"

    override fun onInit() {
        attachSafely(SkipSplash)
        attachSafely(DisableCustomizeIcon)
        attachSafely(HideAppSecurity)
        attachSafely(AdBlocker)
        attachSafely(BlockUpdateDialog)
        attachSafely(HideTabItem)
    }

    /**
     * 单条规则在 onStart 中的反射/解析失败不应中断整棵树的挂载。
     * attach 自身已回滚失败节点，这里只隔离异常并保留其余规则。
     */
    private fun attachSafely(hooker: BaseHooker) {
        try {
            attach(hooker)
        } catch (t: Throwable) {
            MLog.e(TAG, t = t) { "Skip ${hooker.hookerName}: ${t.message}" }
        }
    }
}