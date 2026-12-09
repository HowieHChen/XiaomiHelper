package dev.lackluster.mihelper.hook.rules.mishare

import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.DexKit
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
        hookF?.hook {
            val context = (thisObject as? Any)?.contextField() ?: MiShareState.appContext(classLoader)
            val always = MiShareState.isAlwaysOn(context)
            MLog.i { "MiShare AutoClose f always=$always" }
            if (always) result(null) else result(proceed())
        }
        hookD?.hook {
            val context = (thisObject as? Any)?.contextField() ?: MiShareState.appContext(classLoader)
            val always = MiShareState.isAlwaysOn(context)
            MLog.i { "MiShare AutoClose d always=$always" }
            if (always) result(null) else result(proceed())
        }
        clz.declaredMethods.firstOrNull {
            it.name == "h" && it.parameterCount == 0
        }?.hook {
            val context = (thisObject as? Any)?.contextField() ?: MiShareState.appContext(classLoader)
            if (MiShareState.isAlwaysOn(context)) result(null) else result(proceed())
        }
    }
}
