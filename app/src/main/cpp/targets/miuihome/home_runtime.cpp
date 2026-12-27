#include "targets/miuihome/home_runtime.h"
#include "targets/miuihome/home_dart_hooks.h"
#include "targets/miuihome/home_image.h"
#include "targets/miuihome/gesture/back_gesture_haptic.h"
#include "targets/miuihome/gesture/quick_switch.h"
#include "targets/miuihome/gesture/predictive_back_progress.h"
#include "bridge/binder_client.h"
#include "core/clock.h"
#include "core/log.h"
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <optional>
#include <pthread.h>
#include <unistd.h>

namespace mihelper {
    namespace {
        const NativeApiEntries *backend = nullptr;
        std::atomic<pid_t> worker_pid{0};
        std::mutex library_mutex;
        std::condition_variable library_changed;
        bool home_library_loaded = false;
        struct HomeGestureEvent {
            unsigned gesture, action;
            uint64_t expires;
        };
        std::optional<HomeGestureEvent> pending_gesture;

        constexpr auto normal_tick = std::chrono::milliseconds(750);
        constexpr auto startup_tick = std::chrono::milliseconds(100);
        constexpr uint64_t startup_retry_window_ns = 2'000'000'000;

        void wait_for_home_tick(std::chrono::milliseconds interval = normal_tick) {
            std::unique_lock lock(library_mutex);
            library_changed.wait_for(lock, interval, [] {
                return home_library_loaded || pending_gesture.has_value();
            });
            home_library_loaded = false;
        }

        void dispatch_pending_gesture(const ControlReply &reply) {
            std::optional<HomeGestureEvent> event;
            {
                std::lock_guard lock(library_mutex);
                event.swap(pending_gesture);
            }
            if (!event || !reply.available) return;
            const auto now = monotonic_ns();
            const int32_t actions[] = {reply.line_double_tap, reply.line_long_press,
                                       reply.quick_left, reply.quick_right};
            if (event->gesture >= std::size(actions)) return;
            const auto selected = actions[event->gesture];
            if (!now || now >= event->expires || selected != int32_t(event->action)) return;
            if (!dispatch_home_gesture(event->gesture, event->action))
                MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native", "Home gesture dispatch rejected");
        }

        bool launcher_process() {
            char process[128]{};
            FILE *file = std::fopen("/proc/self/cmdline", "re");
            if (!file) return false;
            const size_t count = std::fread(process, 1, sizeof(process) - 1, file);
            std::fclose(file);
            if (!count || std::strcmp(process, "com.miui.home") != 0) return false;
            char executable[256]{};
            const ssize_t length = readlink("/proc/self/exe", executable, sizeof(executable) - 1);
            if (length <= 0) return false;
            const char *slash = std::strrchr(executable, '/');
            return slash && std::strcmp(slash + 1, "hyos_spawner") == 0;
        }

