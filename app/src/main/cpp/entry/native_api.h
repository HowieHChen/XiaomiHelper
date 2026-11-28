#pragma once

#include <cstdint>

// LSPosed native ABI. HYOS injection is supplied by the installed framework.
struct NativeApiEntries {
    uint32_t version;

    int (*hook_func)(void *, void *, void **);

    int (*unhook_func)(void *);
};

using LibraryLoaded = void (*)(const char *, void *);
