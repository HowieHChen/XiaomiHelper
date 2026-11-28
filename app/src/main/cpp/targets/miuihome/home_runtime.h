#pragma once

#include "entry/native_api.h"

namespace mihelper {
// Called by native_init and library-loaded notifications. Owns Home process
// selection and starts at most one detached configuration worker per PID.
    void start_home_runtime(const NativeApiEntries *api);
    void notify_home_library_loaded(const char *name);
}
