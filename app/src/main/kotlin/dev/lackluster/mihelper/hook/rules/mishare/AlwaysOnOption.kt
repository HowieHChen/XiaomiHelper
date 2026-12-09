@file:Suppress("DiscouragedApi")

package dev.lackluster.mihelper.hook.rules.mishare

import android.content.Context
import android.os.Bundle
import android.provider.Settings
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.utils.MLog
import org.luckypray.dexkit.query.enums.StringMatchType

object AlwaysOnOption : BaseHooker() {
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
        settingsFragment
        switchHelper
        tileHelper
    }

    override fun onStart() {
        settingsFragment?.getInstance(classLoader)?.let { clz ->
            clz.resolve().firstMethodOrNull {
                name = "g2"
                parameters(Bundle::class, String::class)
            }?.hook {
                val original = proceed()
                injectEntries(thisObject)
                result(original)
            }
            clz.resolve().firstMethodOrNull {
                name = "B3"
                parameterCount = 0
                returnType = "void"
            }?.hook {
                val original = proceed()
                applySelection(thisObject)
                result(original)
            }
            clz.resolve().firstMethodOrNull {
                name = "q3"
                parameters(String::class)
            }?.hook {
                val value = getArg(0) as? String
                val context = (thisObject as? Any)?.fragmentContext()
                    ?: MiShareState.appContext(classLoader)
                MiShareState.setAlwaysOn(context, value == MiShareState.ALWAYS_VALUE)
                result(proceed())
            }
        } ?: MLog.w { "MiShare settings fragment not found" }

        switchHelper?.getInstance(classLoader)?.let { clz ->
            clz.resolve().firstMethodOrNull {
                name = "a"
                parameters(Int::class)
                returnType = "void"
            }?.hook {
                val state = getArg(0) as? Int
                if (state != 2) {
                    MiShareState.setAlwaysOn(MiShareState.appContext(classLoader), false)
                }
                result(proceed())
            }
            clz.resolve().firstMethodOrNull {
                name = "d"
                parameters(Int::class)
                returnType = "void"
            }?.hook {
                val state = getArg(0) as? Int
                if (state != 2) {
                    MiShareState.setAlwaysOn(MiShareState.appContext(classLoader), false)
                }
                result(proceed())
            }
        } ?: MLog.w { "MiShare switch helper not found" }

        tileHelper?.getInstance(classLoader)?.let { clz ->
            clz.resolve().firstMethodOrNull {
                name = "b"
                parameters(Boolean::class)
                returnType = "void"
            }?.hook {
                val context = (thisObject as? Any)?.contextField()
                    ?: MiShareState.appContext(classLoader)
                MiShareState.setAlwaysOn(context, false)
                result(proceed())
            }
        } ?: MLog.w { "MiShare tile helper not found" }
    }

    private fun injectEntries(fragment: Any?) {
        val pref = findPreference(fragment) ?: return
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
        val status = runCatching {
            Settings.System.getInt(context.contentResolver, MiShareState.SWITCH_STATUS_KEY, -1)
        }.getOrDefault(-1)
        if (status == -1) return
        val value = when {
            status == 2 && MiShareState.isAlwaysOn(context) -> MiShareState.ALWAYS_VALUE
            status == 2 -> MiShareState.ALL_DEVICE_VALUE
            status == 1 -> MiShareState.SAME_ACCOUNT_VALUE
            else -> MiShareState.CLOSE_VALUE
        }
        pref.javaClass.methods.firstOrNull {
            it.name == "setValue" && it.parameterCount == 1
        }?.invoke(pref, value)
    }

    private fun findPreference(fragment: Any?): Any? {
        if (fragment == null) return null
        return runCatching {
            fragment.javaClass.methods.firstOrNull {
                it.name == "findPreference" && it.parameterCount == 1
            }?.invoke(fragment, MiShareState.PREFERENCE_KEY)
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
