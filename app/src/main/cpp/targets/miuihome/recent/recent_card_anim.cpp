#include "recent_card_anim.h"
#include "targets/miuihome/resolvers/recent_card_resolver.h"
#include "core/instruction_hook.h"
#include "core/clock.h"
#include "core/log.h"
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>

namespace mihelper {
    namespace {
        RecentCardPlan plan;
        std::array<InstructionHook, 10> hooks;
        std::array<RecentAction, 10> actions;
        struct CodeWord {
            uint64_t pc;
            uint32_t word;
        };
        std::vector<CodeWord> evidence;
        std::atomic<uint64_t> lease{0};
        uintptr_t bias = 0;
        uint64_t last_epoch = 0, last_revision = 0;

        template<class T>
        T load(uintptr_t p) {
            T result;
            std::memcpy(&result, reinterpret_cast<const void *>(p), sizeof(result));
            return result;
        }

        bool object(uintptr_t p) { return p > 65536 && (p & 7) == 1; }

        uintptr_t reference(NativeContext &c, uintptr_t p, int32_t field) {
            if (!object(p) || p == c.x(22)) return 0;
            const auto value = load<uint32_t>(p + field);
            const auto result = (value & 1) ? uintptr_t(value) + (c.x(28) << 32) : 0;
            return result == c.x(22) ? 0 : result;
        }

        bool frame(NativeContext &c, uintptr_t fp) {
            // These are current VM frame roots, never retained movable heap pointers.
            return fp && !(fp & 7) && fp >= c.x(15) && fp - c.x(15) < 128 * 1024;
        }

        bool parent_is(NativeContext &c, uintptr_t fp, uint64_t return_pc) {
            return frame(c, fp) && load<uintptr_t>(fp + 8) == bias + return_pc;
        }

        bool exit_parent(NativeContext &c, uintptr_t fp) {
            if (!frame(c, fp)) return false;
            const auto lr = load<uintptr_t>(fp + 8);
            return lr == bias + plan.exit_returns[0] || lr == bias + plan.exit_returns[1];
        }

        void render(NativeContext &c, void *data) {
            const uint64_t expiry = lease.load(std::memory_order_acquire);
            if (!expiry) return;
            const uint64_t now = monotonic_ns();
            if (!now || now >= expiry) return;
            const auto action = *static_cast<const RecentAction *>(data);
            if (action == RecentAction::ReleaseThreshold) {
                const auto state = c.x(plan.release_state_register);
                const auto widget = reference(c, state, plan.widget_field);
                const auto type = reference(c, widget, plan.type_field);
                if (!object(type)) return;
                const auto layout = load<int64_t>(type + plan.enum_index);
                if (layout != 1 && layout != 2 && layout != 3) return;
                if (c.d(plan.threshold_register) == 0.8 &&
                    std::isfinite(c.d(plan.release_scale_register)))
                    c.set_d(plan.threshold_register, 0.6);
                return; // Original FCMP/branch runs; fast swipes bypass this site.
            }
            const bool follow =
                    action == RecentAction::FollowY || action == RecentAction::FollowScale ||
                    action == RecentAction::FollowAlpha;
            const bool exit = action == RecentAction::ExitY || action == RecentAction::ExitScale ||
                              action == RecentAction::ExitAlpha;
            const uintptr_t fp = c.x(29);
            if (!frame(c, fp)) return;
            uintptr_t owner = fp;
            if (follow || exit) {
                if (!(follow ? parent_is(c, fp, plan.follow_return) : exit_parent(c, fp))) return;
                owner = load<uintptr_t>(fp);
            }
            const bool dismissing = exit || action == RecentAction::StackExitScale;
            if (!parent_is(c, owner, dismissing ? plan.dismiss_return : plan.drag_return)) return;
            const auto state = load<uintptr_t>(owner + plan.state_slot);
            if ((exit || (follow && !plan.follow_state_in_parent)) &&
                load<uintptr_t>(fp + plan.state_slot) != state)
                return;
            const auto widget = reference(c, state, plan.widget_field);
            const auto type = reference(c, widget, plan.type_field);
            if (!object(type)) return;
            const auto layout = load<int64_t>(type + plan.enum_index);
            if (follow || exit) {
                if (layout != 1 && layout != 3) return; // proven dispatcher: horizontal / landscape
            } else if (layout != 2) return; // stacked; vertical/gesture/quickSwitch untouched

            if (follow || action == RecentAction::StackY) {
                const auto raw = load<double>(owner + plan.drag_raw_slot);
                if (!std::isfinite(raw)) return;
                if (action == RecentAction::FollowY) {
                    if (raw <= 0) c.set_d(plan.follow_y_register, raw);
                } else if (action == RecentAction::StackY) {
                    if (raw <= 0) c.set_d(plan.stack_y_register, raw);
                } else if (action == RecentAction::FollowScale)
                    c.set_d(plan.follow_scale_register, 1);
                else if (action == RecentAction::FollowAlpha)
                    c.set_d(plan.follow_alpha_register, 1);
                else c.set_d(plan.stack_scale_register, 1);
                return;
            }
            if (exit) {
                const auto swipe = reference(c, state, plan.swipe_field);
                const auto height = reference(c, state, plan.height_field);
                if (!object(swipe) || !object(height)) return;
                const auto h = load<double>(height + plan.double_field);
                const auto s0 = load<double>(swipe + plan.scale_field);
                const auto alpha = load<double>(swipe + plan.alpha_field);
                if (!std::isfinite(h) || h <= 0 || !std::isfinite(s0) || s0 <= 1e-9 ||
                    !std::isfinite(alpha) || alpha < 0 || alpha > 1)
                    return;
                if (action == RecentAction::ExitY) {
                    // The original helper has already derived p=(s0-s)/s0. Its D1
                    // remains live here; preserve spring overshoot, timing and cleanup.
                    const double progress = c.d(1);
                    const double start = (alpha - 1) * h;
                    const double y = start + (-h - start) * progress;
                    // Saturated alpha means the original drag was already offscreen.
                    // Use the offscreen boundary; never retain a Dart object as a cache.
                    if (!std::isfinite(progress) || !std::isfinite(y)) return;
                    c.set_d(3, y); // next original instruction moves D3 into translate Y
                    c.set_d(2, 0); // no Z displacement
                } else c.set_d(action == RecentAction::ExitAlpha ? 2 : 0, 1);
                return;
            }
            // Stacked dismissal already has a native position track. Keep its Y(t).
            c.set_d(plan.stack_exit_scale_register, 1);
        }
    }

