#include "minus_settings.h"
#include "targets/miuihome/home_image.h"
#include "targets/miuihome/resolvers/minus_settings_resolver.h"
#include "core/instruction_hook.h"
#include "core/log.h"
#include <atomic>

namespace mihelper {
    namespace {
        constexpr size_t count = static_cast<size_t>(MinusPoint::Count);

        struct HookPoint {
            InstructionHook hook;
            MinusPoint point;
            unsigned reg{};
        };

        std::array<HookPoint, count> hooks;
        std::atomic<bool> installed{false}, country_ready{false};
        thread_local MinusSettingsStartup startup;

        void change_dart_bool(NativeContext &context, unsigned reg, bool value) {
            const auto dart_null = context.x(22);
            const auto dart_true = dart_null + 0x20;
            const auto dart_false = dart_null + 0x30;
            const auto current = context.x(reg);
            if (current == dart_true || current == dart_false)
                context.set_x(reg, value ? dart_true : dart_false);
        }

        void handle_point(NativeContext &context, void *data) {
            if (!installed.load(std::memory_order_acquire)) return;
            const auto &site = *static_cast<const HookPoint *>(data);
            const bool ready = country_ready.load(std::memory_order_acquire);
            if (startup.apply(site.point, site.reg, context, ready))
                country_ready.store(true, std::memory_order_release);
        }

        bool in_rust(MinusPoint point) {
            return point == MinusPoint::RustCanSwitch || point == MinusPoint::CountryAppVault;
        }
    }

    bool MinusSettingsStartup::apply(MinusPoint point, unsigned reg, NativeContext &context,
                                     bool ready) {
        const auto dart_false = context.x(22) + 0x30;
        switch (point) {
            case MinusPoint::StartControllers:
                active = true;
                country = false;
                break;
            case MinusPoint::GoogleQuery:
                if (context.x(reg) == dart_false && (active || ready)) {
                    country |= active;
                    change_dart_bool(context, reg, true);
                }
                break;
            case MinusPoint::DualControllers:
                if (country && context.x(reg) == dart_false)
                    change_dart_bool(context, reg, true);
                else
                    *this = {};
                break;
            case MinusPoint::ControllersReady: {
                const bool initialized = country;
                *this = {};
                return initialized;
            }
            case MinusPoint::SettingsEntry:
            case MinusPoint::SettingsCanSwitch:
            case MinusPoint::TitleCanSwitch:
            case MinusPoint::ReloadOnChange:
                if (ready) change_dart_bool(context, reg, true);
                break;
            case MinusPoint::LocalClick:
                if (ready) change_dart_bool(context, reg, false);
                break;
            case MinusPoint::RustCanSwitch:
                if ((ready || country) && context.w(0) <= 1)
                    context.set_w(0, 1);
                break;
            case MinusPoint::CountryAppVault:
                // This instruction is reachable only from the native country branch.
                if ((ready || country) && context.w(reg) == 1)
                    context.set_w(reg, 0);
                break;
            case MinusPoint::Count:
                break;
        }
        return false;
    }

    void MinusSettingsInstallation::try_install(const NativeApiEntries *api) {
        if (checked_) return;
        Image dart, rust;
        if (!find_dart_image(dart) || !find_launcher_image(rust)) return;
        resolve::ElfSnapshot dart_snapshot, rust_snapshot;
        resolve::SnapshotReadDiagnostics read;
        if (!resolve::snapshot_live(dart, dart_snapshot, &read) ||
            !resolve::snapshot_live(rust, rust_snapshot, &read)) {
            checked_ = !read.retryable || ++read_attempts_ >= 3;
            return;
        }
        checked_ = true;

        MinusSettingsPlan plan;
        if (!resolve_minus_settings(dart_snapshot, rust_snapshot, plan)) {
            MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native", "MinusSettings resolver declined");
            return;
        }
        for (size_t i = 0; i < count; ++i) {
            const auto &site = plan.sites[i];
            const auto point = static_cast<MinusPoint>(i);
            const auto &snapshot = in_rust(point) ? rust_snapshot : dart_snapshot;
            const auto &image = in_rust(point) ? rust : dart;
            if (!snapshot.matches_live_code(image, std::span(&site.evidence, 1))) return;
        }
        for (size_t i = 0; i < count; ++i) {
            const auto &site = plan.sites[i];
            auto &hook = hooks[i];
            hook.point = static_cast<MinusPoint>(i);
            hook.reg = site.word & 31;
            const auto &image = in_rust(hook.point) ? rust : dart;
            if (!hook.hook.install(image, site.pc, site.word, handle_point, &hook, api, true)) {
                MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native",
                       "MinusSettings installation failed at %zu", i);
                return;
            }
        }
        // Keep a single policy for the entire process lifetime. The Dart overlay
        // fields are created during startup and cannot be toggled safely in place.
        installed.store(true, std::memory_order_release);
        MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native", "MinusSettings installed");
    }
}
