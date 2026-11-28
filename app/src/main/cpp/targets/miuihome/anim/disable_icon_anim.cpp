#include "disable_icon_anim.h"
#include "bridge/control_protocol.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/icon_anim_resolver.h"

namespace mihelper {
    namespace {
        constexpr uint64_t ns_per_ms = 1000000;
        std::atomic<uint64_t> policy{0};
        IconAnimPlan plan{};
        std::array<InstructionHook, std::tuple_size_v<decltype(plan.sites)>> hooks;
        uintptr_t child_down_return = 0;

        void apply_option(NativeContext &context, void *data) {
            const uint64_t current = policy.load(std::memory_order_acquire);
            if (!current) return;
            const auto now = monotonic_ns();
            if (!now || now / ns_per_ms >= (current >> 4)) return;
            const auto &site = *static_cast<const IconAnimSite *>(data);
            const auto reg = site.value_register;
            using Action = IconAnimAction;
            switch (site.action) {
                case Action::IconScale:
                    if (current & kIconZoom) context.set_d(reg, 1.0);
                    break;
                case Action::IconMask:
                case Action::FolderMask: {
                    const auto option = site.action == Action::IconMask ? kIconDarken : kFolderDarken;
                    // Recognize Dart true before feeding false to the original renderer.
                    if ((current & option) && context.x(reg) == context.x(22) + 0x20)
                        context.set_x(reg, context.x(22) + 0x30);
                    break;
                }
                case Action::FolderScale:
                    if (current & kFolderZoom) context.set_d(reg, 1.0);
                    break;
                case Action::FolderChildAlpha:
                    if ((current & kFolderDarken) && context.lr() == child_down_return)
                        context.set_d(reg, 0.0);
                    break;
            }
        }
    }

    bool prepare_icon_anim(const resolve::ElfSnapshot &snapshot) {
        return resolve_icon_anim(snapshot, plan);
    }

    bool install_icon_anim(const Image &image, const resolve::ElfSnapshot &snapshot,
                           const NativeApiEntries *api) {
        if (!snapshot.matches_live_code(image, plan.windows)) return false;
        child_down_return = image.bias + plan.folder_child_down_return;
        for (size_t i = 0; i < hooks.size(); ++i) {
            auto &site = plan.sites[i];
            if (!hooks[i].install(image, site.offset, site.word, apply_option, &site, api, true))
                return false;
        }
        return true;
    }

    void update_icon_anim(uint32_t options, uint64_t expires) {
        // Publish the four options and their lease in one atomic update.
        policy.store(options ? ((expires / ns_per_ms) << 4) | options : 0,
                     std::memory_order_release);
    }
}
