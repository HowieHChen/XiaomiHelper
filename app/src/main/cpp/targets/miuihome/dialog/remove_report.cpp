#include "remove_report.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/remove_report_resolver.h"

namespace mihelper {
    namespace {
        RemoveReportPlan plan{};
        InstructionHook hook;
        std::atomic<uint64_t> lease{0};

        void hide_report(NativeContext &context, void *) {
            const auto expires = lease.load(std::memory_order_acquire);
            if (!expires) return;
            const auto now = monotonic_ns();
            if (now && now < expires && context.x(0) == context.x(22) + 0x20)
                context.set_x(0, context.x(22) + 0x30);
        }
    }

    bool prepare_remove_report(const resolve::ElfSnapshot &snapshot) {
        return resolve_remove_report(snapshot, plan);
    }

    bool install_remove_report(const Image &image, const resolve::ElfSnapshot &snapshot,
                               const NativeApiEntries *api) {
        const resolve::Function ranges[] = {plan.predicate, plan.dialog};
        if (!snapshot.matches_live_code(image, ranges)) return false;
        return hook.install(image, plan.site, plan.word, hide_report, nullptr, api, true);
    }

    void update_remove_report(uint64_t expires) {
        lease.store(expires, std::memory_order_release);
    }
}
