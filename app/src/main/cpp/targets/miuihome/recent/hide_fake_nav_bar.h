#pragma once

#include "core/image.h"
#include "entry/native_api.h"

namespace mihelper::resolve { struct ElfSnapshot; }

namespace mihelper {
    bool prepare_hide_fake_nav_bar(const resolve::ElfSnapshot &snapshot);
    bool install_hide_fake_nav_bar(const Image &image, const resolve::ElfSnapshot &snapshot,
                                   const NativeApiEntries *api);
    void update_hide_fake_nav_bar(uint64_t expires);
}
