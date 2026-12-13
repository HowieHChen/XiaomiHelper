package dev.lackluster.mihelper.hook.rules.systemui.notif

import android.service.notification.StatusBarNotification
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.hook.utils.toTyped

object PinAppNotifications : BaseHooker() {
    override val supportsHotReload: Boolean = true
    override val supportsRuntimeToggle: Boolean = true

    @Volatile
    private var pinnedAppPriorities: Map<String, Int> = emptyMap()

    private val clzPipelineEntry by "com.android.systemui.statusbar.notification.collection.PipelineEntry".lazyClassOrNull()
    private val metAsListEntry by lazy {
        clzPipelineEntry?.resolve()?.firstMethodOrNull {
            name = "asListEntry"
        }?.toTyped<Any>()
    }
    private val getRepresentativeEntry by lazy {
        "com.android.systemui.statusbar.notification.collection.ListEntry".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "getRepresentativeEntry"
        }?.toTyped<Any>()
    }
    private val mSbn by lazy {
        "com.android.systemui.statusbar.notification.collection.NotificationEntry".toClassOrNull()?.resolve()?.firstFieldOrNull {
            name = "mSbn"
        }?.toTyped<StatusBarNotification>()
    }
    private val mIsFocusNotification by lazy {
        "com.android.systemui.statusbar.notification.ExpandedNotification".toClassOrNull()
            ?.resolve()?.firstFieldOrNull {
                name = "mIsFocusNotification"
            }?.toTyped<Boolean>()
    }
    private val mIsSystemApp by lazy {
        "com.android.systemui.statusbar.notification.ExpandedNotification".toClassOrNull()
            ?.resolve()?.firstFieldOrNull {
                name = "mIsSystemApp"
            }?.toTyped<Boolean>()
    }

    override fun onInit() {
        registerDisposeCleanup(
            Preferences.SystemUI.NotifCenter.LR_OPT_PINNED_APPS_ENABLED.observe {
                updateSelfState(it)
            }
        )
    }

    override fun onStart() {
        registerStopCleanup(
            Preferences.SystemUI.NotifCenter.LR_OPT_PINNED_APPS_ORDER.observe { set ->
                pinnedAppPriorities = buildMap {
                    set.forEach { rule ->
                        val parts = rule.split(":", limit = 2)
                        val pkg = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
                        val index = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }
                        if (pkg != null && index != null) {
                            put(pkg, index)
                        }
                    }
                }
            }
        )
        $$"com.android.systemui.statusbar.notification.collection.legacy.NotificationRankingManagerInjectorImplKt$miuiRankingComparator$1".toClassOrNull()?.apply {
            resolve().firstMethodOrNull {
                name = "compare"
            }?.hook {
                val notification1 = getArg(0)?.let { pipelineEntry ->
                    val asListEntry = metAsListEntry?.invoke(pipelineEntry)
                    val notificationEntry = getRepresentativeEntry?.invoke(asListEntry)
                    mSbn?.get(notificationEntry)
                }
                val notification2 = getArg(1)?.let { pipelineEntry ->
                    val asListEntry = metAsListEntry?.invoke(pipelineEntry)
                    val notificationEntry = getRepresentativeEntry?.invoke(asListEntry)
                    mSbn?.get(notificationEntry)
                }
                val tail1 = notification1?.notification?.extras?.getBoolean("miui.showAtTail", false)
                val tail2 = notification2?.notification?.extras?.getBoolean("miui.showAtTail", false)
                val isSystemWarning1 = isSystemWarning(notification1)
                val isSystemWarning2 = isSystemWarning(notification2)
                val isFocusNotification1 = isFocusNotification(notification1)
                val isFocusNotification2 = isFocusNotification(notification2)
                val pinnedAppPriority1 = pinnedAppPriority(notification1)
                val pinnedAppPriority2 = pinnedAppPriority(notification2)
                result(
                    if (tail1 != tail2) {
                        if (tail2 == true) -1 else 1
                    } else if (isSystemWarning1 != isSystemWarning2) {
                        if (isSystemWarning1) -1 else 1
                    } else if (isFocusNotification1 != isFocusNotification2) {
                        if (isFocusNotification1) -1 else 1
                    } else if (pinnedAppPriority1 != pinnedAppPriority2) {
                        if (pinnedAppPriority1 < pinnedAppPriority2) -1 else 1
                    } else {
                        0
                    }
                )
            }
        }
    }

    private fun isSystemWarning(notification: Any?): Boolean {
        return notification is StatusBarNotification && mIsSystemApp?.get(notification) == true &&
                notification.notification?.extras?.getBoolean("miui.systemWarnings", false) == true
    }

    private fun isFocusNotification(notification: Any?): Boolean {
        return notification != null && mIsFocusNotification?.get(notification) == true
    }
    private fun pinnedAppPriority(notification: Any?): Int {
        if (notification !is StatusBarNotification) return Int.MAX_VALUE
        return pinnedAppPriorities[notification.packageName] ?: Int.MAX_VALUE
    }
}