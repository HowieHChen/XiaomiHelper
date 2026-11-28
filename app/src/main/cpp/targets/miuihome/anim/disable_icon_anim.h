#pragma once

#include "core/image.h"
#include "entry/native_api.h"

namespace mihelper::resolve { struct ElfSnapshot; }

namespace mihelper {
    bool prepare_icon_anim(const resolve::ElfSnapshot &snapshot);

    bool install_icon_anim(const Image &image, const resolve::ElfSnapshot &snapshot,
                           const NativeApiEntries *api);

    void update_icon_anim(uint32_t options, uint64_t expires);
}
