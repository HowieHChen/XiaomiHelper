#pragma once

#include "core/resolve/elf_snapshot.h"
#include <array>

namespace mihelper {
    enum class MinusPoint {
        SettingsEntry,
        SettingsCanSwitch,
        TitleCanSwitch,
        LocalClick,
        GoogleQuery,
        StartControllers,
        DualControllers,
        ControllersReady,
        ReloadOnChange,
        RustCanSwitch,
        CountryAppVault,
        Count
    };

    struct MinusSite {
        resolve::Function evidence{};
        uint64_t pc = 0;
        uint32_t word = 0;
    };

    struct MinusSettingsPlan {
        std::array<MinusSite, static_cast<size_t>(MinusPoint::Count)> sites{};
    };

    bool resolve_minus_settings(const resolve::ElfSnapshot &dart,
                                const resolve::ElfSnapshot &rust, MinusSettingsPlan &plan);
}
