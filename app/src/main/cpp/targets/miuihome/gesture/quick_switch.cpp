#include "quick_switch.h"
#include "back_gesture_haptic.h"
#include "../home_runtime.h"
#include "core/clock.h"
#include "back_patches.h"
#include "core/instruction_hook.h"
#include "core/log.h"

namespace mihelper {
    namespace {
        QuickSwitchPlan plan;
        InstructionHook gate, availability_hook, offline_hook;
        uintptr_t bias;
        bool installed, attempted;
        unsigned snapshots;
        // Low two nibbles are actions. A generation retires in-flight gestures
        // on preference changes, but an ordinary lease renewal keeps them valid.
        std::atomic<uint32_t> policy{0};
        std::atomic<uint64_t> deadline{0};
        uint32_t generation;

        struct Input {
            uint32_t config;
            unsigned side, action;
            bool up, local_only;
        };
        thread_local Input input{};
        // Render callbacks can run on another thread, including during exit.
        std::atomic<uint32_t> visual{0};
        std::atomic<uint64_t> exit_time{0};

        void observe(unsigned action) {
            if (action == 2)
                return;
            if (action == 1 && input.action) {
                input.up = true;
                exit_time.store(monotonic_ns() + 500'000'000, std::memory_order_release);
                return;
            }
            input = {};
            visual.store(0, std::memory_order_release);
            if (action == 0)
                input.config = policy.load(std::memory_order_acquire);
        }

        bool enabled(uint32_t config = input.config) {
            if (!config || config != policy.load(std::memory_order_acquire))
                return false;
            const auto now = monotonic_ns();
            if (!now || now >= deadline.load(std::memory_order_acquire))
                return false;
            // The desktop caches enum+1. Never alter the system setting.
            auto *cache = reinterpret_cast<const uint8_t *>(bias + plan.mode_cache);
            return __atomic_load_n(cache, __ATOMIC_RELAXED) == 1;
        }

        bool select_side(uintptr_t receiver) {
            if (!receiver || input.up)
                return false;
            unsigned side = *reinterpret_cast<const uint8_t *>(receiver + plan.side_offset);
            if (side > 1)
                return false;
            input.side = side;
            input.action = (input.config >> (side * 4)) & 15;
            return input.action != 0;
        }

        // The helper lock is still held by the caller. A disconnected helper
        // exits before the stock keyguard and scene guards, so run those here.
        bool offline_allowed(const NativeContext &ctx, bool stop) {
            const auto holder = ctx.x(stop ? 23 : 21);
            if (!holder || !plan.keyguard || !plan.scene_check)
                return false;
            const auto *helper = reinterpret_cast<const uint8_t *>(holder + 8);
            uintptr_t service;
            std::memcpy(&service, helper, sizeof(service));
            if (service && (helper[0x38] & 1))
                return false; // includes Binder failures and connected denials
            const auto *locked = reinterpret_cast<const uint8_t *>(bias + plan.keyguard);
            if (__atomic_load_n(locked, __ATOMIC_ACQUIRE))
                return false;
            using Forbidden = unsigned (*)(unsigned, unsigned);
            auto forbidden = reinterpret_cast<Forbidden>(bias + plan.scene_check);
            return !(forbidden(helper[0x34], helper[0x35]) & 1);
        }

        void check_local_action(NativeContext &ctx, bool offline) {
            const unsigned result = offline ? 0 : 8;
            if (ctx.w(result) != 0 || !ctx.sp() || ctx.x(29) != ctx.sp() + 0x70)
                return;
            uintptr_t caller;
            std::memcpy(&caller, reinterpret_cast<const void *>(ctx.sp() + 0x78), sizeof(caller));
            const bool window = plan.window_check && caller == bias + plan.window_check;
            const bool stop = caller == bias + plan.stop_check;
            if (!window && !stop && caller != bias + plan.start_check)
                return;
            // Window expansion can precede the input observer and run on a
            // different thread. It must not create or consume a gesture.
            const auto config = window ? policy.load(std::memory_order_acquire) : input.config;
            if (!enabled(config) || (stop && (!input.up || !input.action)))
                return;
            if (offline && !offline_allowed(ctx, stop))
                return;
            if (window) {
                uintptr_t view;
                std::memcpy(&view, reinterpret_cast<const void *>(ctx.sp() + 0x80), sizeof(view));
                if (!view || plan.side_offset < 16)
                    return;
                // Saved X20 is the inner view, without the Arc header.
                const auto side = *reinterpret_cast<const uint8_t *>(view + plan.side_offset - 16);
                if (side > 1 || !((config >> (side * 4)) & 15))
                    return;
            } else {
                if (!stop) {
                    uintptr_t receiver;
                    std::memcpy(&receiver, reinterpret_cast<const void *>(ctx.sp() + 0x88),
                                sizeof(receiver));
                    if (!select_side(receiver))
                        return;
                }
                input.local_only = true;
            }
            ctx.set_w(result, 1);
        }

        void allow_local_action(NativeContext &ctx, void *) {
            check_local_action(ctx, false);
        }

