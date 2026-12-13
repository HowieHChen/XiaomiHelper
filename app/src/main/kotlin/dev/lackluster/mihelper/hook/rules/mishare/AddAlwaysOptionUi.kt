@file:Suppress("DiscouragedApi")

package dev.lackluster.mihelper.hook.rules.mishare

import android.content.Context
import android.os.Bundle
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.utils.MLog
import org.luckypray.dexkit.query.enums.StringMatchType

object AddAlwaysOptionUi : BaseHooker() {
    override val supportsHotReload = true
    override val supportsRuntimeToggle = true
    override val requireDexKit = true

    private val settingsFragment by lazy {
        DexKit.findClassWithCache("mishare_settings_fragment") {
            matcher {
                addUsingString(MiShareState.PREFERENCE_KEY, StringMatchType.Equals)
            }
        }
    }

    private val switchHelper by lazy {
        DexKit.findClassWithCache("mishare_switch_helper") {
            matcher {
                addUsingString("MiShareSwitchHelper", StringMatchType.Equals)
            }
        }
    }

    private val tileHelper by lazy {
        DexKit.findClassWithCache("mishare_tile_helper") {
            matcher {
                addUsingString("MiShareTileServiceL", StringMatchType.Equals)
            }
        }
    }

    override fun onInit() {
        var previousEnabled = false
        registerDisposeCleanup(
            Preferences.MiShare.ADD_ALWAYS_OPTION.observe { enabled ->
                updateSelfState(enabled)
                if (previousEnabled && !enabled) {
                    val context = MiShareState.appContext(classLoader)
                    MiShareState.setAlwaysSelected(context, false)
                    if (MiShareState.switchStatus(context) == 2) {
                        setSwitchState(2)
                    }
                }
                previousEnabled = enabled
            }
        )
        settingsFragment
        switchHelper
        tileHelper
    }

    override fun onStart() {
        settingsFragment?.getInstance(classLoader)?.let { clz ->
            clz.declaredMethods.firstOrNull {
                it.name == "g2" && it.parameterCount == 2 &&
                    it.parameterTypes[0] == Bundle::class.java &&
                    it.parameterTypes[1] == String::class.java
            }?.hook {
                val original = proceed()
                injectEntries(thisObject)
                result(original)
            }
            clz.declaredMethods.firstOrNull {
                it.name == "B3" && it.parameterCount == 0
            }?.hook {
                val original = proceed()
                applySelection(thisObject)
                result(original)
            }
            clz.declaredMethods.firstOrNull {
                it.name == "g" && it.parameterCount == 2
            }?.hook {
                val key = preferenceKey(getArg(0))
                val value = getArg(1) as? String
                if (key != MiShareState.PREFERENCE_KEY) {
                    result(proceed())
                } else {
                    MLog.i { "MiShare preference change key=$key value=$value" }
                    val context = (thisObject as? Any)?.fragmentContext()
                        ?: MiShareState.appContext(classLoader)
                    if (value == MiShareState.ALWAYS_VALUE) {
                        MiShareState.setAlwaysSelected(context, true)
                        setSwitchState(2)
                        result(true)
                    } else {
                        MiShareState.setAlwaysSelected(context, false)
                        result(proceed())
                    }
                }
            }
        } ?: MLog.w { "MiShare settings fragment not found" }

        switchHelper?.getInstance(classLoader)?.let { clz ->
            clz.declaredMethods.firstOrNull {
                it.name == "a" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            }?.hook {
                val state = getArg(0) as? Int
                if (state != 2) {
                    MiShareState.setAlwaysSelected(MiShareState.appContext(classLoader), false)
                }
                result(proceed())
            }
            clz.declaredMethods.firstOrNull {
                it.name == "d" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            }?.hook {
                val state = getArg(0) as? Int
                val context = MiShareState.appContext(classLoader)
                if (state == 1 && MiShareState.isAlwaysSelected(context)) {
                    // 断网、服务重启等系统自动降级时保持“所有人（始终）”
                    MLog.i { "Keep always option, skip switch status 1" }
                    result(null)
                } else {
                    if (state != 2) {
                        MiShareState.setAlwaysSelected(context, false)
                    }
                    result(proceed())
                }
            }
        } ?: MLog.w { "MiShare switch helper not found" }

        tileHelper?.getInstance(classLoader)?.let { clz ->
            clz.declaredMethods.firstOrNull {
                it.name == "b" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Boolean::class.javaPrimitiveType
            }?.hook {
                val context = (thisObject as? Any)?.contextField()
                    ?: MiShareState.appContext(classLoader)
                MiShareState.setAlwaysSelected(context, false)
                result(proceed())
            }
        } ?: MLog.w { "MiShare tile helper not found" }
    }

