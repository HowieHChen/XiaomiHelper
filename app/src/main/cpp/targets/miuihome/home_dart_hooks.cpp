#include "home_dart_hooks.h"
#include "home_image.h"
#include "anim/disable_icon_anim.h"
#include "appearance/force_color_scheme.h"
#include "dialog/remove_report.h"
#include "dock/remove_hotseat_limit.h"
#include "gesture/line_gesture.h"
#include "recent/clear_button.h"
#include "recent/hide_fake_nav_bar.h"
#include "recent/recent_card_anim.h"
#include "recent/show_real_memory.h"
#include "bridge/control_protocol.h"
#include "core/log.h"
#include "core/resolve/elf_snapshot.h"
#include <algorithm>
#include <cstring>

namespace mihelper {
    void HomeDartHooks::prepare_installations(const ControlReply &reply, const NativeApiEntries *api,
                                              HomeErrors &errors) {
        struct FirstInstall {
            HomeFeature feature;
            const char *name;
            State &state;
            bool pending;
            bool (*prepare)(const resolve::ElfSnapshot &);
            bool (*install)(const Image &, const resolve::ElfSnapshot &, const NativeApiEntries *);
            bool admitted = false;
        };
        FirstInstall batch[] = {
                {HomeFeature::IconAnim, "IconAnim", icon_, reply.icon_anim_options && !icon_.checked,
                 prepare_icon_anim, install_icon_anim},
                {HomeFeature::RemoveReport, "RemoveReport", report_, reply.remove_report && !report_.checked,
                 prepare_remove_report, install_remove_report},
                {HomeFeature::ClearButton, "ClearButton", clear_button_, reply.clear_button_mode && !clear_button_.checked,
                 prepare_clear_button, install_clear_button},
                {HomeFeature::HideFakeNavBar, "HideFakeNavBar", fake_nav_, reply.hide_fake_nav_bar && !fake_nav_.checked,
                 prepare_hide_fake_nav_bar, install_hide_fake_nav_bar},
                {HomeFeature::HotseatLimit, "RemoveHotSeatNumLimit", hotseat_, reply.remove_hotseat_limit && !hotseat_.checked,
                 prepare_hotseat_limit, install_hotseat_limit},
                {HomeFeature::ColorScheme, "ForceColorScheme", color_scheme_, reply.color_scheme && !color_scheme_.checked,
                 prepare_color_scheme, install_color_scheme},
                {HomeFeature::RealMemory, "ShowRealMemory", real_memory_, reply.show_real_memory && !real_memory_.checked,
                 prepare_real_memory, install_real_memory},
                {HomeFeature::LineGesture, "LineGesture", line_gesture_,
                 (reply.line_double_tap || reply.line_long_press) && !line_gesture_.checked,
                 prepare_line_gesture, install_line_gesture},
        };
        const bool recent_pending = reply.recent_animation && !recent_.checked;
        const auto epoch = uint64_t(reply.epoch);
        const auto revision = uint64_t(reply.recent_revision);
        const bool new_recent_attempt = recent_attempt_epoch_ != epoch ||
                                        recent_attempt_revision_ != revision;
        const bool recent_retry = reply.recent_animation && recent_admitted_ &&
                                  !recent_.installed && new_recent_attempt;
        const bool needs_snapshot = recent_pending ||
                                    std::ranges::any_of(batch, [](const auto &hook) {
                                        return hook.pending;
                                    });
        if (!needs_snapshot && !recent_retry) return;

        Image loaded;
        if (!find_dart_image(loaded)) return;
        // The admitted plans and installed sites belong to this mapping.
        if (image_.headers && (image_.bias != loaded.bias || image_.headers != loaded.headers ||
                               image_.header_count != loaded.header_count ||
                               std::strcmp(image_.path, loaded.path) != 0))
            return;

        if (needs_snapshot) {
            resolve::ElfSnapshot snapshot;
            resolve::SnapshotReadDiagnostics diagnostics;
            if (resolve::snapshot_live(loaded, snapshot, &diagnostics)) {
                image_ = loaded;
                for (auto &hook: batch) {
                    if (!hook.pending) continue;
                    hook.state.checked = true;
                    hook.admitted = hook.prepare(snapshot);
                }
                if (recent_pending) {
                    const char *reason = nullptr;
                    recent_.checked = true;
                    recent_admitted_ = prepare_recent_card(snapshot, reason);
                    if (!recent_admitted_) {
                        errors.set(HomeFeature::RecentCard, HomeError::Resolve);
                        MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native", "RecentCard resolver declined: %s",
                               reason ? reason : "unknown");
                    }
                }

                // Each installer checks its evidence against live code after
                // any preceding installer in this batch has changed it.
                for (auto &hook: batch) {
                    if (!hook.pending) continue;
                    hook.state.installed = hook.admitted && hook.install(image_, snapshot, api);
                    errors.set(hook.feature, !hook.admitted ? HomeError::Resolve :
                               hook.state.installed ? HomeError::None : HomeError::Install);
                    MH_LOG(hook.state.installed ? ANDROID_LOG_INFO : ANDROID_LOG_WARN,
                           "MiHelper.Native", "%s installed=%d admitted=%d",
                           hook.name, hook.state.installed, hook.admitted);
                }
            } else {
                auto read_failed = [&](State &state, HomeFeature feature) {
                    state.read_failed(diagnostics.retryable);
                    if (state.checked) errors.set(feature, HomeError::Snapshot);
                };
                for (auto &hook: batch)
                    if (hook.pending) read_failed(hook.state, hook.feature);
                if (recent_pending) read_failed(recent_, HomeFeature::RecentCard);
                MH_LOG(ANDROID_LOG_WARN, "MiHelper.Native",
                       "Dart batch snapshot failed: %s errno=%d retryable=%d",
                       diagnostics.stage, diagnostics.error, diagnostics.retryable);
            }
        }

