#pragma once

#include "entry/native_api.h"
#include <cstddef>
#include <cstdint>

namespace mihelper {
// Initialize/register on the single native control worker, before exposing
// hooks. The madvise callback only reads the published atomic page set.
    size_t native_page_size();

    bool protect_native_range(uintptr_t address, size_t length);

    bool ensure_native_page_guard(const NativeApiEntries *api);

    int mapping_protection(uintptr_t address);
}
