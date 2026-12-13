#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    struct LineGesturePlan {
        uint64_t stock_gate = 0;
        unsigned gate_register = 0;
        std::array<uint64_t, 2> action_returns{};
        std::array<uint64_t, 2> gesture_returns{}; // Double tap, long press.
        uint64_t bridge_return = 0;
        uint64_t long_press_pool_slot = 0;
        int32_t action_trigger_slot = 0;
        std::vector<resolve::Function> evidence;
    };

    bool resolve_line_gesture(const resolve::ElfSnapshot &image, LineGesturePlan &plan);
}
