#pragma once

#include "back_haptic_resolver.h"
#include <array>

namespace mihelper {
    struct QuickSwitchPlan {
        uint64_t gate = 0, stop_return = 0, mode_cache = 0;
        unsigned side_offset = 0;
        uint64_t availability = 0, start_check = 0, stop_check = 0;
        uint64_t window_check = 0, offline_return = 0, keyguard = 0, scene_check = 0;
        uint64_t background_return = 0, dimensions = 0;
        // Cached half extents used by the split effect and its reported bounds.
        std::array<uint64_t, 4> extents{};
        uint64_t inset = 0;
        uint64_t draw_branch = 0;
        std::array<uint64_t, 2> returns{};
        std::array<unsigned, 2> tops{};
        enum PathOp { New, Move, Line, Cubic, Close, Draw, Drop, Count };
        std::array<uint64_t, Count> paths{};
    };

    // Missing icon support leaves the action gate available.
    QuickSwitchPlan resolve_quick_switch(const resolve::ElfSnapshot &, const BackHapticSites &);
} // namespace mihelper
