package dev.lackluster.mihelper.hook.rules.mishare

import android.content.Context
import android.provider.Settings
import dev.lackluster.mihelper.utils.MLog

internal object MiShareState {
    const val SELECTED_KEY = "mishare_switch_always_selected"
    const val SWITCH_STATUS_KEY = "mishare_switch_status"
    const val PREFERENCE_KEY = "pref_key_enable_xiaomi_transfer_lyra"
    const val ACTION_CHANGE_SWITCH_STATUS = "com.miui.mishare.action.change_switch_status"
    const val EXTRA_SWITCH_STATE = "mishare_switch_state"
    const val SAME_ACCOUNT_VALUE = "receive_same_account"
    const val ALL_DEVICE_VALUE = "receive_all_device"
    const val ALWAYS_VALUE = "receive_all_device_always"
    const val CLOSE_VALUE = "receive_close"

    fun switchStatus(context: Context?): Int {
        if (context == null) return -1
        return runCatching {
            Settings.System.getInt(context.contentResolver, SWITCH_STATUS_KEY, -1)
        }.getOrDefault(-1)
    }

    fun setSwitchStatus(context: Context?, status: Int) {
        if (context == null) return
        runCatching {
            Settings.System.putInt(context.contentResolver, SWITCH_STATUS_KEY, status)
        }.onFailure {
            MLog.w { "Failed to write $SWITCH_STATUS_KEY: ${it.message}" }
        }
    }

    fun isAlwaysSelected(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            Settings.System.getInt(context.contentResolver, SELECTED_KEY, 0) == 1
        }.getOrDefault(false)
    }

    fun setAlwaysSelected(context: Context?, selected: Boolean) {
        if (context == null) return
        runCatching {
            Settings.System.putInt(context.contentResolver, SELECTED_KEY, if (selected) 1 else 0)
        }.onFailure {
            MLog.w { "Failed to write $SELECTED_KEY: ${it.message}" }
        }
    }

    fun appContext(classLoader: ClassLoader): Context? = runCatching {
        Class.forName("com.miui.mishare.MiShareApplication", false, classLoader)
            .getMethod("j")
            .invoke(null) as? Context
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
