#pragma once

#include "core/resolve/elf_snapshot.h"
#include <vector>

namespace mihelper {
// ELF-relative addresses and decoded register roles; no ROM offsets.
// Immutable before publishing image_bias to the callback threads.
    struct BackHapticSites {
        uint64_t ready_return = 0, release_return = 0, action_result = 0;
        uint64_t permission_site = 0, plt_branch = 0, argument = 0;
        uint32_t action_word = 0, permission_word = 0, branch_word = 0;
        uint8_t back_register = 0, permission_register = 0, branch_register = 0;
        uint64_t ready_flag_site = 0, ready_mode_site = 0;
        uint64_t ball_return = 0, sidebar_return = 0;
        uint32_t ready_flag_word = 0, ready_mode_word = 0, ready_mode_value = 0;
        uint8_t ready_flag_register = 0, ready_mode_register = 0;
        uint64_t start_site = 0, haptic_guard = 0;
        uint32_t start_word = 0;
        uint8_t start_flag_register = 0;
    };
    struct BackHapticPlan {
        BackHapticSites sites;
        struct Check {
            uint64_t offset;
            uint32_t word;
        };
        std::vector<Check> checks;
    };

// Returns a diagnostic stage, never a candidate chosen merely by proximity.
// No installation, live writes, fallback ROM addresses or global text digest.
    bool
    resolve_back_haptic(const resolve::ElfSnapshot &image, BackHapticPlan &out, const char *&error);

    namespace detail {
        bool resolve_ready_extension(const resolve::ElfSnapshot &image,
                                     const std::vector<resolve::Function> &functions,
                                     resolve::Function ready, uint64_t haptic_plt,
                                     unsigned release_mode,
                                     BackHapticPlan &out, const char *&error);
    }
}
