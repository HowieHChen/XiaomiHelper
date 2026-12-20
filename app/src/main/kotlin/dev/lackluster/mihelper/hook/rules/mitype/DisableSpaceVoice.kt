package dev.lackluster.mihelper.hook.rules.mitype

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.mitype.ResourcesUtils.ic_key_space
import dev.lackluster.mihelper.hook.rules.mitype.ResourcesUtils.ic_key_space_number
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import org.luckypray.dexkit.query.enums.StringMatchType

object DisableSpaceVoice : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private val clzGetKeyData by lazy {
        DexKit.findClassWithCache("get_key_data") {
            matcher {
                addUsingString("⌫", StringMatchType.Equals)
                addUsingString("←", StringMatchType.Equals)
                addUsingString("→", StringMatchType.Equals)
            }
        }
    }
    private val metCreateSpaceKey by lazy {
        val keyDataClass = clzGetKeyData ?: return@lazy null
        DexKit.findMethodWithCache("mitype_create_space_key") {
            matcher {
                declaredClass(keyDataClass.className, StringMatchType.Equals)
                addUsingString("label", StringMatchType.Equals)
                paramTypes("java.lang.String", "float", "java.lang.Integer")
            }
        }
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.MiType.DISABLE_SPACE_VOICE.observe {
                updateSelfState(it)
            }
        )
        metCreateSpaceKey
    }

    override fun onStart() {
        metCreateSpaceKey?.getMethodInstance(classLoader)?.hook {
            if (ic_key_space == 0 || getArg(2) != ic_key_space) {
                return@hook result(proceed())
            }

            val newArgs = args.toTypedArray()
            newArgs[2] = ic_key_space_number.takeIf { it != 0 }
            result(proceed(newArgs))
        }
    }
}
