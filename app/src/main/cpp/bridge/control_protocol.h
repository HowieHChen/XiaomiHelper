#pragma once

#include <cstdint>

namespace mihelper {
    constexpr int32_t kControlTransaction = 0x004d484e;
    constexpr int32_t kHomeGestureTransaction = kControlTransaction + 1;
    constexpr int32_t kControlMagic = 0x4d484e32;
    constexpr int32_t kControlVersion = 16;
    constexpr int32_t kControlReplyBytes = 116;
    enum IconAnimOption : uint32_t {
        kIconZoom = 1,
        kIconDarken = 2,
        kFolderZoom = 4,
        kFolderDarken = 8,
    };
    constexpr uint32_t kIconAnimOptions = kIconZoom | kIconDarken | kFolderZoom | kFolderDarken;
    constexpr int32_t kControlLookupUnavailable = -10001;
    constexpr int32_t kControlWindowUnavailable = -10002;
    constexpr int32_t kControlDescriptorMismatch = -10003;
    constexpr int32_t kControlInvalidReply = -10004;

    struct ControlReply {
        int32_t magic = 0, version = 0, available = 0;
        int64_t epoch = 0, revision = 0;
        int32_t mode = 0, lease_ms = 0, modes = 0, debug_logging = 0;
        int32_t recent_animation = 0;
        int64_t recent_revision = 1;
        int32_t predictive_progress = 0;
        int64_t predictive_revision = 1;
        int32_t icon_anim_options = 0;
        int32_t remove_report = 0;
        int32_t clear_button_mode = 0;
        int32_t hide_fake_nav_bar = 0;
        int32_t remove_hotseat_limit = 0;
        int32_t color_scheme = 0;
        int32_t show_real_memory = 0;
        int32_t restore_minus_setting = 0;
        int32_t line_double_tap = 0, line_long_press = 0;
        int32_t quick_left = 0, quick_right = 0;
    };
    enum class ReplyValidity : int32_t {
        Invalid = 0, Unavailable = 1, Available = 2
    };

    ReplyValidity validate_control_reply(const ControlReply &reply, uint64_t started, uint64_t now,
                                         uint64_t epoch, uint64_t revision, uint32_t mode);
}
