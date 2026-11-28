#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    enum class IconAnimAction {
        IconScale, IconMask, FolderScale, FolderMask, FolderChildAlpha
    };

    struct IconAnimSite {
        uint64_t offset;
        uint32_t word;
        IconAnimAction action;
        unsigned value_register;
    };

    struct IconAnimPlan {
        std::array<IconAnimSite, 8> sites;
        std::array<resolve::Function, 10> windows;
        uint64_t folder_child_down_return;
    };

    bool resolve_icon_anim(const resolve::ElfSnapshot &image, IconAnimPlan &plan);
}
