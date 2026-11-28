#pragma once

#include <android/log.h>
#include <cstdint>

namespace mihelper {
    void configure_native_logging(bool enabled, uint64_t deadline_ns);
    bool native_logging_enabled();
}

// Keep formatting and argument evaluation out of the disabled path, at every level.
#define MH_LOG(...) do { \
    if (::mihelper::native_logging_enabled()) __android_log_print(__VA_ARGS__); \
} while (false)
