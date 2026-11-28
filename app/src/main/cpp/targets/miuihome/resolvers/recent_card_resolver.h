#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    enum class RecentAction {
        FollowY, FollowScale, FollowAlpha, StackY, StackScale,
        ExitY, ExitScale, ExitAlpha, StackExitScale, ReleaseThreshold
    };
    struct RecentSite {
        uint64_t offset = 0;
        uint32_t word = 0;
        RecentAction action{};
    };
    struct RecentCardPlan {
        std::array<RecentSite, 10> sites{};
        unsigned release_state_register = 0, threshold_register = 0, release_scale_register = 0;
        // A follow renderer may use the caller's state directly and spill only
        // its derived transform. The call boundary still identifies the parent.
        bool follow_state_in_parent = false;
        unsigned follow_y_register = 1, follow_scale_register = 0, follow_alpha_register = 0;
        unsigned stack_y_register = 0, stack_scale_register = 0, stack_exit_scale_register = 0;
        int32_t state_slot = 0, drag_raw_slot = 0;
        int32_t swipe_field = 0, height_field = 0, widget_field = 0, type_field = 0;
        int32_t scale_field = 0, y_field = 0, alpha_field = 0, enum_index = 0, double_field = 0;
        uint64_t follow_return = 0, drag_return = 0, dismiss_return = 0;
        std::array<uint64_t, 2> exit_returns{};
        std::vector<resolve::Function> functions;
    };

    bool resolve_recent_card(const resolve::ElfSnapshot &, RecentCardPlan &, const char *&reason);
}
