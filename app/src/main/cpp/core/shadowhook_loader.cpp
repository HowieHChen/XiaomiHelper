#include "core/shadowhook_loader.h"
#include "core/image.h"
#include "core/memory_guard.h"
#include <cstring>
#include <dlfcn.h>
#include <link.h>
#include <sys/mman.h>

namespace mihelper {
    namespace {
        using Dlopen = void *(*)(const char *, int);
        void *shadow_dlopen_original = nullptr;
        char shadow_helper_path[1200]{};
        void **shadow_dlopen_slot = nullptr;

        void *shadow_dlopen(const char *name, int flags) {
            const auto original = reinterpret_cast<Dlopen>(__atomic_load_n(&shadow_dlopen_original,
                                                                           __ATOMIC_ACQUIRE));
            if (!original) return nullptr;
            // This shim is installed in libshadowhook's GOT only. No process-wide
            // dlopen replacement or namespace/search-path mutation is performed.
            return original(
                    name && !std::strcmp(name, "libshadowhook_nothing.so") ? shadow_helper_path
                                                                           : name, flags);
        }

    }

    bool prepare_shadowhook_loader(void *engine_entry) {
        struct Search {
            uintptr_t address{};
            Image image{};
            bool found = false;
        } search{reinterpret_cast<uintptr_t>(engine_entry)};
        if (!engine_entry) return false;
        dl_iterate_phdr([](dl_phdr_info *info, size_t, void *raw) {
            auto &s = *static_cast<Search *>(raw);
            for (size_t i = 0; i < info->dlpi_phnum; ++i) {
                const auto &p = info->dlpi_phdr[i];
                if (p.p_type != PT_LOAD || !(p.p_flags & PF_X) ||
                    s.address < info->dlpi_addr + p.p_vaddr ||
                    s.address - (info->dlpi_addr + p.p_vaddr) >= p.p_memsz)
                    continue;
                if (!info->dlpi_name || std::strlen(info->dlpi_name) >= sizeof(s.image.path))
                    return 1;
                s.image.bias = info->dlpi_addr;
                s.image.headers = info->dlpi_phdr;
                s.image.header_count = info->dlpi_phnum;
                std::strcpy(s.image.path, info->dlpi_name);
                s.found = true;
                return 1;
            }
            return 0;
        }, &search);
        if (!search.found) return false;
        void **slot = find_jump_slot(search.image, "dlopen");
        if (!slot) return false;
        if (shadow_dlopen_slot)
            return slot == shadow_dlopen_slot &&
                   __atomic_load_n(slot, __ATOMIC_ACQUIRE) ==
                   reinterpret_cast<void *>(shadow_dlopen);
        const char *slash = std::strrchr(search.image.path, '/');
        if (!slash || std::strcmp(slash + 1, "libshadowhook.so") != 0) return false;
        const size_t directory_size = size_t(slash - search.image.path) + 1;
        constexpr char helper[] = "libshadowhook_nothing.so";
        if (directory_size + sizeof(helper) > sizeof(shadow_helper_path)) return false;
        std::memcpy(shadow_helper_path, search.image.path, directory_size);
        std::memcpy(shadow_helper_path + directory_size, helper, sizeof(helper));
        const size_t page_size = native_page_size();
        if (!page_size) return false;
        const auto address = reinterpret_cast<uintptr_t>(slot);
        const int protection = mapping_protection(address);
        void *expected = dlsym(RTLD_DEFAULT, "dlopen");
        if (!expected || __atomic_load_n(slot, __ATOMIC_ACQUIRE) != expected || protection < 0 ||
            !(protection & PROT_READ) || (protection & PROT_EXEC) ||
            !protect_native_range(address, 1))
            return false;
        __atomic_store_n(&shadow_dlopen_original, expected, __ATOMIC_RELEASE);
        void *page = reinterpret_cast<void *>(address & ~(page_size - 1));
        if (mprotect(page, page_size, protection | PROT_WRITE)) return false;
        void *observed = expected;
        const bool installed = __atomic_compare_exchange_n(slot, &observed,
                                                           reinterpret_cast<void *>(shadow_dlopen),
                                                           false, __ATOMIC_ACQ_REL,
                                                           __ATOMIC_ACQUIRE);
        if (mprotect(page, page_size, protection)) {
            if (installed) {
                observed = reinterpret_cast<void *>(shadow_dlopen);
                __atomic_compare_exchange_n(slot, &observed, expected, false, __ATOMIC_ACQ_REL,
                                            __ATOMIC_ACQUIRE);
            }
            mprotect(page, page_size, protection);
            return false;
        }
        if (!installed) return false;
        shadow_dlopen_slot = slot;
        return true;
    }
}
