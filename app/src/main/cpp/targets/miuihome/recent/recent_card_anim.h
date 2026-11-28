#pragma once

#include "core/image.h"
#include "entry/native_api.h"
#include <cstdint>

namespace mihelper::resolve { struct ElfSnapshot; }

namespace mihelper {
    bool prepare_recent_card(const resolve::ElfSnapshot &, const char *&reason);

    bool install_recent_card(const Image &, const NativeApiEntries *);

    void update_recent_card(bool enabled, uint64_t epoch, uint64_t revision, uint64_t expires);

    void disable_recent_card();
}
