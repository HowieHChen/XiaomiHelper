#pragma once

#include <cstddef>
#include <cstdint>
#include <elf.h>

namespace mihelper {
    struct Image {
        uintptr_t bias = 0;
        const Elf64_Phdr *headers = nullptr;
        size_t header_count = 0;
        char path[1024]{};

        bool contains(uintptr_t address, size_t size, uint32_t flags = PF_R) const;

        bool word(uintptr_t va, uint32_t expected) const;
    };

    void **find_jump_slot(const Image &image, const char *symbol);
}
