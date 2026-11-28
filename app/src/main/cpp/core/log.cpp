#include "core/log.h"
#include "core/clock.h"
#include <atomic>

namespace mihelper {
    namespace {
        std::atomic<uint64_t> logging_deadline{0};
    }

    void configure_native_logging(bool enabled, uint64_t deadline_ns) {
        logging_deadline.store(enabled ? deadline_ns : 0, std::memory_order_release);
    }

    bool native_logging_enabled() {
        const auto deadline = logging_deadline.load(std::memory_order_acquire);
        if (!deadline) return false;
        const auto now = monotonic_ns();
        return now && now < deadline;
    }
}
