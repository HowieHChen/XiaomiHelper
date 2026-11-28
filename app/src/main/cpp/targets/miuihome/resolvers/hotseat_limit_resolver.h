#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    struct HotseatLimitPlan {
        std::array<uint64_t, 2> capacity_sites{};
        uint64_t overflow_site = 0;
        uint32_t stock_overflow_limit = 0;
        std::array<uint64_t, 2> position_returns{};
        uint64_t drag_position_mode = 0, drag_position_gap = 0, drag_seat_gap = 0;
        int32_t position_count_slot = 0, screen_width = 0, item_count = 0;
        uint32_t stock_capacity = 0;
        std::vector<resolve::Function> evidence;
    };

    bool resolve_hotseat_limit(const resolve::ElfSnapshot &image, HotseatLimitPlan &plan);
}
