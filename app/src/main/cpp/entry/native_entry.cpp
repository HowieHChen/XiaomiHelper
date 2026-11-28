#include "entry/native_api.h"
#include "targets/miuihome/home_runtime.h"

namespace {
    const NativeApiEntries *backend = nullptr;

    void library_loaded(const char *name, void *) {
        mihelper::start_home_runtime(backend);
        mihelper::notify_home_library_loaded(name);
    }
}
extern "C" __attribute__((visibility("default"), used))
LibraryLoaded native_init(const NativeApiEntries *entries) {
    if (!entries || !entries->hook_func || !entries->unhook_func) return nullptr;
    backend = entries;
    mihelper::start_home_runtime(entries);
    return library_loaded;
}
