#pragma once

#include "core/image.h"
#include "entry/native_api.h"

namespace mihelper::resolve { struct ElfSnapshot; }

namespace mihelper {
    bool prepare_color_scheme(const resolve::ElfSnapshot &snapshot);
    bool install_color_scheme(const Image &image, const resolve::ElfSnapshot &snapshot,
                              const NativeApiEntries *api);
    void update_color_scheme(uint32_t options, uint64_t expires);
}
