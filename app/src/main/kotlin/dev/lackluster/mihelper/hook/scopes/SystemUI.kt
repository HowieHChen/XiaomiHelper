package dev.lackluster.mihelper.hook.scopes

import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.systemui.MonetOverlay
import dev.lackluster.mihelper.hook.rules.systemui.ResourcesUtils
import dev.lackluster.mihelper.hook.rules.systemui.StatusBarActions
import dev.lackluster.mihelper.hook.rules.systemui.StatusBarIconTint
import dev.lackluster.mihelper.hook.rules.systemui.compat.CommonClassUtils
import dev.lackluster.mihelper.hook.rules.systemui.lockscreen.CarrierLabelFontWeight
import dev.lackluster.mihelper.hook.rules.systemui.lockscreen.ForceColorScheme
import dev.lackluster.mihelper.hook.rules.systemui.lockscreen.HideZenView
import dev.lackluster.mihelper.hook.rules.systemui.lockscreen.KeepNotification
import dev.lackluster.mihelper.hook.rules.systemui.lockscreen.LockscreenDoubleTapToSleep
import dev.lackluster.mihelper.hook.rules.systemui.lockscreen.LeftSideContainer
import dev.lackluster.mihelper.hook.rules.systemui.media.CustomBackground
import dev.lackluster.mihelper.hook.rules.systemui.media.CustomElement
import dev.lackluster.mihelper.hook.rules.systemui.media.CustomLayout
import dev.lackluster.mihelper.hook.rules.systemui.media.CustomProgressBar
import dev.lackluster.mihelper.hook.rules.systemui.media.UnlockCustomAction
import dev.lackluster.mihelper.hook.rules.systemui.mobile.StackedMobileIcon
import dev.lackluster.mihelper.hook.rules.systemui.notif.ExpandNotification
import dev.lackluster.mihelper.hook.rules.systemui.notif.PinAppNotifications
import dev.lackluster.mihelper.hook.rules.systemui.notif.NotifFreeform
import dev.lackluster.mihelper.hook.rules.systemui.notif.NotifWhitelist
import dev.lackluster.mihelper.hook.rules.systemui.notif.SuppressFold
import dev.lackluster.mihelper.hook.rules.systemui.plugin.PluginFactory
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.BatteryIndicator
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.BatteryIndicatorStyle
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.CellularIcon
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.CellularTypeIcon
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.CompoundIcon
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.CustomizeWifiIconPadding
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.HideCarrierLabelHD
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.HideCarrierLabel
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.HideCellularIcon
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.HideUnavailableWifi
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.IconManager
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.IgnoreSysIconSettings
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.LeftContainer
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.MiuiClock
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.MiuiClockFontWeight
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.NetworkSpeed
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.NotificationMaxNumber
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.StatusBarTapGesture
import dev.lackluster.mihelper.hook.rules.systemui.statusbar.WifiIcon
import dev.lackluster.mihelper.hook.rules.systemui.wifi.CustomWifiSignalIcon

object SystemUI : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    override fun onInit() {
        attach(ResourcesUtils)
        attach(CommonClassUtils)
        attach(MonetOverlay)
        attach(StatusBarActions)
        attach(PluginFactory)
        attach(StatusBarIconTint)

        attach(LockscreenDoubleTapToSleep)
        attach(HideZenView)
        attach(KeepNotification)
        attach(LeftSideContainer)
        attach(CarrierLabelFontWeight)
        attach(ForceColorScheme)

        attach(CustomBackground)
        attach(CustomLayout)
        attach(CustomElement)
        attach(CustomProgressBar)
        attach(UnlockCustomAction)

//        attach(MiuiXExpandButton)
        attach(NotifFreeform)
        attach(NotifWhitelist)
        attach(ExpandNotification)
        attach(PinAppNotifications)
        attach(SuppressFold)

        attach(BatteryIndicator)
        attach(BatteryIndicatorStyle)
        attach(CellularIcon)
        attach(CellularTypeIcon)
        attach(HideCarrierLabelHD)
        attach(HideCarrierLabel)
        attach(HideCellularIcon)
        attach(IconManager)
        attach(IgnoreSysIconSettings)
        attach(LeftContainer)
        attach(CompoundIcon)
        attach(MiuiClock)
        attach(MiuiClockFontWeight)
        attach(NetworkSpeed)
        attach(NotificationMaxNumber)
        attach(StackedMobileIcon)
//        attach(RegionSampling)
        attach(StatusBarTapGesture)
        attach(WifiIcon)
        attach(HideUnavailableWifi)
        attach(CustomizeWifiIconPadding)
        attach(CustomWifiSignalIcon)

//        attach(UnlockMultipleTask)
//        attach(HideTopBar)
//        attach(PadClockAnim)
    }
}
