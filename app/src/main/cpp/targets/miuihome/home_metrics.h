#pragma once

#include "core/image.h"
#include <array>

namespace mihelper {
// C ABI import slots and initialized Runtime root derived from Home's own
// configuration/DisplayMetrics getter. Not Java objects or Rust struct copies.
    struct HomeMetricsPlan {
        uint64_t runtime_slot = 0, ready_guard = 0;
        enum Import {
            Context, Configuration, Metrics, Width, Density, DropMetrics, DropConfiguration, Count
        };
        std::array<uint64_t, Count> slots{};
    };

// Worker only: follows the same ownership/drop protocol as the original getter.
    bool read_home_metrics(const Image &, const HomeMetricsPlan &, uint32_t &width, float &density);
}
