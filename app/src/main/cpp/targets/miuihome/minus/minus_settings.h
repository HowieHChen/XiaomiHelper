#pragma once

#include "entry/native_api.h"

namespace mihelper {
    class NativeContext;

    enum class MinusPoint;

    struct MinusSettingsStartup {
        bool active = false;
        bool country = false;

        // Return true once the country startup has populated both controller pairs.
        bool apply(MinusPoint point, unsigned reg, NativeContext &context, bool ready);
    };

    class MinusSettingsInstallation {
    public:
        void try_install(const NativeApiEntries *api);

    private:
        bool checked_ = false;
        unsigned read_attempts_ = 0;
    };
}