        if (reply.recent_animation && recent_admitted_ && !recent_.installed && new_recent_attempt) {
            recent_attempt_epoch_ = epoch;
            recent_attempt_revision_ = revision;
            recent_.installed = install_recent_card(image_, api);
            errors.set(HomeFeature::RecentCard, recent_.installed ? HomeError::None : HomeError::Install);
            MH_LOG(recent_.installed ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, "MiHelper.Native",
                   "RecentCard hooks backend=shadowhook installed=%d revision=%llu",
                   recent_.installed, static_cast<unsigned long long>(revision));
        }
    }

    void HomeDartHooks::update(const ControlReply &reply, uint64_t expires, const NativeApiEntries *api,
                               HomeErrors &errors) {
        prepare_installations(reply, api, errors);
        update_icon_anim(icon_.installed ? uint32_t(reply.icon_anim_options) : 0, expires);
        update_remove_report(reply.remove_report && report_.installed ? expires : 0);
        update_clear_button(clear_button_.installed ? uint32_t(reply.clear_button_mode) : 0, expires);
        update_hide_fake_nav_bar(reply.hide_fake_nav_bar && fake_nav_.installed ? expires : 0);
        update_hotseat_limit(reply.remove_hotseat_limit && hotseat_.installed ? expires : 0);
        if (color_scheme_.installed) update_color_scheme(reply.color_scheme, expires);
        update_real_memory(reply.show_real_memory && real_memory_.installed ? expires : 0);
        if (line_gesture_.installed)
            update_line_gesture(reply.line_double_tap, reply.line_long_press, expires);
        update_recent_card(reply.recent_animation && recent_.installed,
                           uint64_t(reply.epoch), uint64_t(reply.recent_revision), expires);
    }

    void HomeDartHooks::disable() {
        update_icon_anim(0, 0);
        update_remove_report(0);
        update_clear_button(0, 0);
        update_hide_fake_nav_bar(0);
        update_hotseat_limit(0);
        update_color_scheme(0, 0);
        update_real_memory(0);
        update_line_gesture(0, 0, 0);
        disable_recent_card();
    }
}
