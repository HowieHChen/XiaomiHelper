#pragma once

#include "core/image.h"
#include <cstring>

namespace mihelper {
    // Worker only. The haptic snapshot spans whole functions, including the
    // predictive FDIV, Sidebar mode and animation. Admit exactly the verified
    // single-word change recorded immediately after a successful install.
    struct BackPatch {
        uintptr_t address = 0;
        uint32_t original = 0, replacement = 0;

        void record(uintptr_t pc, uint32_t word) {
            address = pc;
            original = word;
            std::memcpy(&replacement, reinterpret_cast<const void *>(pc), sizeof(replacement));
        }

        bool matches(const Image &image, uintptr_t offset, uint32_t word) const {
            return address && address == image.bias + offset && original == word &&
                   image.word(offset, replacement);
        }
    };

    inline BackPatch inset_patch;
    inline BackPatch predictive_patch, sidebar_patch, dimensions_patch;
} // namespace mihelper
