#include <sys/prctl.h>
#include "back_gesture_haptic.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/back_haptic_resolver.h"
#include "core/log.h"
#include <atomic>
#include "core/clock.h"
#include "back_patches.h"
#include <dlfcn.h>

extern "C" {
void mihelper_haptic_entry(mihelper::NativeContext &, void *);
void mihelper_haptic_action_entry(mihelper::NativeContext &, void *);
void mihelper_haptic_release_entry(mihelper::NativeContext &, void *);
void mihelper_haptic_start_entry(mihelper::NativeContext &, void *);
uint32_t mihelper_haptic_decide(uintptr_t, uintptr_t, uint32_t);
uint32_t mihelper_haptic_release_gate(uint32_t);
// Only verified feedback callers may reach this; all discard the return value.
// The real PLT BR still executes, targeting this ordinary empty C++ function.
__attribute__((noinline)) void mihelper_haptic_noop() {}
}
namespace mihelper {
    namespace {
        InstructionHook hook;
        InstructionHook action_hook;
        std::atomic<const BackInputObserver *> observer{nullptr};
        InstructionHook release_hook;
        InstructionHook start_hook;
        std::atomic<uintptr_t> image_bias{0};
        BackHapticSites sites{};
        BackHapticPlan resolved_plan;
        bool prepared = false;
        std::atomic<uint64_t> policy{0}, lease_deadline{0};
// Owned by the single control worker; never store Java/module objects here.
        uint64_t controller_epoch = 0, applied_revision = 0, policy_sequence = 0;
        constexpr uint64_t kDedupNs = 140000000;
        struct GestureState {
            uint64_t gesture = 0;
            uint64_t approved_gesture = 0, approved_policy = 0;
            uint64_t released_gesture = 0, released_policy = 0;
            uint64_t ready_gesture = 0, ready_policy = 0;
            uint32_t action = UINT32_MAX;
            bool active = false;
        } gesture;
        // Shared, one-shot blocker, deliberately retained across DOWN. No queued
        // timeout task can delete a newer ready record. Policy generations retire it.
        uint64_t blocker_policy = 0, blocker_time = 0;
        bool blocker_pending = false;
        bool consume_blocker(uint64_t now, uint64_t current) {
            if (!blocker_pending || blocker_policy != current) return false;
            blocker_pending = false;
            return now < blocker_time || now - blocker_time < kDedupNs;
        }
        std::atomic_flag gesture_lock = ATOMIC_FLAG_INIT;
        std::atomic_bool gesture_valid{false};
        std::atomic<uint64_t> ready_count{0}, permission_count{0}, release_count{0}, dedup_count{0};

        struct GestureGuard {
            bool held = !gesture_lock.test_and_set(std::memory_order_acquire);

            ~GestureGuard() { if (held) gesture_lock.clear(std::memory_order_release); }
        };

        uint64_t current_policy(uint64_t now) {
            const uint64_t value = policy.load(std::memory_order_acquire);
            if (!now || now >= lease_deadline.load(std::memory_order_acquire)) return 0;
            return policy.load(std::memory_order_acquire) == value ? value : 0;
        }
    }

    BackHapticStats back_haptic_stats() {
        return {ready_count.load(std::memory_order_relaxed),
                permission_count.load(std::memory_order_relaxed),
                release_count.load(std::memory_order_relaxed),
                dedup_count.load(std::memory_order_relaxed)};
    }

