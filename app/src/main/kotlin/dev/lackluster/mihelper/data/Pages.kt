package dev.lackluster.mihelper.data

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface Route : NavKey {
    @Serializable data object ModuleSettings : Route
    @Serializable data object SystemUI : Route
    @Serializable data object SystemFramework : Route
    @Serializable data object MiuiHome : Route
    @Serializable data object CleanMaster : Route
    @Serializable data object SecurityCenter : Route
    @Serializable data object OthersAiEngine : Route
    @Serializable data object OthersMiAi : Route
    @Serializable data object OthersIntentResolver : Route
    @Serializable data object OthersMiMirror : Route
    @Serializable data object OthersMiShare : Route
    @Serializable data object OthersSearch : Route
    @Serializable data object OthersTaplus : Route
    @Serializable data object OthersSettings : Route
    @Serializable data object OthersUpdater : Route
    @Serializable data object About : Route

    @Serializable data object Menu : Route
    @Serializable data object StatusBarClock : Route
    @Serializable data object StatusBarFont : Route
    @Serializable data object IconTuner : Route
    @Serializable data object IconDetail : Route
    @Serializable data object NotifMediaControl : Route
    @Serializable data object IslandMediaControl : Route
    @Serializable data object DevUITest : Route
    @Serializable data object DevUITest2 : Route

    @Serializable data object StatusBarIconPosition : Route
    @Serializable data object RerankShareTargets : Route
    @Serializable data object NotifLayoutOpt : Route
    @Serializable data object NotifPinnedApps : Route
}
