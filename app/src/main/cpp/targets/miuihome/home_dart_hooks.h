#pragma once

#include "home_errors.h"

#include "core/image.h"
#include "entry/native_api.h"

namespace mihelper {
    struct ControlReply;

    // Owned by the Home worker. Installed callbacks have process lifetime.
    class HomeDartHooks {
    public:
        void update(const ControlReply &reply, uint64_t expires, const NativeApiEntries *api,
                    HomeErrors &errors);
        void disable();

    private:
        struct State {
            bool checked = false;
            bool installed = false;
            unsigned read_attempts = 0;

            void read_failed(bool retryable) { checked = !retryable || ++read_attempts >= 3; }
        };

        void prepare_installations(const ControlReply &reply, const NativeApiEntries *api,
                                   HomeErrors &errors);

        Image image_;
        State icon_, report_, clear_button_, fake_nav_, hotseat_, color_scheme_, real_memory_, recent_,
                line_gesture_;
        bool recent_admitted_ = false;
        uint64_t recent_attempt_epoch_ = 0, recent_attempt_revision_ = 0;
    };
}
