#pragma once

#include "../home_errors.h"

#include "core/image.h"
#include "entry/native_api.h"
#include <cstdint>

namespace mihelper {
    struct BackHapticSites;
    struct BackInputObserver {
        void (*action)(unsigned);
        void (*start)(uintptr_t);
    };
    const BackHapticSites &back_input_sites();
    bool observe_back_input(const Image &, const NativeApiEntries *, const BackInputObserver &);

    enum class HapticStatus : uint32_t {
        WaitingImage = 0, ResolutionFailed = 1, InstallFailed = 2, Ready = 3,
        UnsupportedMode = 4, Disconnected = 5,
        Idle = 6,
    };
    constexpr uint32_t kHapticModes = (1u << 0) | (1u << 1) | (1u << 2);

    bool prepare_back_haptic(const Image &image, const char *&error, bool &retryable, HomeError &failure);

    bool install_back_haptic(const Image &image, const NativeApiEntries *api);

    bool install_enhanced_back_haptic(const Image &image, const NativeApiEntries *api);

    void update_back_haptic(uint32_t mode, uint64_t epoch, uint64_t revision, uint64_t deadline_ns);

    void disable_back_haptic();

    struct BackHapticStats {
        uint64_t ready, permitted, release_forwarded, dedup;

        bool operator==(const BackHapticStats &) const = default;
    };

    BackHapticStats back_haptic_stats();
}
