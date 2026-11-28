#include "clear_button.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/clear_button_resolver.h"
#include <cstring>

namespace mihelper {
    namespace {
        constexpr uint64_t ns_per_ms = 1000000;
        std::atomic<uint64_t> policy{0};
        ClearButtonPlan plan{};
        std::array<InstructionHook, std::tuple_size_v<decltype(plan.sites)>> hooks;

        void update_visibility(NativeContext &context, void *data) {
            const auto current = policy.load(std::memory_order_acquire);
            if (!current) return;
            const auto now = monotonic_ns();
            if (!now || now / ns_per_ms >= (current >> 2)) return;
            const auto mode = current & 3;
            const auto &site = *static_cast<const ClearButtonSite *>(data);
            const auto action = site.action;
            const auto dart_true = context.x(22) + 0x20;
            const auto dart_false = context.x(22) + 0x30;
            if (action == ClearButtonAction::ShowWhenEmpty) {
                // Only the immediately following CBZ consumes this value. The
                // next instruction reloads the register with the scene flag.
                const auto reg = site.word & 31;
                if (mode == 1 && context.w(reg) == 0) context.set_w(reg, 2);
            } else if (action == ClearButtonAction::Show) {
                if (mode == 1 && context.x(0) == dart_false) context.set_x(0, dart_true);
            } else if (action == ClearButtonAction::HidePhone) {
                if (mode == 2 && context.x(0) == dart_true) context.set_x(0, dart_false);
            } else if (mode == 2) {
                // Read the same constant widget the validated Dart fallback
                // loads from this isolate's live object pool. Do not retain it.
                const auto pool = context.x(27);
                const auto offset = plan.empty_widget_pool_offset;
                if (pool < 4096 || (pool & 7) || pool > UINTPTR_MAX - offset - sizeof(uintptr_t))
                    return;
                uintptr_t empty;
                std::memcpy(&empty, reinterpret_cast<const void *>(pool + offset), sizeof(empty));
                if (empty >= 4096 && (empty & 7) == 1 &&
                    empty != context.x(22) && empty != dart_true && empty != dart_false)
                    context.set_x(0, empty);
            }
        }
    }

    bool prepare_clear_button(const resolve::ElfSnapshot &snapshot) {
        return resolve_clear_button(snapshot, plan);
    }

    bool install_clear_button(const Image &image, const resolve::ElfSnapshot &snapshot,
                              const NativeApiEntries *api) {
        if (!snapshot.matches_live_code(image, plan.evidence)) return false;
        for (size_t i = 0; i < hooks.size(); ++i) {
            auto &site = plan.sites[i];
            if (!hooks[i].install(image, site.offset, site.word, update_visibility, &site, api,
                                  true))
                return false;
        }
        return true;
    }

    void update_clear_button(uint32_t mode, uint64_t expires) {
        policy.store(mode ? ((expires / ns_per_ms) << 2) | mode : 0, std::memory_order_release);
    }
}
