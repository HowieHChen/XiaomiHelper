#pragma once

#include "../home_errors.h"

#include "core/image.h"
#include "entry/native_api.h"
#include <cstdint>

namespace mihelper {
    bool prepare_predictive_back(const Image &, const char *&reason, bool &retryable, HomeError &failure);

    bool install_predictive_back(const Image &, const NativeApiEntries *);

    void update_predictive_back(bool enabled, uint32_t width, float density,
                                uint64_t epoch, uint64_t revision, uint64_t expires);

    bool predictive_back_metrics(const Image &, uint32_t &width, float &density);

    void disable_predictive_back();
}
