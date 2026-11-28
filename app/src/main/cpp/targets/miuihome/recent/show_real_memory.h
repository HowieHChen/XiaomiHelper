#pragma once

#include "core/resolve/elf_snapshot.h"
#include "entry/native_api.h"

namespace mihelper {
    bool prepare_real_memory(const resolve::ElfSnapshot &snapshot);
    bool install_real_memory(const Image &image, const resolve::ElfSnapshot &snapshot,
                             const NativeApiEntries *api);
    void update_real_memory(uint64_t expires);
}