        void *run(void *) {
            Image image;
            HomeDartHooks dart_hooks;
            HomeErrors errors;
#if !defined(NDEBUG) && defined(MIHELPER_PREVIEW_HOME_ERRORS)
            // Opt-in preview of every diagnostic in the UI. Shuffle once per worker so
            // refreshes and copied feedback agree. Leave actual hook state untouched.
            auto reported_errors = errors.bytes;
            for (uint32_t i = 0; i < reported_errors.size(); ++i) {
                reported_errors[i] = 1 + i % 4;
                std::swap(reported_errors[i], reported_errors[arc4random_uniform(i + 1)]);
            }
#else
            const auto &reported_errors = errors.bytes;
#endif
            Image predictive_image;
            bool predictive_checked = false, predictive_admitted = false, predictive_installed = false;
            unsigned predictive_attempts = 0;
            uint64_t predictive_attempt_epoch = 0, predictive_attempt_revision = 0;
            uint32_t previous_screen_width = 0;
            float previous_screen_density = 0;
            bool admitted = false, installed = false, enhanced = false, resolution_checked = false;
            unsigned resolution_attempts = 0;
            HapticStatus status = HapticStatus::WaitingImage;
            uint64_t epoch = 0, revision = 0;
            uint64_t attempted_epoch = 0, attempted_revision = 0;
            uint32_t last_mode = 0;
            int last_control_state = -1;
            int32_t last_query_error = 0;
            BackHapticStats previous_stats{};
            bool logging_enabled = false;
            const auto worker_started = monotonic_ns();
            bool control_seen = false;
            for (;;) {
                ControlReply reply;
                int32_t query_error = 0;
                const uint64_t query_started = monotonic_ns();
                const bool received = query_home_control(kHapticModes,
                                                         static_cast<uint32_t>(status), revision,
                                                         reported_errors, reply, query_error);
                const auto validity = received ? validate_control_reply(reply, query_started,
                                                                        monotonic_ns(), epoch,
                                                                        revision, last_mode)
                                               : ReplyValidity::Invalid;
                const bool next_logging =
                        validity == ReplyValidity::Available && reply.debug_logging == 1;
                const bool logging_started = next_logging && !logging_enabled;
                logging_enabled = next_logging;
                configure_native_logging(next_logging, next_logging
                                                       ? query_started +
                                                         uint64_t(reply.lease_ms) * 1000000 : 0);
                const int control_state = static_cast<int>(validity);
                if (received && validity == ReplyValidity::Invalid)
                    query_error = kControlInvalidReply;
                if (last_control_state != control_state || last_query_error != query_error) {
                    last_control_state = control_state;
                    last_query_error = query_error;
                    MH_LOG(validity == ReplyValidity::Available ? ANDROID_LOG_INFO
                                                                : ANDROID_LOG_WARN,
                           "MiHelper.Native", "Home Binder control=%s status=%d; %s",
                           validity == ReplyValidity::Available ? "ready" :
                           validity == ReplyValidity::Unavailable
                           ? "unavailable (verification or endpoint stopped)"
                           : "query failed/invalid reply", query_error,
                           validity == ReplyValidity::Available
                           ? "configuration received" : "haptic stays stock");
                }
                if (validity != ReplyValidity::Available) {
                    dart_hooks.disable();
                    dispatch_pending_gesture({});
                    disable_back_haptic();
                    disable_quick_switch();
                    disable_predictive_back();
                    // A newly started launcher may have its verification
                    // queued. Poll briefly until the first authorized reply.
                    const bool waiting_for_identity = validity == ReplyValidity::Unavailable &&
                            !control_seen && worker_started && query_started >= worker_started &&
                            query_started - worker_started < startup_retry_window_ns;
                    wait_for_home_tick(waiting_for_identity ? startup_tick : normal_tick);
                    continue;
                }
                control_seen = true;
                dispatch_pending_gesture(reply);
                if (logging_started)
                    MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native", "Native debug logging enabled");
                dart_hooks.update(reply, query_started + uint64_t(reply.lease_ms) * 1000000, backend, errors);
                if (reply.predictive_progress && !predictive_checked &&
                    find_launcher_image(predictive_image)) {
                    const char *reason = nullptr;
                    bool retryable = false;
                    HomeError failure{};
                    predictive_admitted = prepare_predictive_back(predictive_image, reason,
                                                                  retryable, failure);
                    predictive_checked =
                            predictive_admitted || !retryable || ++predictive_attempts >= 3;
                    if (predictive_checked && !predictive_admitted)
                        errors.set(HomeFeature::PredictiveBack, failure);
                    if (!predictive_admitted)
                        MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native",
                               "PredictiveBack resolver declined: %s",
                               reason ? reason : "unknown");
                }
                if (reply.predictive_progress && predictive_admitted && !predictive_installed &&
                    (predictive_attempt_epoch != uint64_t(reply.epoch) ||
                     predictive_attempt_revision != uint64_t(reply.predictive_revision))) {
                    predictive_attempt_epoch = uint64_t(reply.epoch);
                    predictive_attempt_revision = uint64_t(reply.predictive_revision);
                    predictive_installed = install_predictive_back(predictive_image, backend);
                    errors.set(HomeFeature::PredictiveBack, predictive_installed ? HomeError::None : HomeError::Install);
                    MH_LOG(predictive_installed ? ANDROID_LOG_INFO : ANDROID_LOG_WARN,
                           "MiHelper.Native",
                           "PredictiveBack installed=%d", predictive_installed);
                }
                uint32_t screen_width = 0;
                float screen_density = 0;
                if (reply.predictive_progress && predictive_installed)
                    predictive_back_metrics(predictive_image, screen_width, screen_density);
                if (reply.predictive_progress && predictive_installed &&
                    (logging_started || screen_width != previous_screen_width ||
                     screen_density != previous_screen_density))
                    MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
                           "PredictiveBack host metrics width=%u density=%.3f available=%d",
                           screen_width, double(screen_density), screen_width != 0);
                previous_screen_width = screen_width;
                previous_screen_density = screen_density;
                update_predictive_back(reply.predictive_progress && predictive_installed,
                                       screen_width, screen_density,
                                       uint64_t(reply.epoch), uint64_t(reply.predictive_revision),
                                       query_started + uint64_t(reply.lease_ms) * 1000000);
                if (logging_enabled) {
                    const auto stats = back_haptic_stats();
                    if (!(stats == previous_stats)) {
                        previous_stats = stats;
                        MH_LOG(ANDROID_LOG_DEBUG, "MiHelper.Native",
                               "Haptic enhance ready=%llu permitted=%llu releaseForwarded=%llu dedup=%llu",
                               static_cast<unsigned long long>(stats.ready),
                               static_cast<unsigned long long>(stats.permitted),
                               static_cast<unsigned long long>(stats.release_forwarded),
                               static_cast<unsigned long long>(stats.dedup));
                    }
                }
                if (!resolution_checked && find_launcher_image(image)) {
                    const char *reason = nullptr;
                    bool retryable = false;
                    HomeError failure{};
                    admitted = prepare_back_haptic(image, reason, retryable, failure);
                    ++resolution_attempts;
                    resolution_checked = admitted || !retryable || resolution_attempts >= 3;
                    if (!admitted) {
                        if (resolution_checked) errors.set(HomeFeature::BackHaptic, failure);
                        status = resolution_checked ? HapticStatus::ResolutionFailed
                                                    : HapticStatus::WaitingImage;
                        MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native",
                               "Haptic resolver declined: %s; attempt=%u retry=%d; haptic stays stock",
                               reason ? reason : "unknown", resolution_attempts,
                               !resolution_checked);
                    } else
                        MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
                               "Haptic semantic contract admitted");
                }
                const bool config_changed = epoch != static_cast<uint64_t>(reply.epoch) ||
                                            revision != static_cast<uint64_t>(reply.revision);
                epoch = static_cast<uint64_t>(reply.epoch);
                revision = static_cast<uint64_t>(reply.revision);
                const auto mode = static_cast<uint32_t>(reply.mode);
                last_mode = mode;
                if (admitted && mode != 0 && (!installed || (mode == 1 && !enhanced)) &&
                    (attempted_epoch != epoch || attempted_revision != revision)) {
                    attempted_epoch = epoch;
                    attempted_revision = revision;
                    if (!installed) installed = install_back_haptic(image, backend);
                    if (installed && mode == 1)
                        enhanced = install_enhanced_back_haptic(image, backend);
                    MH_LOG(installed && (mode != 1 || enhanced) ? ANDROID_LOG_INFO
                                                                : ANDROID_LOG_WARN,
                           "MiHelper.Native",
                           "Haptic hooks backend=shadowhook base=%d enhanced=%d requestedMode=%u revision=%llu",
                           installed, enhanced, mode,
                           static_cast<unsigned long long>(revision));
                }
                if (!admitted)
                    status = resolution_checked ? HapticStatus::ResolutionFailed
                                                : HapticStatus::WaitingImage;
                else if (mode == 1 && !enhanced) status = HapticStatus::InstallFailed;
                else if (installed) status = HapticStatus::Ready;
                else if (admitted && mode == 0) status = HapticStatus::Idle;
                else if (admitted && mode == 2) status = HapticStatus::InstallFailed;
                if (admitted && mode != 0)
                    errors.set(HomeFeature::BackHaptic, status == HapticStatus::Ready
                               ? HomeError::None : HomeError::Install);
                if (admitted && (mode == 0 || (mode == 2 && installed) || (mode == 1 && enhanced)))
                    update_back_haptic(mode, epoch, revision,
                                       query_started + uint64_t(reply.lease_ms) * 1000000);
                else disable_back_haptic();
                if (admitted) {
                    update_quick_switch(image, backend, reply.quick_left, reply.quick_right,
                                        query_started + uint64_t(reply.lease_ms) * 1000000, errors);
                } else if (resolution_checked && (reply.quick_left || reply.quick_right)) {
                    errors.set(HomeFeature::QuickSwitch, HomeError::Resolve);
                }
                if (config_changed || logging_started)
                    MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
                           "Haptic config requested=%u effective=%u base=%d enhanced=%d revision=%llu",
                           mode, status == HapticStatus::Ready ? mode : 0, installed,
                           enhanced,
                           static_cast<unsigned long long>(revision));
                wait_for_home_tick();
            }
        }
    }

    bool queue_home_gesture(unsigned gesture, unsigned action, uint64_t expires) {
        {
            std::unique_lock lock(library_mutex, std::try_to_lock);
            if (!lock || pending_gesture) return false;
            pending_gesture = HomeGestureEvent{gesture, action, expires};
        }
        library_changed.notify_one();
        return true;
    }

    void notify_home_library_loaded(const char *name) {
        if (!name || worker_pid.load(std::memory_order_acquire) != getpid()) return;
        const char *slash = std::strrchr(name, '/');
        const char *base = slash ? slash + 1 : name;
        if (std::strcmp(base, "libapp.so") != 0 && std::strcmp(base, "libapp_launcher.so") != 0)
            return;
        {
            std::lock_guard lock(library_mutex);
            home_library_loaded = true;
        }
        library_changed.notify_one();
    }

    void start_home_runtime(const NativeApiEntries *api) {
        if (!api) return;
        const pid_t pid = getpid();
        pid_t previous = worker_pid.load(std::memory_order_acquire);
        if (previous == pid || !launcher_process()) return;
        if (!worker_pid.compare_exchange_strong(previous, pid)) return;
        backend = api;
        pthread_t thread;
        // Only dispatch here: ELF parsing, hook installation and Binder I/O run on
        // the worker, never synchronously inside the framework's loader callback.
        if (pthread_create(&thread, nullptr, run, nullptr) == 0) pthread_detach(thread);
        else worker_pid.store(0, std::memory_order_release);
    }
}
