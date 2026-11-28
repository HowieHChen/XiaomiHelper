#pragma once

#include "core/resolve/elf_snapshot.h"

namespace mihelper {
    struct RealMemoryPlan {
        uint64_t total, available, formatter;
        int32_t closure_slot, context_field;
        std::vector<resolve::Function> evidence;
    };

    bool resolve_real_memory(const resolve::ElfSnapshot &image, RealMemoryPlan &plan);
}
