#pragma once

#include "bridge/control_protocol.h"

namespace mihelper {
// Runs only on the control worker. A stalled Binder call never creates another
// worker; the hot-path lease expires independently while it is blocked.
    bool query_home_control(uint32_t modes, uint32_t status, uint64_t revision, ControlReply &reply,
                            int32_t &error);
    bool dispatch_home_line_gesture(unsigned gesture, unsigned action);
}