    bool prepare_back_haptic(const Image &image, const char *&error, bool &retryable, HomeError &failure) {
        retryable = false;
        failure = HomeError::Snapshot;
        if (prepared) {
            error = "already resolved";
            return image_bias.load(std::memory_order_acquire) == image.bias;
        }
        error = "retain loaded image";
        void *handle = dlopen(image.path, RTLD_NOW | RTLD_NOLOAD);
        if (!handle) return false;
        resolve::ElfSnapshot snapshot;
        resolve::SnapshotReadDiagnostics details;
        if (!resolve::snapshot_live(image, snapshot, &details)) {
            error = details.stage;
            retryable = details.retryable;
            MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native",
                "Live ELF snapshot failed stage=%s errno=%d vm_errno=%d pipe=%d address=%llx retryable=%d",
                details.stage, details.error, details.vm_error, details.used_pipe,
                (unsigned long long)details.address, details.retryable);
            dlclose(handle);
            return false;
        }
        MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
            "Live ELF snapshot reader=%s vm_errno=%d seccomp=%d",
            details.used_pipe ? "kernel-pipe" : "process_vm_readv", details.vm_error,
            prctl(PR_GET_SECCOMP));
        failure = HomeError::Resolve;
        if (!resolve_back_haptic(snapshot, resolved_plan, error)) {
            dlclose(handle);
            return false;
        }
        sites = resolved_plan.sites;
        // The retained handle, plan and decoded roles stay immutable for process life.
        prepared = true;
        image_bias.store(image.bias, std::memory_order_release);
        MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
                            "Haptic resolved ready=+%llx release=+%llx action=+%llx gate=+%llx plt=+%llx back=W%u permission=W%u",
                            (unsigned long long) sites.ready_return,
                            (unsigned long long) sites.release_return,
                            (unsigned long long) sites.action_result,
                            (unsigned long long) sites.permission_site,
                            (unsigned long long) sites.plt_branch, sites.back_register,
                            sites.permission_register);
        MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
                            "Haptic start feedback=+%llx feature=W%u initGuard=+%llx ball=+%llx sidebar=+%llx",
                            (unsigned long long) sites.start_site, sites.start_flag_register,
                            (unsigned long long) sites.haptic_guard,
                            (unsigned long long) sites.ball_return,
                            (unsigned long long) sites.sidebar_return);
        return true;
    }

    namespace {
        bool resolved_words_unchanged(const Image &image) {
            if (!prepared || image_bias.load(std::memory_order_acquire) != image.bias) return false;
            for (const auto &check: resolved_plan.checks) {
                // Skip only the exact instructions already owned by our interceptors.
                if ((hook.installed() && check.offset == sites.plt_branch) ||
                    (action_hook.installed() && check.offset == sites.action_result) ||
                    (release_hook.installed() && check.offset == sites.permission_site) ||
                    (start_hook.installed() && check.offset == sites.start_site))
                    continue;
                if (!image.word(check.offset, check.word) &&
                    !predictive_patch.matches(image, check.offset, check.word) &&
                    !sidebar_patch.matches(image, check.offset, check.word) &&
                    !inset_patch.matches(image, check.offset, check.word) &&
                    !dimensions_patch.matches(image, check.offset, check.word)) return false;
            }
            return true;
        }
    }

    bool install_back_haptic(const Image &image, const NativeApiEntries *api) {
        if (hook.installed()) return image_bias.load(std::memory_order_acquire) == image.bias;
        return resolved_words_unchanged(image) &&
               hook.install(image, sites.plt_branch, sites.branch_word,
                            mihelper_haptic_entry, nullptr, api);
    }

    const BackHapticSites &back_input_sites() { return sites; }

    static bool install_back_input(const Image &image, const NativeApiEntries *api) {
        return resolved_words_unchanged(image) &&
               action_hook.install(image, sites.action_result, sites.action_word,
                                   mihelper_haptic_action_entry, nullptr, api) &&
               start_hook.install(image, sites.start_site, sites.start_word,
                                  mihelper_haptic_start_entry, nullptr, api);
    }

    bool observe_back_input(const Image &image, const NativeApiEntries *api,
                            const BackInputObserver &callbacks) {
        if (!install_back_input(image, api)) return false;
        observer.store(&callbacks, std::memory_order_release);
        return true;
    }

    bool install_enhanced_back_haptic(const Image &image, const NativeApiEntries *api) {
        if (!hook.installed() || !install_back_input(image, api)) return false;
        return release_hook.install(image, sites.permission_site, sites.permission_word,
                                    mihelper_haptic_release_entry, nullptr, api);
    }

    void update_back_haptic(uint32_t mode, uint64_t epoch, uint64_t revision, uint64_t deadline_ns) {
        if (epoch < controller_epoch ||
            (epoch == controller_epoch && revision < applied_revision))
            return;
        if (epoch != controller_epoch || revision != applied_revision) {
            controller_epoch = epoch;
            applied_revision = revision;
            const uint64_t effective = mode <= 2 ? mode : 0;
            lease_deadline.store(deadline_ns, std::memory_order_release);
            policy.store((++policy_sequence << 2) | effective, std::memory_order_release);
        } else {
            lease_deadline.store(deadline_ns, std::memory_order_release);
            // Reconnect may renew the same revision after disconnect invalidated it.
            const uint64_t effective = mode <= 2 ? mode : 0;
            if ((policy.load(std::memory_order_acquire) & 3) != effective)
                policy.store((++policy_sequence << 2) | effective, std::memory_order_release);
        }
    }

    void disable_back_haptic() {
        policy.store(0, std::memory_order_release);
        lease_deadline.store(0, std::memory_order_release);
    }
}
// 0 = preserve original, 1 = suppress, 2 = release effect 1. Effect changes
// happen only after admission and blocker evaluation, never by re-calling the API.
extern "C" uint32_t mihelper_haptic_decide(uintptr_t caller, uintptr_t argument, uint32_t effect) {
    using namespace mihelper;
    const uintptr_t bias = image_bias.load(std::memory_order_acquire);
    if (!bias || argument != bias + sites.argument || effect != 0) return 0;
    const bool ready = caller == bias + sites.ready_return;
    const bool release = caller == bias + sites.release_return;
    const bool threshold = (sites.ball_return && caller == bias + sites.ball_return) ||
                           (sites.sidebar_return && caller == bias + sites.sidebar_return);
    if (!ready && !release && !threshold) return 0;
    const uint64_t now = monotonic_ns(), current = current_policy(now);
    // Disabled mode retains its existing ready/release scope; feature thresholds
    // remain native. Only enhanced mode participates in the shared blocker.
    if ((current & 3) == 2) return ready || release ? 1 : 0;
    if ((current & 3) != 1) return 0;
    GestureGuard guard;
    if (!guard.held) {
        gesture_valid.store(false, std::memory_order_release);
        return release ? 1 : 0;
    }
    if (policy.load(std::memory_order_acquire) != current ||
        !gesture_valid.load(std::memory_order_acquire)) return 0;
    if (ready) {
        // A first-stage request already ran for this gesture. Keep the
        // native callback/latch updates, but do not add another motor request.
        if (gesture.ready_policy == current && gesture.ready_gesture == gesture.gesture)
            return 1;
        if (gesture.released_policy == current && gesture.released_gesture == gesture.gesture) {
            dedup_count.fetch_add(1, std::memory_order_relaxed);
            return 1;
        }
        if (gesture.active) {
            gesture.ready_policy = current;
            gesture.ready_gesture = gesture.gesture;
            blocker_policy = current;
            blocker_time = now;
            blocker_pending = true;
            ready_count.fetch_add(1, std::memory_order_relaxed);
        }
        return 0;
    }
    // The second-stage marker also prevents a stock release from becoming a
    // third pulse after a sidebar/ball threshold. Host state updates still run.
    if (gesture.released_policy == current && gesture.released_gesture == gesture.gesture) {
        dedup_count.fetch_add(1, std::memory_order_relaxed);
        return 1;
    }
    if (release && (gesture.action != 1 || gesture.approved_policy != current ||
                    gesture.approved_gesture != gesture.gesture)) return 0;
    if (threshold && !gesture.active) return 0;
    gesture.released_policy = current;
    gesture.released_gesture = gesture.gesture;
    if (release) gesture.active = false;
    if (consume_blocker(now, current)) {
        dedup_count.fetch_add(1, std::memory_order_relaxed);
        return 1;
    }
    if (release) release_count.fetch_add(1, std::memory_order_relaxed);
    return release ? 2 : 0; // thresholds retain native effect 0
}

