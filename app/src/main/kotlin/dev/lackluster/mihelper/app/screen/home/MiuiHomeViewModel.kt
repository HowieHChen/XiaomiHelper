package dev.lackluster.mihelper.app.screen.home

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.lackluster.mihelper.BuildConfig
import dev.lackluster.mihelper.app.repository.GlobalPreferencesRepository
import dev.lackluster.mihelper.app.repository.NativeHomeStatusRepository
import dev.lackluster.mihelper.data.NativeHomeDiagnostics.Feature
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class MiuiHomeViewModel(
    repository: NativeHomeStatusRepository,
    preferences: GlobalPreferencesRepository
) : ViewModel() {
    private val reboots = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var pendingReboot: TimeSource.Monotonic.ValueTimeMark? = null

    fun onHomeReboot() {
        // Retain the deadline if the page pauses during the restart.
        pendingReboot = TimeSource.Monotonic.markNow()
        reboots.tryEmit(Unit)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val diagnostics = merge(
        preferences.preferenceUpdates.filter { it.name.startsWith("home_") }.map { true },
        reboots.map { false }
    )
        .onStart { emit(false) }
        .transformLatest { preferenceChanged ->
            val reboot = pendingReboot
            if (reboot != null) emit(null)
            val wait = when {
                preferenceChanged -> REPORT_DELAY
                reboot != null -> REPORT_DELAY - reboot.elapsedNow()
                else -> Duration.ZERO
            }
            delay(wait)
            val errors = queryHomeErrors(reboot != null, repository::query)
            val report = if (errors.isNullOrEmpty()) null else HomeDiagnostics(errors, repository.launcherVersion())
            if (pendingReboot == reboot) {
                pendingReboot = null
                emit(report)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)
}

// Longer than the bridge's 3 s lease so a killed process's last report cannot be reused.
private val REPORT_DELAY = 3500.milliseconds

internal suspend fun queryHomeErrors(
    afterReboot: Boolean,
    query: suspend () -> Map<Feature, Int>?,
    retryDelay: Duration = 1.seconds
): Map<Feature, Int>? {
    var errors = query()
    if (afterReboot) {
        repeat(5) {
            // An empty map is a fresh report with no errors. Only null warrants another query.
            if (errors != null) return errors
            delay(retryDelay)
            errors = query()
        }
    }
    return errors
}

internal data class HomeDiagnostics(val errors: Map<Feature, Int>, val launcherVersion: String) {
    fun feedback(
        describe: (Feature, Int) -> String,
        moduleVersion: String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        systemVersion: String = "Android ${Build.VERSION.RELEASE} / ${Build.VERSION.INCREMENTAL}"
    ): String = buildString {
        appendLine("XiaomiHelper $moduleVersion · Native Home")
        appendLine(systemVersion)
        appendLine("com.miui.home $launcherVersion")
        for ((feature, code) in errors.entries.sortedBy { it.key.index }) {
            val index = feature.index.toString().padStart(2, '0')
            val error = code.toString().padStart(2, '0')
            appendLine("[$index:$error] ${feature.name} · ${describe(feature, code)}")
        }
    }.trimEnd()
}
