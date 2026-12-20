package dev.lackluster.mihelper.hook.rules.mitype

import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import org.luckypray.dexkit.query.enums.StringMatchType

object ChineseLowercase : BaseHooker() {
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
    private val metGetKeyData by lazy {
        val keyDataClass = clzGetKeyData ?: return@lazy null
        DexKit.findMethodWithCache("get_key_data") {
            matcher {
                declaredClass(keyDataClass.className, StringMatchType.Equals)
                paramTypes("char", "java.lang.String", "java.lang.String", "java.util.List", "java.lang.Integer", "boolean", "boolean", "java.lang.Float", "int")
            }
        }
    }
    private val metGetDisplayCharacter by lazy {
        DexKit.findMethodWithCache("get_display_character") {
            matcher {
                addUsingString("keyData", StringMatchType.Equals)
                addUsingString("shiftState", StringMatchType.Equals)
                paramTypes(null, "boolean", "boolean", null)
                returnType = "java.lang.String"
            }
        }
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.MiType.CHINESE_LOWERCASE.observe {
                updateSelfState(it)
            }
        )
        metGetKeyData
        metGetDisplayCharacter
    }

    override fun onStart() {
        metGetKeyData?.getMethodInstance(classLoader)?.hook {
            val key = getArg(0) as Char
            val mask = getArg(8) as Int
            // 只处理显式指定显示大小写和键码大小写的字母键，跳过使用默认值的布局。
            if ((key !in 'a'..'z' && key !in 'A'..'Z') || (mask and 0xC0) != 0 ||
                getArg(5) == getArg(6)
            ) {
                return@hook result(proceed())
            }
            val newArgs = args.toTypedArray()
            newArgs[5] = getArg(6)
            result(proceed(newArgs))
        }
        metGetDisplayCharacter?.getMethodInstance(classLoader)?.hook {
            // 动态绘制时复用原方法的 Shift 判断，保留原有的按键类型检查。
            if (getArg(1) != true || getArg(2) == true) return@hook result(proceed())
            val newArgs = args.toTypedArray()
            newArgs[2] = true
            result(proceed(newArgs))
        }
    }
}
