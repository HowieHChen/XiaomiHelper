package dev.lackluster.mihelper.hook.rules.systemui.statusbar

import android.content.Context
import android.os.Handler
import android.util.Pair
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import dev.lackluster.mihelper.data.Constants.IconSlots
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.stat_sys_alarm
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.stat_sys_gps_on
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.stat_sys_quiet_mode
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.stat_sys_ringer_silent
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils.stat_sys_ringer_vibrate
import dev.lackluster.mihelper.hook.rules.systemui.compat.IconControllerCompat.setIcon
import dev.lackluster.mihelper.hook.rules.systemui.compat.IconControllerCompat.setIconVisibility
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.extraOf
import dev.lackluster.mihelper.hook.utils.toTyped
import java.util.WeakHashMap

object CompoundIcon : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    private var Any.mergedIconState by extraOf<CompoundIconVM>("KEY_MERGED_ICON_STATE")

    internal data class CompoundConfig(
        val showAlarm: Boolean,
        val showZen: Boolean,
        val showLocation: Boolean,
        val showVolume: Boolean,
        val priority: List<String>,
    ) {
        companion object {
            fun getCurrentConfig(): CompoundConfig {
                return CompoundConfig(
                    showAlarm = Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_ALARM.get(),
                    showZen = Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_ZEN.get(),
                    showLocation = Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_LOCATION.get(),
                    showVolume = Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_VOLUME.get(),
                    priority =
                        Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_PRIORITY.get().split(',', ' ', '，').let { strings ->
                            buildList {
                                strings.forEach {
                                    when (it) {
                                        IconSlots.LOCATION -> add(IconSlots.COMPOUND_ICON_REAL_LOCATION)
                                        IconSlots.ALARM_CLOCK -> add(IconSlots.COMPOUND_ICON_REAL_ALARM_CLOCK)
                                        IconSlots.ZEN -> add(IconSlots.COMPOUND_ICON_REAL_ZEN)
                                        IconSlots.VOLUME -> {
                                            add(IconSlots.COMPOUND_ICON_REAL_VIBRATE)
                                            add(IconSlots.COMPOUND_ICON_REAL_MUTE)
                                        }
                                    }
                                }
                            }
                        },
                )
            }

            val Default = CompoundConfig(
                showAlarm = false,
                showZen = false,
                showLocation = false,
                showVolume = false,
                priority = emptyList()
            )
        }
    }

    private val clzPhoneStatusBarPolicy by "com.android.systemui.statusbar.phone.PhoneStatusBarPolicy".lazyClassOrNull()
    private val clzMiuiPrivacyControllerImpl by "com.android.systemui.statusbar.privacy.MiuiPrivacyControllerImpl".lazyClassOrNull()
    private val metIsCTARequiredLocation by lazy {
        clzMiuiPrivacyControllerImpl?.resolve()?.firstMethodOrNull {
            name = "isCTARequiredLocation"
            modifiers(Modifiers.STATIC)
        }?.toTyped<Boolean>()
    }
    private val fldIconController by lazy {
        clzPhoneStatusBarPolicy?.resolve()?.firstFieldOrNull {
            name = "mIconController"
            superclass()
        }?.toTyped<Any>()
    }

    @Volatile
    private var config: CompoundConfig = CompoundConfig.Default

    private val vmMap: WeakHashMap<Any, CompoundIconVM> = WeakHashMap()

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON.observe {
                updateSelfState(it in 1..3)
            }
        )
    }

    override fun onStart() {
        val token = captureActivation()

        listOf(
            Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_ALARM,
            Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_ZEN,
            Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_LOCATION,
            Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_ICON_VOLUME,
            Preferences.SystemUI.StatusBar.IconTuner.COMPOUND_PRIORITY,
        ).forEach {
            registerStopCleanup(
                it.observe(false) { checkState() }
            )
        }
        checkState()

        val fldZenVisible = clzPhoneStatusBarPolicy?.resolve()?.firstFieldOrNull {
            name = "mZenVisible"
            superclass()
        }?.toTyped<Boolean>()
        $$$"com.android.systemui.statusbar.phone.PhoneStatusBarPolicy$$ExternalSyntheticLambda3".toClassOrNull()?.apply {
            val fldClassId = resolve().firstFieldOrNull {
                type(Int::class)
            }?.toTyped<Int>()
            val fldPolicy = resolve().firstFieldOrNull {
                type("com.android.systemui.statusbar.phone.PhoneStatusBarPolicy")
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "accept"
            }?.hook {
                val ori = proceed()
                if (fldClassId?.get(thisObject) == 0) {
                    val policy = fldPolicy?.get(thisObject)
                    val zenVisible = policy?.let { fldZenVisible?.get(it) } == true
                    policy?.let { fldIconController?.get(it) }?.let { iconController ->
                        getOrPutMergedStatusBarIcon(iconController, token)?.setDnd(zenVisible, iconController)
                    }
                }
                result(ori)
            }
        }
        "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarPolicy".toClassOrNull()?.apply {
            val fldMuteVisible = resolve().firstFieldOrNull {
                name = "mMuteVisible"
                superclass()
            }?.toTyped<Boolean>()
            val fldMuteIconResId = resolve().firstFieldOrNull {
                name = "mMuteIconResId"
                superclass()
            }?.toTyped<Int>()
            resolve().firstMethodOrNull {
                name = "updateVolumeZen"
            }?.hook {
                val ori = proceed()
                val mIconController = fldIconController?.get(thisObject)
                val mMuteIconResId = fldMuteIconResId?.get(thisObject)
                val mute = fldMuteVisible?.get(thisObject) ?: false
                val zen = fldZenVisible?.get(thisObject) ?: false
                val vibrate = (mMuteIconResId == stat_sys_ringer_vibrate)
                if (mIconController != null) {
                    getOrPutMergedStatusBarIcon(mIconController, token)?.apply {
                        setDnd(zen, null)
                        setVolume(mute, vibrate, mIconController)
                    }
                }
                result(ori)
            }
            val fldLocationController = resolve().firstFieldOrNull {
                name = "mLocationController"
                superclass()
            }?.toTyped<Any>()
            val fldAreActiveLocationRequests = "com.android.systemui.statusbar.policy.LocationControllerImpl".toClassOrNull()
                ?.resolve()?.firstFieldOrNull {
                    name = "mAreActiveLocationRequests"
                }?.toTyped<Boolean>()
            resolve().firstMethodOrNull {
                name { it.startsWith("onLocationActiveChanged") }
            }?.hook {
                val ori = proceed()
                if (metIsCTARequiredLocation?.invoke(null) != true) {
                    val mIconController = fldIconController?.get(thisObject)
                    val locationController = fldLocationController?.get(thisObject)
                    val location = fldAreActiveLocationRequests?.get(locationController) == true
                    if (mIconController != null) {
                        getOrPutMergedStatusBarIcon(mIconController, token)?.setLocating(location, mIconController)
                    }
                }
                result(ori)
            }
        }
        clzMiuiPrivacyControllerImpl?.apply {
            val fldContext = resolve().firstFieldOrNull {
                name = "mContext"
            }?.toTyped<Context>()
            val metGetMainThreadHandler = Context::class.resolve().firstMethodOrNull {
                name = "getMainThreadHandler"
                superclass()
            }?.toTyped<Handler>()
            val fldIconController = resolve().firstFieldOrNull {
                name = "mStatusBarIconController"
            }?.toTyped<Any>()
            val metGet = "dagger.Lazy".toClassOrNull()?.resolve()?.firstMethodOrNull {
                name = "get"
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name { it.startsWith("onLocationActiveChanged") }
            }?.hook {
                val ori = proceed()
                if (metIsCTARequiredLocation?.invoke(null) == true) {
                    val location = getArg(0) as? Boolean ?: false
                    val mIconControllerLazy = fldIconController?.get(thisObject)
                    val mIconController = mIconControllerLazy?.let { it1 -> metGet?.invoke(it1) }
                    val mContext = fldContext?.get(thisObject)
                    val mainThreadHandler = mContext?.let { it1 -> metGetMainThreadHandler?.invoke(it1) }
                    if (mIconController != null) {
                        mainThreadHandler?.post {
                            getOrPutMergedStatusBarIcon(mIconController, token)?.setLocating(location, mIconController)
                        }
                    }
                }
                result(ori)
            }
        }
        "com.android.systemui.statusbar.phone.PhoneStatusBarPolicy$4".toClassOrNull()?.apply {
            val fldPolicy = resolve().firstFieldOrNull {
                type("com.android.systemui.statusbar.phone.PhoneStatusBarPolicy")
            }?.toTyped<Any>()
            resolve().firstMethodOrNull {
                name = "onAlarmChanged"
            }?.hook {
                val ori = proceed()
                val alarm = getArg(0) as? Boolean ?: false
                fldPolicy?.get(thisObject)?.let { policy ->
                    val mIconController = fldIconController?.get(policy)
                    if (mIconController != null) {
                        getOrPutMergedStatusBarIcon(mIconController, token)?.setNextAlarm(alarm, mIconController)
                    }
                }
                result(ori)
            }
        }
    }

    override fun onStop() {
        synchronized(this) {
            vmMap.forEach { (iconController, compoundIconVM) ->
                compoundIconVM.updateConfig(
                    config = CompoundConfig.Default,
                    iconController = iconController
                )
                iconController.mergedIconState = null
            }
            vmMap.clear()
        }
    }

    override fun onSaveReloadState(): Any {
        return synchronized(this) {
            vmMap.map {
                HashMap<String, Any?>().apply {
                    put(
                        KEY_ICON_CONTROLLER,
                        it.key
                    )
                    put(
                        KEY_VM,
                        CompoundIconVM.save(it.value).toMutableList()
                    )
                }
            }.toMutableList()
        }
    }

    override fun onRestoreReloadState(state: Any?) {
        val list = state as? MutableList<*>
        val flowList = list?.filterIsInstance<HashMap<*, *>>()
        flowList?.forEach {
            val iconController = it[KEY_ICON_CONTROLLER]
            val vm = it[KEY_VM] as? MutableList<*>
            val vmList = vm?.filterIsInstance<Pair<String, Any>>()
            if (iconController != null && vmList != null) {
                synchronized(this) {
                    iconController.mergedIconState = vmMap.getOrPut(iconController) {
                        CompoundIconVM.restore(vmList, iconController)
                    }
                }
            }
            vm?.clear()
        }
        list?.clear()
    }

    private fun getOrPutMergedStatusBarIcon(obj: Any, token: Long): CompoundIconVM? {
        obj.mergedIconState?.let {
            return it
        }
        val vm = synchronized(this@CompoundIcon) {
            if (!isCurrentActivation(token)) return null
            vmMap.getOrPut(obj) {
                CompoundIconVM(config, obj)
            }
        }
        obj.mergedIconState = vm
        return vm
    }

    private fun checkState() {
        val newConfig = CompoundConfig.getCurrentConfig()
        synchronized(this@CompoundIcon) {
            vmMap.forEach { (iconController, compoundIconVM) ->
                compoundIconVM.updateConfig(newConfig, iconController)
            }
        }
        config = newConfig
    }

    private const val KEY_ICON_CONTROLLER = "KEY_ICON_CONTROLLER"
    private const val KEY_VM = "KEY_VM"

    internal class CompoundIconVM(config: CompoundConfig, iconController: Any?) {
        private data class SlotStates(
            var realState: Boolean,
            var enabled: Boolean,
        ) {
            val shouldShow: Boolean
                get() = enabled && realState
        }

        private var visibleSlot: String? = null
        private val states = mutableMapOf<String, SlotStates>()
        private var priority = emptyList<String>()

        init {
            updateConfig(config, iconController)
        }

        companion object {
            fun save(vm: CompoundIconVM): List<Pair<String, Any>> {
                return vm.states.map { (slot, states) ->
                    Pair(slot, states.realState)
                }
            }

            fun restore(list: List<Pair<String, Any>>, iconController: Any?): CompoundIconVM {
                val currentConfig = config
                return CompoundIconVM(currentConfig, iconController).apply {
                    list.forEach {
                        val slot = it.first
                        val realState = it.second as? Boolean
                        if (states.containsKey(slot) && realState != null) {
                            states[slot]?.realState = realState
                        }
                    }
                }
            }
        }

        internal fun updateConfig(config: CompoundConfig, iconController: Any?) {
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_LOCATION) {
                SlotStates(realState = false, enabled = false)
            }.enabled = config.showLocation
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_ALARM_CLOCK) {
                SlotStates(realState = false, enabled = false)
            }.enabled = config.showAlarm
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_ZEN) {
                SlotStates(realState = false, enabled = false)
            }.enabled = config.showZen
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_MUTE) {
                SlotStates(realState = false, enabled = false)
            }.enabled = config.showVolume
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_VIBRATE) {
                SlotStates(realState = false, enabled = false)
            }.enabled = config.showVolume

            priority = config.priority.toList()
            iconController?.let { updateStateIfNeeded(it) }
        }

        fun setLocating(enabled: Boolean, iconController: Any?) {
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_LOCATION) {
                SlotStates(realState = false, enabled = false)
            }.realState = enabled
            iconController?.let { updateStateIfNeeded(it) }
        }

        fun setNextAlarm(hasNextAlarm: Boolean, iconController: Any?) {
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_ALARM_CLOCK) {
                SlotStates(realState = false, enabled = false)
            }.realState = hasNextAlarm
            iconController?.let { updateStateIfNeeded(it) }
        }

        fun setDnd(enabled: Boolean, iconController: Any?) {
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_ZEN) {
                SlotStates(realState = false, enabled = false)
            }.realState = enabled
            iconController?.let { updateStateIfNeeded(it) }
        }

        fun setVolume(mute: Boolean, vibrate: Boolean, iconController: Any?) {
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_MUTE) {
                SlotStates(realState = false, enabled = false)
            }.realState = mute && !vibrate
            states.getOrPut(IconSlots.COMPOUND_ICON_REAL_VIBRATE) {
                SlotStates(realState = false, enabled = false)
            }.realState = mute && vibrate
            iconController?.let { updateStateIfNeeded(it) }
        }

        private fun getIconSlot(): String {
            return priority.firstOrNull { states[it]?.shouldShow == true } ?: ""
        }

        private fun updateStateIfNeeded(iconController: Any) {
            HostExecutor.runOnMain {
                if (visibleSlot == null) {
                    setIcon(iconController, null, IconSlots.COMPOUND_ICON_REAL_LOCATION, stat_sys_gps_on)
                    setIcon(iconController, null, IconSlots.COMPOUND_ICON_REAL_ALARM_CLOCK, stat_sys_alarm)
                    setIcon(iconController, null, IconSlots.COMPOUND_ICON_REAL_ZEN, stat_sys_quiet_mode)
                    setIcon(iconController, null, IconSlots.COMPOUND_ICON_REAL_MUTE, stat_sys_ringer_silent)
                    setIcon(iconController, null, IconSlots.COMPOUND_ICON_REAL_VIBRATE, stat_sys_ringer_vibrate)
                    setIconVisibility(iconController, IconSlots.COMPOUND_ICON_REAL_LOCATION, false)
                    setIconVisibility(iconController, IconSlots.COMPOUND_ICON_REAL_ALARM_CLOCK, false)
                    setIconVisibility(iconController, IconSlots.COMPOUND_ICON_REAL_ZEN, false)
                    setIconVisibility(iconController, IconSlots.COMPOUND_ICON_REAL_MUTE, false)
                    setIconVisibility(iconController, IconSlots.COMPOUND_ICON_REAL_VIBRATE, false)
                }
                val newVisibleSlot = getIconSlot()
                if (visibleSlot != newVisibleSlot) {
                    visibleSlot?.takeIf { it.isNotBlank() }?.let {
                        setIconVisibility(iconController, it, false)
                    }
                    newVisibleSlot.takeIf { it.isNotBlank() }?.let {
                        setIconVisibility(iconController, it, true)
                    }
                    visibleSlot = newVisibleSlot
                }
            }
        }
    }
}