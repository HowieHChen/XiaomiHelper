#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    struct FakeNavBarPlan {
        uint64_t collapse_paint = 0, skip_hide = 0;
        std::array<resolve::Function, 5> evidence{};
    };

    bool resolve_fake_nav_bar(const resolve::ElfSnapshot &image, FakeNavBarPlan &plan);
}
