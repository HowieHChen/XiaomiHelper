#include "force_color_scheme.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/color_scheme_resolver.h"

namespace mihelper {
    namespace {
        constexpr uint64_t ns_per_ms = 1000000;
        std::atomic<uint64_t> policy{0};
        ColorSchemePlan plan{};
        InstructionHook wallpaper, status_set, status_get, status_restore;
        std::array<InstructionHook, 2> icon_text, folder_text;

        unsigned preference(unsigned shift) {
            const auto current = policy.load(std::memory_order_acquire);
            const auto mode = (current >> shift) & 3;
            if (!mode) return 0;
            const auto now = monotonic_ns();
            return now && now / ns_per_ms < (current >> 4) ? unsigned(mode) : 0;
        }

        void wallpaper_mode(NativeContext &context, void *) {
            const auto mode = preference(0);
            if (mode) context.set_x(2, mode == 2 ? 4 : 0);
        }

        void status_mode(NativeContext &context, void *) {
            const auto mode = preference(2);
            if (mode) context.set_x(2, mode == 2 ? 0 : 1);
        }

        void icon_text_mode(NativeContext &context, void *) {
            const auto mode = preference(0);
            // The following ADD decompresses the original wallpaper-light bool.
            if (mode) context.set_w(1, uint32_t(context.x(22) + (mode == 2 ? 0x20 : 0x30)));
        }

        void folder_text_mode(NativeContext &context, void *) {
            const auto mode = preference(0);
            if (mode) context.set_x(0, context.x(22) + (mode == 2 ? 0x20 : 0x30));
        }

        void status_brightness(NativeContext &context, void *) {
            const auto mode = preference(2);
            const auto light_background = context.x(22) + 0x20;
            const auto dark_background = context.x(22) + 0x30;
            if (mode && (context.x(0) == light_background || context.x(0) == dark_background))
                context.set_x(0, mode == 2 ? light_background : dark_background);
        }
    }

    bool prepare_color_scheme(const resolve::ElfSnapshot &snapshot) {
        return resolve_color_scheme(snapshot, plan);
    }

    bool install_color_scheme(const Image &image, const resolve::ElfSnapshot &snapshot,
                              const NativeApiEntries *api) {
        if (!snapshot.matches_live_code(image, plan.evidence)) return false;
        const auto install = [&](InstructionHook &hook, uint64_t site, InstructionCallback callback) {
            const auto word = snapshot.word(site);
            return word && hook.install(image, site, *word, callback, nullptr, api, true);
        };
        for (size_t i = 0; i < icon_text.size(); ++i)
            if (!install(icon_text[i], plan.icon_text[i], icon_text_mode)) return false;
        for (size_t i = 0; i < folder_text.size(); ++i)
            if (!install(folder_text[i], plan.folder_text[i], folder_text_mode)) return false;
        return install(wallpaper, plan.wallpaper, wallpaper_mode) &&
               install(status_set, plan.status_set, status_mode) &&
               install(status_get, plan.status_get, status_brightness) &&
               (!plan.status_restore || install(status_restore, plan.status_restore, status_brightness));
    }

    void update_color_scheme(uint32_t options, uint64_t expires) {
        policy.store(options ? ((expires / ns_per_ms) << 4) | options : 0,
                     std::memory_order_release);
    }
}