extern "C" void mihelper_haptic_observe_action(uint32_t action) {
    using namespace mihelper;
    GestureGuard guard;
    if (!guard.held) {
        gesture_valid.store(false, std::memory_order_release);
        return;
    }
    gesture.action = action;
    if (action == 0) {
        ++gesture.gesture;
        gesture.approved_policy = gesture.released_policy = gesture.ready_policy = 0;
        gesture.active = true;
        gesture_valid.store(true, std::memory_order_release);
    } else if (action != 1 && action != 2) {
        // CANCEL, pointer changes and unexpected actions never authorize an extra pulse.
        gesture.active = false;
        gesture_valid.store(false, std::memory_order_release);
    }
}

extern "C" void mihelper_haptic_entry(mihelper::NativeContext &context, void *) {
    const auto decision = mihelper_haptic_decide(context.lr(), context.x(0), context.w(1));
    if (decision == 1)
        context.set_x(mihelper::sites.branch_register,
                      reinterpret_cast<uintptr_t>(mihelper_haptic_noop));
    else if (decision == 2) context.set_w(1, 1);
}
extern "C" void mihelper_haptic_action_entry(mihelper::NativeContext &context, void *) {
    using namespace mihelper;
    const uintptr_t bias = image_bias.load(std::memory_order_acquire);
    if (bias && context.pc() == bias + sites.action_result) {
        mihelper_haptic_observe_action(context.w(0));
        if (auto *sink = observer.load(std::memory_order_acquire)) sink->action(context.w(0));
    }
}
extern "C" void mihelper_haptic_release_entry(mihelper::NativeContext &context, void *) {
    using namespace mihelper;
    if (image_bias.load(std::memory_order_acquire) &&
        mihelper_haptic_release_gate(context.w(sites.back_register)))
        context.set_w(sites.permission_register, context.w(sites.permission_register) | 1u);
}

