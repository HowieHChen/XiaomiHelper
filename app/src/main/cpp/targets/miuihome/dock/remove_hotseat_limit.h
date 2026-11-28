#pragma once

#include "core/image.h"
#include "entry/native_api.h"

namespace mihelper::resolve { struct ElfSnapshot; }

namespace mihelper {
    bool prepare_hotseat_limit(const resolve::ElfSnapshot &snapshot);
    bool install_hotseat_limit(const Image &image, const resolve::ElfSnapshot &snapshot,
                               const NativeApiEntries *api);
    void update_hotseat_limit(uint64_t expires);
}
