#pragma once

#include "core/resolve/elf_snapshot.h"

namespace mihelper {
    struct RemoveReportPlan {
        resolve::Function predicate;
        resolve::Function dialog;
        uint64_t site;
        uint32_t word;
    };

    bool resolve_remove_report(const resolve::ElfSnapshot &image, RemoveReportPlan &plan);
}
