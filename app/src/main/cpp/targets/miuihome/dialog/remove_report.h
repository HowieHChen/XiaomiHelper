#pragma once

#include "core/image.h"
#include "entry/native_api.h"

namespace mihelper::resolve { struct ElfSnapshot; }

namespace mihelper {
    bool prepare_remove_report(const resolve::ElfSnapshot &snapshot);

    bool install_remove_report(const Image &image, const resolve::ElfSnapshot &snapshot,
                               const NativeApiEntries *api);

    void update_remove_report(uint64_t expires);
}
