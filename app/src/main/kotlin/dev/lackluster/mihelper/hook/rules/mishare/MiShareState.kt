package dev.lackluster.mihelper.hook.rules.mishare

import android.content.Context
import android.provider.Settings
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.utils.MLog

internal object MiShareState {
    const val ALWAYS_ON_KEY = "mishare_switch_always_on"
    const val SWITCH_STATUS_KEY = "mishare_switch_status"
    const val PREFERENCE_KEY = "pref_key_enable_xiaomi_transfer_lyra"
    const val SAME_ACCOUNT_VALUE = "receive_same_account"
    const val ALL_DEVICE_VALUE = "receive_all_device"
    const val ALWAYS_VALUE = "receive_all_device_always"
    const val CLOSE_VALUE = "receive_close"

    fun isAlwaysOn(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            Settings.System.getInt(context.contentResolver, ALWAYS_ON_KEY, 0) == 1
        }.getOrDefault(false)
    }

    fun setAlwaysOn(context: Context?, enabled: Boolean) {
        if (context == null) return
        runCatching {
            Settings.System.putInt(context.contentResolver, ALWAYS_ON_KEY, if (enabled) 1 else 0)
        }.onFailure {
            MLog.w { "Failed to write $ALWAYS_ON_KEY: ${it.message}" }
        }
    }

    fun appContext(classLoader: ClassLoader): Context? = runCatching {
        Class.forName("com.miui.mishare.MiShareApplication", false, classLoader)
            .resolve()
            .firstMethodOrNull { name = "j"; parameterCount = 0 }
            ?.invoke() as? Context
    }.getOrNull()
}

internal fun Any.contextField(): Context? = runCatching {
    javaClass.declaredFields
        .firstOrNull { it.type == Context::class.java }
        ?.apply { isAccessible = true }
        ?.get(this) as? Context
}.getOrNull()

internal fun Any.fragmentContext(): Context? = runCatching {
    javaClass.methods
        .firstOrNull { it.name == "getContext" && it.parameterCount == 0 }
        ?.invoke(this) as? Context
}.getOrNull()
