#include "core/image.h"
#include <cstring>
#include <link.h>

namespace mihelper {
    bool Image::contains(uintptr_t address, size_t size, uint32_t flags) const {
        if (size > UINTPTR_MAX - address) return false;
        for (size_t i = 0; i < header_count; ++i) {
            const auto &p = headers[i];
            if (p.p_type != PT_LOAD || (p.p_flags & flags) != flags) continue;
            const uintptr_t begin = bias + p.p_vaddr;
            if (begin <= address && address + size >= address &&
                address + size <= begin + p.p_memsz)
                return true;
        }
        return false;
    }

    bool Image::word(uintptr_t va, uint32_t expected) const {
        uint32_t value = 0;
        if (!contains(bias + va, sizeof(value), PF_R | PF_X)) return false;
        std::memcpy(&value, reinterpret_cast<void *>(bias + va), sizeof(value));
        return value == expected;
    }

    void **find_jump_slot(const Image &image, const char *symbol) {
        const Elf64_Dyn *dynamic = nullptr;
        size_t dynamic_count = 0;
        for (size_t i = 0; i < image.header_count; ++i) {
            const auto &p = image.headers[i];
            if (p.p_type == PT_DYNAMIC) {
                dynamic = reinterpret_cast<const Elf64_Dyn *>(image.bias + p.p_vaddr);
                dynamic_count = p.p_memsz / sizeof(Elf64_Dyn);
            }
        }
        if (!dynamic || !image.contains(reinterpret_cast<uintptr_t>(dynamic),
                                        dynamic_count * sizeof(Elf64_Dyn)))
            return nullptr;
        auto pointer = [&](uintptr_t value) {
            return image.contains(value, 1) ? value : image.bias + value;
        };
        uintptr_t symbols = 0, strings = 0, relocations = 0;
        size_t string_size = 0, relocation_size = 0;
        bool rela = false, symbol_size_ok = false;
        for (size_t i = 0; i < dynamic_count && dynamic[i].d_tag != DT_NULL; ++i) {
            const auto &d = dynamic[i];
            switch (d.d_tag) {
                case DT_SYMTAB:
                    symbols = pointer(d.d_un.d_ptr);
                    break;
                case DT_STRTAB:
                    strings = pointer(d.d_un.d_ptr);
                    break;
                case DT_STRSZ:
                    string_size = d.d_un.d_val;
                    break;
                case DT_JMPREL:
                    relocations = pointer(d.d_un.d_ptr);
                    break;
                case DT_PLTRELSZ:
                    relocation_size = d.d_un.d_val;
                    break;
                case DT_PLTREL:
                    rela = d.d_un.d_val == DT_RELA;
                    break;
                case DT_SYMENT:
                    symbol_size_ok = d.d_un.d_val == sizeof(Elf64_Sym);
                    break;
                default:
                    break;
            }
        }
        if (!rela || !symbol_size_ok || !symbols || !strings || !relocations ||
            relocation_size % sizeof(Elf64_Rela) || relocation_size > 1024 * 1024 ||
            !image.contains(strings, string_size) ||
            !image.contains(relocations, relocation_size))
            return nullptr;
        void **result = nullptr;
        const auto *entries = reinterpret_cast<const Elf64_Rela *>(relocations);
        for (size_t i = 0; i < relocation_size / sizeof(Elf64_Rela); ++i) {
            const auto &r = entries[i];
            if (ELF64_R_TYPE(r.r_info) != R_AARCH64_JUMP_SLOT) continue;
            const uintptr_t address = symbols + ELF64_R_SYM(r.r_info) * sizeof(Elf64_Sym);
            if (!image.contains(address, sizeof(Elf64_Sym))) return nullptr;
            const auto *s = reinterpret_cast<const Elf64_Sym *>(address);
            if (s->st_name >= string_size) return nullptr;
            const char *name = reinterpret_cast<const char *>(strings + s->st_name);
            if (!std::memchr(name, 0, string_size - s->st_name)) return nullptr;
            if (std::strcmp(name, symbol)) continue;
            const uintptr_t slot = image.bias + r.r_offset;
            if (result || slot % alignof(void *) || !image.contains(slot, sizeof(void *)))
                return nullptr;
            result = reinterpret_cast<void **>(slot);
        }
        return result;
    }
}