    bool prepare_recent_card(const resolve::ElfSnapshot &snapshot, const char *&reason) {
        if (!resolve_recent_card(snapshot, plan, reason)) return false;
        // A subsequent revision may retry installation. Keep the admitted
        // words so retries can validate the same graph after the batch ends.
        for (const auto f: plan.functions) {
            const auto code = snapshot.executable_words(f);
            if (!code || f.end % 4) {
                reason = "Dart evidence outside executable code";
                evidence.clear();
                return false;
            }
            for (auto pc = f.begin; pc < f.end; pc += 4)
                evidence.push_back({pc, code->word(pc)});
        }
        bias = snapshot.load_bias;
        MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
               "RecentCard semantic graph admitted sites=%zu fields=%d/%d/%d rawSlot=%d",
               plan.sites.size(), plan.scale_field, plan.y_field, plan.alpha_field,
               plan.drag_raw_slot);
        return true;
    }

    bool install_recent_card(const Image &image, const NativeApiEntries *api) {
        disable_recent_card();
        if (image.bias != bias || evidence.empty()) return false;
        // Earlier failed attempts can own a subset of the sites. Those
        // single instructions are the only ones allowed to differ on retry.
        std::array<uint64_t, hooks.size()> owned{};
        size_t count = 0;
        for (size_t i = 0; i < hooks.size(); ++i)
            if (hooks[i].installed()) owned[count++] = plan.sites[i].offset;
        const auto end = owned.begin() + count;
        for (const auto &check: evidence) {
            if (std::find(owned.begin(), end, check.pc) == end &&
                !image.word(check.pc, check.word))
                return false;
        }
        for (size_t i = 0; i < hooks.size(); ++i) {
            const auto &site = plan.sites[i];
            actions[i] = site.action;
            if (!hooks[i].install(image, site.offset, site.word, render, &actions[i], api, true)) {
                // Already installed sites remain inert; their callback storage lives
                // for the process. Never publish a partially installed feature.
                return false;
            }
        }
        std::vector<CodeWord>().swap(evidence);
        return true;
    }

    void update_recent_card(bool enabled, uint64_t epoch, uint64_t revision, uint64_t expires) {
        if (epoch < last_epoch || (epoch == last_epoch && revision < last_revision)) {
            disable_recent_card();
            return;
        }
        last_epoch = epoch;
        last_revision = revision;
        lease.store(enabled ? expires : 0, std::memory_order_release);
    }

    void disable_recent_card() { lease.store(0, std::memory_order_release); }
}
