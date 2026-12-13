package dev.lackluster.mihelper.hook.rules.mishare

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.utils.MLog
import org.luckypray.dexkit.query.enums.StringMatchType

object AddAlwaysOption : BaseHooker() {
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

    private val serviceClass by lazy {
        DexKit.findClassWithCache("mishare_service") {
            matcher {
                addUsingString("create AirDropShareBridge", StringMatchType.Equals)
            }
        }
    }

    private val wifiStateReceiverClass by lazy {
        DexKit.findClassWithCache("mishare_wifi_state_receiver") {
            matcher {
                addUsingString("android.net.wifi.WIFI_STATE_CHANGED", StringMatchType.Equals)
                addUsingString("ignore sticky", StringMatchType.Equals)
            }
        }
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.MiShare.ADD_ALWAYS_OPTION.observe {
                updateSelfState(it)
            }
        )
        autoCloseClass
        serviceClass
        wifiStateReceiverClass
    }

    override fun onStart() {
        hookAutoClose()
        hookServiceRestore()
        hookWifiStateReceiver()
    }

    private fun hookAutoClose() {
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
            if (MiShareState.isAlwaysSelected(MiShareState.appContext(classLoader))) {
                result(null)
            } else {
                result(proceed())
            }
        }
        hookD?.hook {
            if (MiShareState.isAlwaysSelected(MiShareState.appContext(classLoader))) {
                result(null)
            } else {
                result(proceed())
            }
        }
        clz.declaredMethods.firstOrNull {
            it.name == "h" && it.parameterCount == 0
        }?.hook {
            if (MiShareState.isAlwaysSelected(MiShareState.appContext(classLoader))) {
                result(null)
            } else {
                result(proceed())
            }
        }
    }

    /**
     * 服务（含进程）重建时，系统会用 resetSwitchStatusAll 把状态写回“仅同账号”，
     * 且不会主动恢复 advertAll。这里在服务启动后补发一次“所有人”切换广播。
     */
    private fun hookServiceRestore() {
        val clz = serviceClass?.getInstance(classLoader)
        if (clz == null) {
            MLog.w { "MiShare service class not found" }
            return
        }
        clz.declaredMethods.firstOrNull {
            it.name == "onCreate" && it.parameterCount == 0
        }?.hook {
            val original = proceed()
            val context = thisObject as? Context
            if (context != null && shouldRestore(context)) {
                val activation = this@AddAlwaysOption.captureActivation()
                Handler(Looper.getMainLooper()).postDelayed({
                    if (this@AddAlwaysOption.isCurrentActivation(activation)) {
                        restoreAlwaysAdvert(context)
                    }
                }, 1500L)
            }
            result(original)
        } ?: MLog.w { "MiShare service onCreate not found" }
    }

    /**
     * Wi-Fi 断开后系统停止 advertAll，重新联网时只会重启准备流程的空壳（回调已被清空），
     * 因此需要在 Wi-Fi 重新启用后补发一次“所有人”切换广播，让系统重新拉起 advertAll。
     */
    private fun hookWifiStateReceiver() {
        val clz = wifiStateReceiverClass?.getInstance(classLoader)
        if (clz == null) {
            MLog.w { "MiShare wifi state receiver class not found" }
            return
        }
        clz.declaredMethods.firstOrNull {
            it.name == "onReceive" && it.parameterCount == 2
        }?.hook {
            val original = proceed()
            val context = getArg(0) as? Context
            val intent = getArg(1) as? Intent
            // 初始粘性广播不代表真实开关事件，且服务启动恢复已由 onCreate 处理
            val sticky = (thisObject as? BroadcastReceiver)?.isInitialStickyBroadcast() == true
            if (
                !sticky && context != null && intent != null &&
                intent.action == WifiManager.WIFI_STATE_CHANGED_ACTION &&
                intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN) ==
                WifiManager.WIFI_STATE_ENABLED &&
                shouldRestore(context)
            ) {
                val activation = this@AddAlwaysOption.captureActivation()
                Handler(Looper.getMainLooper()).postDelayed({
                    if (this@AddAlwaysOption.isCurrentActivation(activation)) {
                        restoreAlwaysAdvert(context)
                    }
                }, 500L)
            }
            result(original)
        } ?: MLog.w { "MiShare wifi state receiver onReceive not found" }
    }

    private fun shouldRestore(context: Context): Boolean =
        MiShareState.isAlwaysSelected(context) && MiShareState.switchStatus(context) >= 1

    private fun restoreAlwaysAdvert(context: Context) {
        if (!shouldRestore(context)) return
        if (MiShareState.switchStatus(context) == 1) {
            // 状态在 Hook 未就绪时被系统降级，先写回“所有人”再重启 advertAll
            MiShareState.setSwitchStatus(context, 2)
        }
        MLog.i { "Restore advertAll for always option" }
        runCatching {
            context.sendBroadcast(
                Intent(MiShareState.ACTION_CHANGE_SWITCH_STATUS)
                    .setPackage(context.packageName)
                    .putExtra(MiShareState.EXTRA_SWITCH_STATE, 2)
            )
        }.onFailure {
            MLog.w { "Failed to restore advertAll for always option: ${it.message}" }
        }
    }
}