        void allow_offline_action(NativeContext &ctx, void *) {
            check_local_action(ctx, true);
        }

        void start(uintptr_t receiver) {
            if (!enabled() || !select_side(receiver))
                return;
            exit_time.store(UINT64_MAX, std::memory_order_relaxed);
            visual.store((input.config & ~255u) | input.action, std::memory_order_release);
        }

        void replace(NativeContext &ctx, void *) {
            if (!input.up || !input.action || (ctx.w(8) & 255) != 0)
                return;
            const auto fp = ctx.x(29);
            if (!ctx.sp() || fp < ctx.sp() || fp - ctx.sp() > 4096 || (fp & 15))
                return;
            uintptr_t caller;
            std::memcpy(&caller, reinterpret_cast<void *>(fp + 8), sizeof(caller));
            if (caller != bias + plan.stop_return)
                return;
            const auto gesture = input;
            input = {};
            // Never request a real toolbox where the service denied it,
            // even if policy changed or the worker queue filled mid-gesture.
            if (gesture.local_only)
                ctx.set_w(8, 2);
            const auto now = monotonic_ns();
            const auto expires = deadline.load(std::memory_order_acquire);
            if (!now || now >= expires || gesture.config != policy.load(std::memory_order_acquire))
                return;
            // Preserve the native return decision and run its common cleanup.
            // A full queue falls through to the original toolbox.
            if (gesture.action == 11 || queue_home_gesture(2 + gesture.side, gesture.action, expires))
                ctx.set_w(8, 2);
        }

        constexpr BackInputObserver callbacks{observe, start};

        void install(const Image &image, const NativeApiEntries *api, HomeErrors &errors) {
            resolve::ElfSnapshot snapshot;
            if (!resolve::snapshot_live(image, snapshot)) {
                if (++snapshots >= 3) {
                    attempted = true;
                    errors.set(HomeFeature::QuickSwitch, HomeError::Snapshot);
                }
                return;
            }
            attempted = true;
            plan = resolve_quick_switch(snapshot, back_input_sites());
            bias = image.bias;
            if (!plan.gate || !image.contains(bias + plan.mode_cache, 1)) {
                errors.set(HomeFeature::QuickSwitch, HomeError::Resolve);
                return;
            }
            installed = observe_back_input(image, api, callbacks) &&
                        gate.install(image, plan.gate, 0x72001d08, replace, nullptr, api, true);
            errors.set(HomeFeature::QuickSwitch, installed ? HomeError::None : HomeError::Install);
            if (!installed)
                return;
            sidebar_patch.record(bias + plan.gate, 0x72001d08);
            if (!plan.availability ||
                !availability_hook.install(image, plan.availability, 0x36000068, allow_local_action,
                                           nullptr, api, true)) {
                errors.set(HomeFeature::QuickSwitch,
                           plan.availability ? HomeError::Install : HomeError::Resolve);
                MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native", "QuickSwitch limited to stock Sidebar apps");
            }
            if (!plan.window_check || !plan.offline_return ||
                !image.contains(bias + plan.keyguard, 1) ||
                !offline_hook.install(image, plan.offline_return, 0xa9484ff4,
                                      allow_offline_action, nullptr, api, true)) {
                errors.set(HomeFeature::QuickSwitch, plan.window_check && plan.offline_return
                                                        ? HomeError::Install : HomeError::Resolve);
                MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native", "QuickSwitch offline/window unavailable");
            }
            const bool resolved = plan.draw_branch && plan.background_return && plan.dimensions && plan.inset;
            const auto icon = !resolved ? HomeError::Resolve
                              : install_quick_switch_icon(image, api, plan) ? HomeError::None
                                                                            : HomeError::Install;
            errors.set(HomeFeature::QuickSwitchIcon, icon);
            MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native", "QuickSwitch gate=+%llx draw=+%llx iconError=%u",
                   (unsigned long long)plan.gate, (unsigned long long)plan.draw_branch, unsigned(icon));
        }
    } // namespace

    void disable_quick_switch() {
        policy.store(0, std::memory_order_release);
        visual.store(0, std::memory_order_release);
        deadline.store(0, std::memory_order_release);
    }

    void update_quick_switch(const Image &image, const NativeApiEntries *api, unsigned left,
                             unsigned right, uint64_t expires, HomeErrors &errors) {
        if (!(left || right))
            return disable_quick_switch();
        if (!attempted)
            install(image, api, errors);
        if (!installed)
            return;
        const auto actions = left | (right << 4);
        deadline.store(expires, std::memory_order_release);
        if ((policy.load(std::memory_order_relaxed) & 255) != actions)
            policy.store((++generation << 8) | actions, std::memory_order_release);
    }

    unsigned quick_switch_icon_action() {
        const auto state = visual.load(std::memory_order_acquire);
        const auto active = policy.load(std::memory_order_acquire);
        if (!state || !active || ((state ^ active) >> 8))
            return 0;
        const auto now = monotonic_ns();
        return now && now < deadline.load(std::memory_order_acquire) &&
                       now < exit_time.load(std::memory_order_acquire)
                   ? state & 15
                   : 0;
    }
} // namespace mihelper
