#pragma once

#include <array>
#include <cstdint>

namespace mihelper {
    // Binder v15 wire indices, NOT preference order. Append before Count, never reuse a
    // retired slot. Mirror in NativeHomeDiagnostics.kt and docs/native-home-hooks.md.
    enum class HomeFeature : unsigned {
        BackHaptic = 0,       // Base and enhanced vibration share the selected mode.
        PredictiveBack = 1,   // Rust progress correction
        RecentCard = 2,       // All required Dart rendering sites
        IconAnim = 3,         // Icon/folder zoom and darkening share one installer.
        RemoveReport = 4,
        ClearButton = 5,
        HideFakeNavBar = 6,
        HotseatLimit = 7,
        ColorScheme = 8,
        RealMemory = 9,
        LineGesture = 10,     // Double tap and long press share one installer.
        QuickSwitch = 11,
        QuickSwitchIcon = 12,
        Count
    };

    // Stable unsigned wire values. Only publish a failure after retries are exhausted.
    enum class HomeError : uint8_t {
        None = 0,             // No known error, including disabled or untested.
        Resolve = 1,          // Resolver rejected the target (missing, ambiguous, etc.).
        Install = 2,          // Installer failed, including ShadowHook or partial installs.
        Snapshot = 3,         // Could not obtain the loaded ELF snapshot.
        Validation = 4,       // Explicit evidence that the live target changed.
    };

    // Worker only. Retain failures across toggles until a successful retry or restart.
    struct HomeErrors {
        std::array<uint8_t, static_cast<unsigned>(HomeFeature::Count)> bytes{};
        void set(HomeFeature feature, HomeError error) {
            bytes[static_cast<unsigned>(feature)] = static_cast<uint8_t>(error);
        }
    };
}