extern "C" uint32_t mihelper_haptic_release_gate(uint32_t should_invoke_back) {
    using namespace mihelper;
    const uint64_t current = current_policy(monotonic_ns());
    if ((current & 3) != 1 || should_invoke_back != 1 ||
        !gesture_valid.load(std::memory_order_acquire))
        return 0;
    GestureGuard guard;
    if (!guard.held || policy.load(std::memory_order_acquire) != current ||
        !gesture_valid.load(std::memory_order_acquire) || gesture.action != 1 || !gesture.active ||
        (gesture.released_policy == current && gesture.released_gesture == gesture.gesture))
        return 0;
    gesture.approved_policy = current;
    gesture.approved_gesture = gesture.gesture;
    permission_count.fetch_add(1, std::memory_order_relaxed);
    return 1;
}

// Supplemental first stage: native swipe-start has already confirmed an effective
// gesture and computed feature availability. No object state or branch is changed.
extern "C" uint32_t mihelper_haptic_start_gate(uint32_t feature_available) {
    using namespace mihelper;
    const uint64_t now = monotonic_ns(), current = current_policy(now);
    if (feature_available != 1 || (current & 3) != 1 ||
        !gesture_valid.load(std::memory_order_acquire)) return 0;
    GestureGuard guard;
    if (!guard.held || policy.load(std::memory_order_acquire) != current ||
        !gesture_valid.load(std::memory_order_acquire) || !gesture.active || gesture.action != 2 ||
        (gesture.ready_policy == current && gesture.ready_gesture == gesture.gesture) ||
        (gesture.released_policy == current && gesture.released_gesture == gesture.gesture)) return 0;
    gesture.ready_policy = current;
    gesture.ready_gesture = gesture.gesture;
    blocker_policy = current;
    blocker_time = now;
    blocker_pending = true;
    ready_count.fetch_add(1, std::memory_order_relaxed);
    return 1;
}

extern "C" void mihelper_haptic_start_entry(mihelper::NativeContext &context, void *) {
    using namespace mihelper;
    const uintptr_t bias = image_bias.load(std::memory_order_acquire);
    if (!bias || context.pc() != bias + sites.start_site) return;
    if (auto *sink = observer.load(std::memory_order_acquire)) sink->start(context.x(19));
    // This is the same aligned, retained data word loaded with LDAR by the
    // original ready path. Respect its guard rather than invoking a panic path.
    if (__atomic_load_n(reinterpret_cast<const uint32_t*>(bias + sites.haptic_guard),
                        __ATOMIC_ACQUIRE) != 0 ||
        !mihelper_haptic_start_gate(context.w(sites.start_flag_register) & 0xffu)) return;
    using PlatformHaptic = void (*)(void*, uint32_t);
    // The resolver proves the PLT ABI and shared X0 context from all four native
    // call sites. This call is outside our state lock and the host's mutex.
    reinterpret_cast<PlatformHaptic>(bias + sites.plt_branch - 12)(
        reinterpret_cast<void*>(bias + sites.argument), 0);
}
