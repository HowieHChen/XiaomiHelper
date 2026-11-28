#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    enum class ClearButtonAction {
        Show, HidePhone, HideDock, ShowWhenEmpty
    };

    struct ClearButtonSite {
        uint64_t offset;
        uint32_t word;
        ClearButtonAction action;
    };

    struct ClearButtonPlan {
        std::array<ClearButtonSite, 6> sites;
        std::array<resolve::Function, 7> evidence;
        uint32_t empty_widget_pool_offset;
    };

    bool resolve_clear_button(const resolve::ElfSnapshot &image, ClearButtonPlan &plan);
}
