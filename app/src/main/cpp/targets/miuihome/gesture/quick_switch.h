#pragma once

#include "../home_errors.h"
#include "../resolvers/quick_switch_resolver.h"
#include "entry/native_api.h"

namespace mihelper {
    void update_quick_switch(const Image &, const NativeApiEntries *, unsigned left, unsigned right,
                             uint64_t expires, HomeErrors &);
    void disable_quick_switch();
    unsigned quick_switch_icon_action();
    bool install_quick_switch_icon(const Image &, const NativeApiEntries *, const QuickSwitchPlan &);
} // namespace mihelper
