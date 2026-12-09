package dev.lackluster.mihelper.hook.rules.mishare

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.utils.MLog
import org.luckypray.dexkit.query.enums.StringMatchType

object AlwaysOn : BaseHooker() {
    override val supportsHotReload = true
    override val supportsRuntimeToggle = true
    override val requireDexKit = true

    private val autoCloseClass by lazy {
        DexKit.findClassWithCache("mishare_auto_close") {
            matcher {
                addUsingString("AutoClose", StringMatchType.Equals)
                addUsingString("stopAdvertAll timeout. try stop ", StringMatchType.StartsWith)
            }
        }
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.MiShare.NO_AUTO_OFF.observe {
                updateSelfState(it)
            }
        )
        autoCloseClass
    }

    override fun onStart() {
        val clz = autoCloseClass?.getInstance(classLoader)
        if (clz == null) {
            MLog.w { "MiShare AutoClose class not found" }
            return
        }
        val hookF = clz.declaredMethods.firstOrNull {
            it.name == "f" && it.parameterCount == 0
        }
        val hookD = clz.declaredMethods.firstOrNull {
            it.name == "d" && it.parameterCount == 0
        }
        if (hookF == null || hookD == null) {
            MLog.w { "MiShare AutoClose methods not found: f=${hookF != null}, d=${hookD != null}" }
        }
        hookF?.hook { result(null) }
        hookD?.hook { result(null) }
        clz.declaredMethods.firstOrNull {
            it.name == "h" && it.parameterCount == 0
        }?.hook { result(null) }
    }
}
