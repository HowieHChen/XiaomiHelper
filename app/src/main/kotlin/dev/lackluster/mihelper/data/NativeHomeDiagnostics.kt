package dev.lackluster.mihelper.data

import dev.lackluster.mihelper.BuildConfig

/** Wire contract shared by the module and system_server. No Android objects in the payload. */
object NativeHomeDiagnostics {
    const val QUERY = BuildConfig.APPLICATION_ID + ".action.NATIVE_HOME_STATUS_QUERY"
    const val REPLY = BuildConfig.APPLICATION_ID + ".action.NATIVE_HOME_STATUS_REPLY"
    const val NONCE = "nonce"
    const val ERRORS = "errors"
    const val MAX_FEATURES = 256

    /**
     * Stable byte offsets in home_errors.h, independent of UI and enum order.
     * Append new IDs on both sides and update docs/native-home-hooks.md.
     * Leave retired offsets unused. One installer can serve several preferences.
     */
    enum class Feature(val index: Int) {
        BACK_HAPTIC(0),       // Selected vibration mode, including enhanced mode
        PREDICTIVE_BACK(1),   // Gesture progress
        RECENT_CARD(2),       // All required card animation sites
        ICON_ANIM(3),         // Icon/folder zoom and darkening
        REMOVE_REPORT(4),
        CLEAR_BUTTON(5),
        HIDE_FAKE_NAV_BAR(6),
        HOTSEAT_LIMIT(7),
        COLOR_SCHEME(8),
        REAL_MEMORY(9),
        LINE_GESTURE(10),     // Double tap and long press
        QUICK_SWITCH(11),
        QUICK_SWITCH_ICON(12),
    }

    /** Unsigned byte codes. Preserve unknown nonzero values for feedback from newer workers. */
    object Error {
        const val NONE = 0              // No known error, possibly disabled or never checked
        const val RESOLVE_FAILED = 1    // No acceptable unique target
        const val INSTALL_FAILED = 2    // Installer rejected or failed, including ShadowHook
        const val SNAPSHOT_FAILED = 3   // ELF read failed after any allowed retries
        const val VALIDATION_FAILED = 4 // Explicit live target mismatch
    }

    fun decode(errors: ByteArray): Map<Feature, Int> = buildMap {
        for (feature in Feature.entries) {
            val code = errors.getOrNull(feature.index)?.toInt()?.and(0xff) ?: continue
            if (code != Error.NONE) put(feature, code)
        }
    }
}
