#pragma once

#include "core/image.h"
#include "entry/native_api.h"

namespace mihelper::resolve { struct ElfSnapshot; }

namespace mihelper {
    bool prepare_clear_button(const resolve::ElfSnapshot &snapshot);

    bool install_clear_button(const Image &image, const resolve::ElfSnapshot &snapshot,
                              const NativeApiEntries *api);

    void update_clear_button(uint32_t mode, uint64_t expires);
}
