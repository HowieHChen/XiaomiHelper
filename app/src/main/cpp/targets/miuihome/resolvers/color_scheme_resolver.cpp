#include "color_scheme_resolver.h"
#include "core/dart/aot_code.h"
#include <array>

namespace mihelper {
    namespace {
        using namespace resolve::a64;
        using resolve::Function;
        using dart::AotCode;

        // Wallpaper hints become Dart Smis 0 or 4, then enter the reactive setter.
        constexpr uint32_t wallpaper_update[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10061ef, 0xf81f03a1, 0xf8407040, 0x36000060,
                0xd2800040, 0x14000002, 0xd2800000, 0xd37ff802, 0xf81f83a2, 0xd2800021,
                0x94000000, 0xf85f83a2, 0xf81e83a0, 0xb800f002, 0xf85f03a1, 0x94000000,
        };
        constexpr uint32_t wallpaper_set[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10061ef, 0xaa0103e0, 0xf81f03a1, 0xf81e83a2,
                0xb8443003, 0x8b1c8063, 0xaa0303e1, 0xf81f83a3, 0x94000000, 0xaa0003e1,
                0xf85e83a0, 0x6b01001f,
        };
        constexpr uint32_t write_wallpaper_mode[] = {
                0xf85f03a3, 0xf85f83a1, 0xaa0003e2, 0x94000000, 0xf85f03a0,
        };
        constexpr uint32_t wallpaper_polarity[] = {
                0x7100101f, 0x910082d0, 0x9100c2d1, 0x9a910202,
        };
        constexpr uint32_t status_get[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10041ef, 0xf81f83a1, 0xf9403f40, 0xf9400000,
                0xf9402370, 0x6b10001f, 0x54000081, 0x91400362, 0xf9400042, 0x94000000,
                0xaa0003e2, 0xf85f83a0, 0xf81f03a2, 0xb8400001, 0x8b1c8021, 0x94000000,
                0x93417c02, 0x36000040, 0xf8407002, 0xf85f03a1, 0x94000000, 0xaa1d03ef,
                0xa8c179fd, 0xd65f03c0,
        };
        // Zero is the light-background enum value. The status setter accepts
        // that unboxed enum value, unlike the wallpaper setter's tagged Smi.
        constexpr uint32_t status_polarity[] = {
                0xb8407023, 0x8b1c8063, 0xf9402370, 0x6b10007f, 0x540000c0, 0xb4000062,
                0x9100c2c0, 0x14000002, 0x910082c0, 0xd65f03c0,
        };
        constexpr uint32_t status_set[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xb8400023, 0x8b1c8063, 0x937f7840, 0xeb80045f,
                0x54000060, 0x94000000, 0xf8007002, 0xaa0303e1, 0xaa0003e2, 0x94000000,
                0xaa1603e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t restore_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10041ef, 0xf9403f40, 0xf9400000, 0xf9402370,
                0x6b10001f, 0x54000081, 0x91400362, 0xf9400042, 0x94000000, 0xf81f83a0,
                0xf9403f40, 0xf9400000, 0xf9402370, 0x6b10001f, 0x54000081, 0x91400362,
                0xf9400042, 0x94000000, 0xaa0003e1, 0xf85f83a0, 0xb8400002, 0x8b1c8042,
                0x6b01005f, 0x54000361, 0xf9403f40, 0xf9400000, 0xf9402370, 0x6b10001f,
                0x54000081, 0x91400362, 0xf9400042, 0x94000000, 0xf81f83a0, 0xb840b001,
                0x8b1c8021, 0x94000000, 0xaa0003e2, 0xf85f83a0, 0xf81f03a2, 0xb840f001,
                0x8b1c8021, 0x94000000, 0x93417c02, 0x36000040, 0xf8407002, 0xf85f03a1,
                0x94000000, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t restore_return[] = {0x94000000, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0};
        constexpr uint32_t read_applied_wallpaper[] = {
                0xb8400001, 0x8b1c8021, 0x94000000, 0x14000004, 0xf9403f41,
                0xf9400021, 0xaa0103e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t icon_text_color[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xb840b020, 0x8b1c8000, 0xaa0003e1, 0x94000000,
                0xb8400001, 0x8b1c8021, 0x362000c1, 0x91400360, 0xf9400000, 0xaa1d03ef,
                0xa8c179fd, 0xd65f03c0, 0x91400360, 0xf9400000, 0xaa1d03ef, 0xa8c179fd,
                0xd65f03c0,
        };
        constexpr uint32_t folder_header_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10021ef, 0xf9403f40, 0xf9400000, 0x6b16001f,
                0x540001a1, 0xf9403f40, 0xf9400000, 0xf9402370, 0x6b10001f, 0x54000061,
                0xf9400362, 0x94000000, 0x91400370, 0xf9400210, 0xf90001f0, 0xf9402b64,
                0x94000000, 0xb8400001, 0x8b1c8021, 0x94000000, 0x37200080,
                0x91400360, 0xf9400000, 0x14000003, 0x91400360, 0xf9400000, 0xaa1d03ef,
                0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t folder_title_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10101ef, 0xf9400ba0, 0xb8417001, 0x8b1c8021,
                0xf81f83a1, 0xf9403f40, 0xf9400000, 0x6b16001f, 0x540001a1, 0xf9403f40,
                0xf9400000, 0xf9402370, 0x6b10001f, 0x54000061, 0xf9400362, 0x94000000,
                0x91400370, 0xf9400210, 0xf90001f0, 0xf9402b64, 0x94000000,
                0xb8400001, 0x8b1c8021, 0x94000000, 0x37200080, 0x91400361, 0xf9400021,
                0x14000003, 0x91400361, 0xf9400021, 0xf81f03a1,
                // The folder title reads another static field after saving its
                // color. A second widget shares the prefix but tests W0 again.
                0xf9403f40, 0xf9400000, 0x6b16001f, 0x540001e1,
        };

        template<size_t N>
        std::array<uint32_t, N> shape(const uint32_t (&pattern)[N]) {
            std::array<uint32_t, N> words{};
            std::transform(std::begin(pattern), std::end(pattern), words.begin(),
                           [](auto word) { return word & AotCode::mask(word); });
            return words;
        }

        bool matches(const AotCode &code, uint64_t pc, uint64_t end,
                     std::span<const uint32_t> pattern) {
            if (pc > end || end - pc < pattern.size_bytes()) return false;
            for (const auto word: pattern) {
                const bool spill = (word & 0x3b200c00) == 0x38000000 && rn(word) == 29;
                const auto mask = spill || word == 0xd2800040 || word == 0xd2800000
                                  ? UINT32_MAX : AotCode::mask(word);
                if ((code.word(pc) & mask) != (word & mask)) return false;
                pc += 4;
            }
            return true;
        }

        std::optional<uint64_t> window(const AotCode &code, Function owner,
                                       std::span<const uint32_t> pattern) {
            std::optional<uint64_t> result;
            for (auto pc = owner.begin; pc + pattern.size_bytes() <= owner.end; pc += 4) {
                if (!matches(code, pc, owner.end, pattern)) continue;
                if (result) return {};
                result = pc;
            }
            return result;
        }
    }

