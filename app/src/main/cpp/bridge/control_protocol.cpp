#include "bridge/control_protocol.h"

namespace mihelper {
    ReplyValidity validate_control_reply(const ControlReply &r, uint64_t started, uint64_t now,
                                         uint64_t epoch, uint64_t revision, uint32_t mode) {
        if (r.magic != kControlMagic || (r.version < 2 || r.version > kControlVersion) ||
            r.quick_left < 0 || r.quick_left > 12 || r.quick_right < 0 || r.quick_right > 12 ||
            (r.version < 16 && (r.quick_left || r.quick_right)) ||
            r.line_double_tap < 0 || r.line_double_tap > 12 ||
            r.line_long_press < 0 || r.line_long_press > 12 ||
            (r.version < 14 && (r.line_double_tap || r.line_long_press)) ||
            r.restore_minus_setting < 0 || r.restore_minus_setting > 1 ||
            (r.version < 13 && r.restore_minus_setting) ||
            r.show_real_memory < 0 || r.show_real_memory > 1 || (r.version < 12 && r.show_real_memory) ||
            r.color_scheme < 0 || r.color_scheme > 15 || (r.color_scheme & 3) == 3 ||
            (r.color_scheme >> 2) == 3 || (r.version < 11 && r.color_scheme) ||
            r.remove_hotseat_limit < 0 || r.remove_hotseat_limit > 1 ||
            (r.version < 10 && r.remove_hotseat_limit) ||
            r.hide_fake_nav_bar < 0 || r.hide_fake_nav_bar > 1 ||
            (r.version < 9 && r.hide_fake_nav_bar) ||
            r.clear_button_mode < 0 || r.clear_button_mode > 2 || (r.version < 8 && r.clear_button_mode) ||
            r.remove_report < 0 || r.remove_report > 1 || (r.version < 7 && r.remove_report) ||
            (uint32_t(r.icon_anim_options) & ~kIconAnimOptions) || (r.version < 6 && r.icon_anim_options) ||
            r.predictive_progress < 0 || r.predictive_progress > 1 || r.predictive_revision <= 0 ||
            (r.version < 5 && (r.predictive_progress || r.predictive_revision != 1)) ||
            r.recent_animation < 0 || r.recent_animation > 1 || r.recent_revision <= 0 ||
            (r.version < 4 && (r.recent_animation != 0 || r.recent_revision != 1)) ||
            (r.debug_logging != 0 && r.debug_logging != 1) ||
            (r.version == 2 && r.debug_logging != 0) ||
            (r.available != 0 && r.available != 1) || r.epoch <= 0 || r.revision <= 0 ||
            r.mode < 0 || r.mode > 2 || r.modes < 0 || (r.modes & ~7) || !(r.modes & 1))
            return ReplyValidity::Invalid;
        if (!r.available)
            return r.mode == 0 && r.lease_ms == 0 && r.debug_logging == 0 && r.recent_animation == 0 &&
                   !r.predictive_progress && !r.icon_anim_options && !r.remove_report &&
                   !r.clear_button_mode && !r.hide_fake_nav_bar &&
                   !r.remove_hotseat_limit && !r.color_scheme && !r.show_real_memory &&
                   !r.quick_left && !r.quick_right &&
                   !r.restore_minus_setting && !r.line_double_tap && !r.line_long_press
                                                  ? ReplyValidity::Unavailable
                                                  : ReplyValidity::Invalid;
        if (r.lease_ms < 1000 || r.lease_ms > 5000 || !started || now < started ||
            now - started >= uint64_t(r.lease_ms) * 1000000 || uint64_t(r.epoch) < epoch ||
            (uint64_t(r.epoch) == epoch && uint64_t(r.revision) < revision) ||
            (uint64_t(r.epoch) == epoch && uint64_t(r.revision) == revision &&
             uint32_t(r.mode) != mode))
            return ReplyValidity::Invalid;
        return ReplyValidity::Available;
    }
}
