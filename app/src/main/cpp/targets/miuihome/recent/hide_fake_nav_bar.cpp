#include "hide_fake_nav_bar.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/fake_nav_bar_resolver.h"

namespace mihelper {
    namespace {
        FakeNavBarPlan plan{};
        uint32_t paint_word = 0, branch_word = 0;
        InstructionHook paint_hook, branch_hook;
        std::atomic<uint64_t> lease{0};

        bool enabled() {
            const auto expires = lease.load(std::memory_order_acquire);
            if (!expires) return false;
            const auto now = monotonic_ns();
            return now && now < expires;
        }

        void collapse_pill(NativeContext &context, void *) {
            // The original FADD computes right = left + width. Feed it zero width.
            if (enabled()) context.set_d(0, 0.0);
        }

        void keep_system_nav_bar(NativeContext &context, void *) {
            const auto dart_null = context.x(22);
            if (enabled() && context.x(0) == dart_null + 0x20)
                context.set_x(0, dart_null + 0x30);
        }
    }

    bool prepare_hide_fake_nav_bar(const resolve::ElfSnapshot &snapshot) {
        if (!resolve_fake_nav_bar(snapshot, plan)) return false;
        paint_word = snapshot.word(plan.collapse_paint).value_or(0);
        branch_word = snapshot.word(plan.skip_hide).value_or(0);
        return true;
    }

    bool install_hide_fake_nav_bar(const Image &image, const resolve::ElfSnapshot &snapshot,
                                   const NativeApiEntries *api) {
        if (!snapshot.matches_live_code(image, plan.evidence)) return false;
        return paint_hook.install(image, plan.collapse_paint, paint_word, collapse_pill, nullptr,
                                  api, true) &&
               branch_hook.install(image, plan.skip_hide, branch_word, keep_system_nav_bar, nullptr,
                                   api, true);
    }

    void update_hide_fake_nav_bar(uint64_t expires) {
        lease.store(expires, std::memory_order_release);
    }
}
