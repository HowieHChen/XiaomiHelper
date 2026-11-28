#include "show_real_memory.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/real_memory_resolver.h"
#include <cstdio>

namespace mihelper {
    namespace {
        RealMemoryPlan plan{};
        InstructionHook total_hook, available_hook;
        uintptr_t formatter_target = 0;
        std::atomic<uint64_t> sample{0}, lease{0};

        uint64_t read_sample() {
            auto *file = std::fopen("/proc/meminfo", "re");
            if (!file) return 0;
            char line[128];
            unsigned total = 0, available = 0;
            bool has_available = false;
            while (std::fgets(line, sizeof(line), file)) {
                char unit[3]{};
                unsigned value = 0;
                if (std::sscanf(line, "MemTotal: %u %2s", &value, unit) == 2 &&
                    std::strcmp(unit, "kB") == 0) total = value;
                if (std::sscanf(line, "MemAvailable: %u %2s", &value, unit) == 2 &&
                    std::strcmp(unit, "kB") == 0) {
                    available = value;
                    has_available = true;
                }
                if (total && has_available) break;
            }
            std::fclose(file);
            return total && has_available && available <= total ? (uint64_t(total) << 32) | available : 0;
        }

        uint64_t current_sample() {
            const auto expires = lease.load(std::memory_order_acquire);
            if (!expires) return 0;
            const auto now = monotonic_ns();
            return now && now < expires ? sample.load(std::memory_order_relaxed) : 0;
        }

        void total_memory(NativeContext &ctx, void *) {
            const auto values = current_sample();
            if (!values) return;
            const auto fp = ctx.x(29), sp = ctx.x(15), table = ctx.x(21);
            const auto distance = uint64_t(-plan.closure_slot);
            if (!sp || fp < sp || fp - sp < distance || fp - sp > 128 * 1024 ||
                (fp & 7) || !table || (table & 7))
                return;
            uintptr_t closure = 0;
            std::memcpy(&closure, reinterpret_cast<const void *>(fp - distance), sizeof(closure));
            const auto heap = ctx.x(28) << 32;
            if ((closure & 7) != 1 || closure < heap || closure - heap > UINT32_MAX - plan.context_field)
                return;
            uint32_t compressed = 0;
            std::memcpy(&compressed, reinterpret_cast<const void *>(closure + plan.context_field),
                        sizeof(compressed));
            const auto context = heap + compressed;
            if ((context & 7) != 1 || context == ctx.x(22)) return;

            // Redirect only the indexed load. The next BLR and its Dart
            // return address stay in the original code for stack maps and GC.
            const auto slot = reinterpret_cast<uintptr_t>(&formatter_target);
            ctx.set_x(30, (slot - table) >> 3);
            ctx.set_x(2, (values >> 32) * 1024);
            ctx.set_x(3, context);
        }

        void available_memory(NativeContext &ctx, void *) {
            const auto values = current_sample();
            if (values) ctx.set_x(2, uint64_t(uint32_t(values)) * 1024);
        }
    }

    bool prepare_real_memory(const resolve::ElfSnapshot &snapshot) {
        return resolve_real_memory(snapshot, plan);
    }

    bool install_real_memory(const Image &image, const resolve::ElfSnapshot &snapshot,
                             const NativeApiEntries *api) {
        if (!snapshot.matches_live_code(image, plan.evidence) ||
            plan.formatter > UINTPTR_MAX - image.bias)
            return false;
        const auto total = snapshot.word(plan.total), available = snapshot.word(plan.available);
        if (!total || !available) return false;
        formatter_target = image.bias + plan.formatter;
        return total_hook.install(image, plan.total, *total, total_memory, nullptr, api, true) &&
               available_hook.install(image, plan.available, *available, available_memory, nullptr, api, true);
    }

    void update_real_memory(uint64_t expires) {
        const auto values = expires ? read_sample() : 0;
        sample.store(values, std::memory_order_relaxed);
        lease.store(values ? expires : 0, std::memory_order_release);
    }
}
