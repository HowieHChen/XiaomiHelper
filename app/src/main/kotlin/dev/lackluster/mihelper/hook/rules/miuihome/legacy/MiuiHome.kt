//package dev.lackluster.mihelper.hook.scopes
//
//import android.content.pm.ApplicationInfo
//import dev.lackluster.mihelper.hook.base.StaticHooker
//
//object MiuiHome : StaticHooker() {
//    override fun onInit() {
//        // Pure HYOS Home is owned by native_init, not these legacy Java classes.
//        if (hookParam.appInfo?.let { it.flags and ApplicationInfo.FLAG_HAS_CODE == 0 } == true) return
//        attach(ResourcesUtils)
//
//        attach(LegacyDisableIconAnim)
//        attach(FolderAdaptIconSize)
//        attach(LineGesture)
//        attach(LegacyPredictiveBackProgress)
//
//        attach(MinusSettings)
//
//        attach(LegacyClearButton)
//        attach(LegacyHideFakeNavBar)
//        attach(LegacyRecentCardAnim)
//        attach(LegacyShowRealMemory)
//
//        attach(AllowMoreFreeformForHome)
//        attach(LegacyForceColorScheme)
//        attach(LegacyRemoveHotSeatNumLimit)
//        attach(LegacyRemoveReport)
//    }
//}