    bool resolve_color_scheme(const resolve::ElfSnapshot &image, ColorSchemePlan &plan) {
        const AotCode code(image);
        const auto update = code.unique(shape(wallpaper_update));
        const auto get = code.unique(shape(status_get));
        const auto restore_head = code.unique(shape(restore_entry));
        if (!update || !get || !restore_head ||
            !matches(code, update->begin, update->end, wallpaper_update))
            return false;

        const auto wallpaper_call = update->begin + 17 * 4;
        const auto wallpaper = code.framed_function(call_target(code.word(wallpaper_call),
                                                                wallpaper_call));
        if (!wallpaper || !matches(code, wallpaper->begin, wallpaper->end, wallpaper_set))
            return false;
        const auto write = window(code, *wallpaper, write_wallpaper_mode);
        const auto polarity = window(code, *wallpaper, wallpaper_polarity);
        if (!write || !polarity || *write + sizeof(write_wallpaper_mode) > *polarity)
            return false;
        const auto setter = call_target(code.word(*write + 12), *write + 12);
        const auto getter = call_target(code.word(wallpaper->begin + 40), wallpaper->begin + 40);
        const auto applied_load = code.word(*write + sizeof(write_wallpaper_mode));
        if (!dart::memory(applied_load, 0xb8400000, 0, rd(applied_load)) ||
            !dart::field(dart::displacement(applied_load)))
            return false;
        auto boolean_write = *polarity + sizeof(wallpaper_polarity);
        if (code.word(boolean_write) == 0xaa0303e1) boolean_write += 4;
        if (boolean_write >= wallpaper->end || !bl(code.word(boolean_write)) ||
            call_target(code.word(boolean_write), boolean_write) != setter)
            return false;

        const auto read = get->begin + 17 * 4;
        const auto check = get->begin + 22 * 4;
        const auto decision = call_target(code.word(check), check);
        const Function bool_result{decision, decision + sizeof(status_polarity)};
        if (call_target(code.word(read), read) != getter ||
            !image.executable_words(bool_result) ||
            !matches(code, bool_result.begin, bool_result.end, status_polarity))
            return false;

        // Tie the boxed writer to the exact Rx member read by the status getter.
        auto status_shape = shape(status_set);
        const auto status_field = code.word(get->begin + 15 * 4) & 0x001ff000;
        status_shape[2] |= status_field;
        const auto set = code.unique(status_shape, 2);
        if (!set || !dart::field(dart::displacement(status_shape[2])) ||
            call_target(code.word(set->begin + 44), set->begin + 44) != setter)
            return false;

        // Newer builds use the verified getter when returning to Home. The
        // other host path reads the applied-wallpaper Boolean as a fallback.
        const auto restore = code.framed_function(restore_head->begin);
        if (!restore || restore->end < restore_head->end + sizeof(restore_return)) return false;
        const auto restore_call = restore->end - sizeof(restore_return);
        if (!matches(code, restore_call, restore->end, restore_return)) return false;
        const auto restore_target = call_target(code.word(restore_call), restore_call);
        auto icon_shape = shape(icon_text_color);
        icon_shape[2] = icon_text_color[2];
        const auto icon = code.unique(icon_shape, 2);
        icon_shape[2] = 0xb840f020;
        const auto shortcut = code.unique(icon_shape, 2);
        if (!icon || !shortcut) return false;
        // Both implementations load the same pair of canonical Color objects
        // from the pool, while the controllers supplying the bool are distinct.
        for (const auto index: {9, 10, 14, 15})
            if (code.word(icon->begin + 4 * index) != code.word(shortcut->begin + 4 * index))
                return false;
        const auto folder_header = code.unique(shape(folder_header_entry));
        const auto folder_title = code.unique(shape(folder_title_entry));
        if (!folder_header || !folder_title) return false;
        const auto mode_load = *polarity - (code.word(*polarity - 4) == 0xf85e83a0 ? 4 : 8);
        const auto light_load = code.word(mode_load - 8);
        const auto light_register = rd(light_load);
        if (mode_load < wallpaper->begin + 8 || code.word(mode_load) != 0xf85e83a0 ||
            !dart::memory(light_load, 0xb8400000, 0, light_register) ||
            code.word(mode_load - 4) != (0x8b1c8000 | light_register << 5 | light_register))
            return false;
        const auto read_light = [&](const Function &folder, size_t field_index,
                                    uint32_t color_register) {
            const auto field = folder.begin + 4 * field_index;
            const auto call = field + 8;
            // The folder widgets read the same reactive bool written by the
            // wallpaper controller and use the same two colors as icons.
            const auto color_ldr_registers = (color_register << 5) | color_register;
            return dart::displacement(code.word(field)) == dart::displacement(light_load) &&
                   call_target(code.word(call), call) == getter &&
                   code.word(field + 16) == (code.word(icon->begin + 56) | color_register) &&
                   code.word(field + 20) == (code.word(icon->begin + 60) | color_ldr_registers) &&
                   code.word(field + 28) == (code.word(icon->begin + 36) | color_register) &&
                   code.word(field + 32) == (code.word(icon->begin + 40) | color_ldr_registers);
        };
        if (!read_light(*folder_header, 19, 0) || !read_light(*folder_title, 23, 1))
            return false;
        plan = {wallpaper->begin + 20, set->begin + 16, get->begin + 92, 0,
                {icon->begin + 28, shortcut->begin + 28},
                {folder_header->begin + 88, folder_title->begin + 104},
                {*update, *wallpaper, *get, bool_result, *set, *restore, *icon, *shortcut,
                 *folder_header, *folder_title}};
        if (restore_target != get->begin) {
            const auto fallback = code.framed_function(restore_target);
            if (!fallback) return false;
            const auto applied = window(code, *fallback, read_applied_wallpaper);
            if (!applied || dart::displacement(code.word(*applied)) !=
                            dart::displacement(applied_load) ||
                call_target(code.word(*applied + 8), *applied + 8) != getter)
                return false;
            plan.status_restore = restore_call + 4;
            plan.evidence.push_back(*fallback);
        }
        return true;
    }
}
