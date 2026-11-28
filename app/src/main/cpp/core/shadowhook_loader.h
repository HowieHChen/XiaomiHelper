#pragma once

namespace mihelper {
// Native-only Maven/AAR bootstrap. Redirect only ShadowHook's own dlopen
// import for its helper DSO to the sibling APK/library path. Worker only.
    bool prepare_shadowhook_loader(void *engine_entry);
}
