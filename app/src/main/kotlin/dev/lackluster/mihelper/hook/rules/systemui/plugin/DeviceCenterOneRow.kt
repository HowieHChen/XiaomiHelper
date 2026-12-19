package dev.lackluster.mihelper.hook.rules.systemui.plugin

import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe

object DeviceCenterOneRow : BaseHooker() {
    private const val MAX_DEVICE_ITEMS = 3

    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.Plugin.CONTROL_CENTER_DEVICE_ONE_ROW.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        "miui.systemui.controlcenter.panel.main.devicecenter.devices.DeviceCenterCardController".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "onDeviceListChanged"
            }?.hook {
                val newArgs = args.toTypedArray()
                val list = newArgs[0] as? List<*>
                if (list != null && list.size > MAX_DEVICE_ITEMS) {
                    newArgs[0] = list.take(MAX_DEVICE_ITEMS)
                }
                result(proceed(newArgs))
            }
        }
    }
}