    private fun injectEntries(fragment: Any?) {
        val pref = findPreference(fragment)
        if (pref == null) return
        val context = fragment?.fragmentContext() ?: MiShareState.appContext(classLoader) ?: return
        val entries = arrayOf<CharSequence>(
            hostString(context, "switch_mode_sameaccount", "From this account"),
            hostString(context, "switch_mode_all", "From anyone (for 10 mins)", 10),
            if (isChinese(context)) "所有人（始终）" else "Everyone (always)",
            hostString(context, "switch_mode_close_os3", "Off")
        )
        val values = arrayOf<CharSequence>(
            MiShareState.SAME_ACCOUNT_VALUE,
            MiShareState.ALL_DEVICE_VALUE,
            MiShareState.ALWAYS_VALUE,
            MiShareState.CLOSE_VALUE
        )
        val setEntries = pref.javaClass.methods.firstOrNull {
            (it.name == "G1" || it.name == "setEntries") && it.parameterCount == 1
        }
        val setEntryValues = pref.javaClass.methods.firstOrNull {
            (it.name == "H1" || it.name == "setEntryValues") && it.parameterCount == 1
        }
        if (setEntries == null || setEntryValues == null) {
            MLog.w { "MiShare DropDownPreference setters not found" }
            return
        }
        setEntries.invoke(pref, entries as Any)
        setEntryValues.invoke(pref, values as Any)
        applySelection(fragment)
    }

    private fun applySelection(fragment: Any?) {
        val pref = findPreference(fragment) ?: return
        val context = fragment?.fragmentContext() ?: MiShareState.appContext(classLoader) ?: return
        val status = MiShareState.switchStatus(context)
        if (status == -1) return
        val value = when {
            status == 2 && MiShareState.isAlwaysSelected(context) -> MiShareState.ALWAYS_VALUE
            status == 2 -> MiShareState.ALL_DEVICE_VALUE
            status == 1 -> MiShareState.SAME_ACCOUNT_VALUE
            else -> MiShareState.CLOSE_VALUE
        }
        pref.javaClass.methods.firstOrNull {
            it.name == "setValue" && it.parameterCount == 1
        }?.invoke(pref, value)
    }

    private fun preferenceKey(pref: Any?): String? = runCatching {
        pref?.javaClass?.methods?.firstOrNull {
            (it.name == "T" || it.name == "getKey") && it.parameterCount == 0
        }?.invoke(pref) as? String
    }.getOrNull()

    private fun setSwitchState(state: Int) {
        runCatching {
            switchHelper?.getInstance(classLoader)?.declaredMethods?.firstOrNull {
                it.name == "a" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            }?.apply { isAccessible = true }?.invoke(null, state)
        }
    }

    private fun findPreference(fragment: Any?): Any? {
        if (fragment == null) return null
        val byMethod = runCatching {
            fragment.javaClass.methods.firstOrNull {
                it.name == "findPreference" && it.parameterCount == 1
            }?.invoke(fragment, MiShareState.PREFERENCE_KEY)
        }.getOrNull()
        if (byMethod != null) return byMethod
        return runCatching {
            generateSequence(fragment.javaClass) { it.superclass }
                .flatMap { it.declaredFields.asSequence() }
                .firstOrNull { it.type.name == "miuix.preference.DropDownPreference" }
                ?.apply { isAccessible = true }
                ?.get(fragment)
        }.getOrNull()
    }

    private fun hostString(context: Context, name: String, fallback: String, vararg args: Any): String {
        val id = context.resources.getIdentifier(name, "string", context.packageName)
        return if (id != 0) {
            if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
        } else {
            fallback
        }
    }

    private fun isChinese(context: Context): Boolean =
        context.resources.configuration.locales[0].language.startsWith("zh")
}
