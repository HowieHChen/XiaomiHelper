#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    struct ColorSchemePlan {
        uint64_t wallpaper = 0;
        uint64_t status_set = 0;
        uint64_t status_get = 0;
        uint64_t status_restore = 0;
        std::array<uint64_t, 2> icon_text{};
        std::array<uint64_t, 2> folder_text{};
        std::vector<resolve::Function> evidence;
    };

    bool resolve_color_scheme(const resolve::ElfSnapshot &image, ColorSchemePlan &plan);
}
