#include "core/clock.h"
#include <ctime>

namespace mihelper {
    uint64_t monotonic_ns() {
        timespec time{};
        if (clock_gettime(CLOCK_MONOTONIC, &time)) return 0;
        return uint64_t(time.tv_sec) * 1000000000ULL + time.tv_nsec;
    }
}
