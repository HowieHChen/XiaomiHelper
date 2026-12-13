#pragma once

#include "core/resolve/elf_snapshot.h"
#include "entry/native_api.h"

namespace mihelper {
    bool prepare_line_gesture(const resolve::ElfSnapshot &snapshot);
    bool install_line_gesture(const Image &image, const resolve::ElfSnapshot &snapshot,
                              const NativeApiEntries *api);
    void update_line_gesture(unsigned double_tap, unsigned long_press, uint64_t expires);

    // Queues work for the existing Home control worker.
    bool queue_line_gesture(unsigned gesture, unsigned action, uint64_t expires);
}
