#include "hotseat_limit_resolver.h"
#include "core/dart/aot_code.h"

namespace mihelper {
    namespace {
        using namespace resolve::a64;
        using resolve::Function;
        using dart::AotCode;

        constexpr uint32_t controller_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd100a1ef, 0xf81f83a1, 0xf9403f40, 0xf9400000,
                0xf9402370, 0x6b10001f, 0x54000061, 0xf9403362, 0x94000000, 0xaa1603e1,
                0xd2800082, 0xf81f03a0, 0x94000000, 0xf81e83a0, 0x91400370, 0xf9400210,
                0xb800f010, 0xf85f83a1, 0x94000000, 0xf81e03a0, 0xf9403f41,
        };
        // The controller compares the visible item count with the DeviceConfig cap.
        constexpr uint32_t controller_check[] = {
                0xf85e03a0, 0x94000000, 0xf85e03a1, 0xeb00003f, 0x910082d0, 0x9100c2d1,
                0x9a91a202, 0xaa0203e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t device_capacity[] = {
                0xa9bf79fd, 0xaa0f03fd, 0x94000000, 0xf27c001f, 0x9a9f07e1, 0xd1000421,
                0x927ff821, 0x91000021, 0x93417c20, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        // The drag handler filters the fixed icons, dispatches their length getter,
        // unboxes that integer and compares it to a separate fixed-icon capacity.
        constexpr uint32_t drag_check[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10061ef, 0xf81f83a1, 0xd2800021, 0x94000000,
                0xaa0003e1, 0xf85f83a0, 0xb800f020, 0xb843b003, 0x8b1c8063, 0xaa0103e2,
                0xf81f03a3, 0x91400361, 0xf9400021, 0x94000000, 0xf85f03a1, 0xaa0003e2,
                0x94000000, 0xf85ff001, 0xd34c7c21, 0xf90001e0, 0xaa0103e0, 0xd2800011,
                0xf2a00011, 0x8b11001e, 0xf87e7abe, 0xd63f03c0, 0xf81f83a0, 0x94000000,
                0xf85f83a1, 0x93417c22, 0x36000041, 0xf8407022, 0xeb00005f, 0x910082d0,
                0x9100c2d1, 0x9a91a201, 0xaa0103e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t fixed_capacity_paths[] = {
                0x94000000, 0x372000a0, 0xd2800000, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
                0x94000000, 0x91400370, 0xf9400210, 0x6b10001f, 0x54000001,
        };
        constexpr uint32_t overflow_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd100a1ef, 0xf81f83a1, 0xf81f03a2, 0xd2800041,
                0x94000000, 0xf85f83a1, 0xf81e83a0, 0xb800f001, 0xf85f03a2, 0xf100105f,
                0x540000a0, 0xaa1603e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t overflow_check[] = {
                0xf85f83a0, 0xb842b001, 0x8b1c8021, 0xb840b022, 0x93417c43, 0xf100007f,
                0x540000ac, 0xaa1603e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0, 0xf85e83a3,
                0xd2800002, 0xf9403b64, 0x94000000, 0xaa0003e1, 0xf9420f64, 0x94000000,
        };
        constexpr uint32_t position_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10141ef, 0xf81f83a1, 0xf81f03a2, 0xf81e83a3,
                0xf9403f40, 0xf9400000, 0x6b16001f, 0x540001e1,
                0xf9403f40, 0xf9400000, 0xf9402370, 0x6b10001f, 0x54000061, 0xf9400362,
                0x94000000, 0x91400370, 0xf9400210, 0xf90001f0, 0xf9402b64, 0x94000000,
                0xaa0003e3, 0x14000002, 0xaa0003e3, 0xf85f83a2, 0xf85f03a0, 0xaa0303e1,
                0xf81e03a3, 0x94000000, 0xf85f03a0, 0xfc1d03a0, 0x9e620001, 0xf85f83a1,
                0xfc1d83a1, 0xfc4b7022, 0x6e231c63, 0x1e632040,
        };
        constexpr uint32_t position_division[] = {
                0xd37ff801, 0x93417c30, 0x1e620200, 0xfc5c83a1, 0x1e601822, 0xfc1c03a2,
        };
        constexpr uint32_t position_choice[] = {
                0xaa0003e1, 0xf85f03a0, 0xeb01001f, 0x540001ab, 0xfc5d03a2, 0xfc5c03a1,
                0xf85e83a0, 0x1e601000, 0x1e623823, 0x1e601862, 0x9e620000, 0x1e610803,
                0x1e622860, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t screen_position_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10181ef, 0xaa0103e0, 0xf81f03a1, 0xf81e83a2,
                0xb842f003, 0x8b1c8063, 0xaa0303e1, 0xf81f83a3, 0x94000000, 0xf85ff001,
                0xd34c7c21, 0xf90001e0, 0xaa0103e0,
                0xd2800011, 0xf2a00011, 0x8b11001e, 0xf87e7abe, 0xd63f03c0, 0x350000a0,
                0x6e201c00, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t screen_mode[] = {
                0xf85f03a2, 0xf8497043, 0xf100187f, 0x540020cc, 0xf100087f, 0x5400028c,
                0xf100047f, 0x540001cc,
        };
        constexpr uint32_t screen_distribution[] = {
                0xf85e03a4, 0xf1000c7f, 0x54001d2c, 0xfc4b7040, 0xf843f040, 0x9e620001,
                0x1e611802, 0xfc4bf040, 0x1e603841, 0xfc08f041, 0xf100041f, 0x540000ad,
                0x6e201c00, 0x4ee0f422, 0xfc08f042,
        };
        constexpr uint32_t seat_width_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd100c1ef, 0xf81f83a1, 0xf81f03a2, 0xfc4b7020,
                0xf843f020, 0x9e620001, 0x1e611802, 0xfc4bf020, 0x1e603841, 0xf100041f,
                0x540000ad, 0x6e201c00, 0x4ee0f422, 0x4ea21c40,
        };

        template<size_t N>
        std::optional<Function> entry(const AotCode &code, const uint32_t (&pattern)[N]) {
            std::array<uint32_t, N> normalized{};
            for (size_t i = 0; i < N; ++i) normalized[i] = pattern[i] & AotCode::mask(pattern[i]);
            return code.unique(normalized);
        }

        bool matches(const AotCode &code, uint64_t start, uint64_t end,
                     std::span<const uint32_t> pattern) {
            if (start > end || end - start < pattern.size_bytes()) return false;
            for (const auto expected: pattern) {
                const bool stack = ((expected & 0x3b200c00) == 0x38000000 ||
                                    (expected & 0x3f200c00) == 0x3c000000) && rn(expected) == 29;
                const bool capacity_immediate = expected == 0xf100007f || expected == 0x91000021;
                const auto mask = stack ? UINT32_MAX : capacity_immediate ? 0xffc003ff :
                                                       expected == 0x54000001 ? 0xff00001f
                                                                              : AotCode::mask(
                                                               expected);
                if ((code.word(start) & mask) != (expected & mask)) return false;
                start += 4;
            }
            return true;
        }

        std::optional<uint64_t> unique_window(const AotCode &code, Function function,
                                              std::span<const uint32_t> pattern) {
            std::optional<uint64_t> found;
            for (auto pc = function.begin; pc + pattern.size_bytes() <= function.end; pc += 4) {
                if (!matches(code, pc, function.end, pattern)) continue;
                if (found) return {};
                found = pc;
            }
            return found;
        }
    }

    bool resolve_hotseat_limit(const resolve::ElfSnapshot &image, HotseatLimitPlan &plan) {
        const AotCode code(image);
        const auto controller_head = entry(code, controller_entry);
        const auto drag = entry(code, drag_check);
        const auto overflow_head = entry(code, overflow_entry);
        if (!controller_head || !drag || !overflow_head ||
            !matches(code, drag->begin, drag->end, drag_check))
            return false;
        const auto controller = code.framed_function(controller_head->begin);
        const auto overflow = code.framed_function(overflow_head->begin);
        if (!controller || !overflow || controller->end < controller_head->end ||
            overflow->end < overflow_head->end)
            return false;
        const auto controller_tail = unique_window(code, *controller, controller_check);
        const auto migration = unique_window(code, *overflow, overflow_check);
        if (!controller_tail || !migration) return false;

        const auto capacity_call = *controller_tail + 4;
        const auto capacity = call_target(code.word(capacity_call), capacity_call);
        const auto capacity_end = capacity + sizeof(device_capacity);
        if (!image.executable_words({capacity, capacity_end}) ||
            !matches(code, capacity, capacity_end, device_capacity) ||
            code.calls(*controller, capacity).size() != 2)
            return false;
        const auto doubled_capacity = imm12(code.word(capacity + 7 * 4));
        if (doubled_capacity < 4 || (doubled_capacity & 1)) return false;

        const auto fixed_call = drag->begin + 29 * 4;
        const auto fixed = call_target(code.word(fixed_call), fixed_call);
        // The fixed-icon getter can have a stack frame for its pad path.
        const bool fixed_has_frame = (code.word(fixed + 8) & 0xffc003ff) == 0xd10001ef;
        const auto first = fixed + (fixed_has_frame ? 12 : 8);
        const auto fixed_limit = fixed + 512;
        if (code.word(fixed) != 0xa9bf79fd || code.word(fixed + 4) != 0xaa0f03fd ||
            !matches(code, first, fixed_limit, fixed_capacity_paths) ||
            !(code.word(first + 8) & 0x001fffe0))
            return false;
        const auto fallback_pattern = std::span(device_capacity).subspan(2);
        const auto device_type_branch = first + 10 * 4;
        const auto fallback = conditional_target(code.word(device_type_branch), device_type_branch);
        if (fallback <= device_type_branch ||
            !matches(code, fallback, fixed_limit, fallback_pattern) ||
            call_target(code.word(fallback), fallback) != call_target(code.word(capacity + 8),
                                                                      capacity + 8) ||
            imm12(code.word(fallback + 5 * 4)) != doubled_capacity ||
            !image.executable_words({fixed, fallback + fallback_pattern.size_bytes()}))
            return false;

        // Match the count threshold to the start index of the overflow sublist.
        const auto overflow_cmp = *migration + 5 * 4;
        const auto stock_limit = imm12(code.word(overflow_cmp));
        if (!stock_limit || stock_limit != (code.word(*migration + 12 * 4) >> 5 & 0xffff))
            return false;

        const auto position_head = entry(code, position_entry);
        const auto screen_head = entry(code, screen_position_entry);
        const auto width = entry(code, seat_width_entry);
        if (!position_head || !screen_head || !width ||
            !matches(code, width->begin, width->end, seat_width_entry))
            return false;
        const auto position = code.framed_function(position_head->begin);
        const auto screen = code.framed_function(screen_head->begin);
        if (!position || !screen || !matches(code, position->begin, position->end, position_entry))
            return false;
        const auto returns = code.calls(*position, capacity);
        if (returns.size() != 2 ||
            !matches(code, returns[0] + 4, position->end, position_division) ||
            !matches(code, returns[1] + 4, position->end, position_choice))
            return false;
        const auto mode = unique_window(code, *screen, screen_mode);
        const auto distribution = unique_window(code, *screen, screen_distribution);
        if (!mode || !distribution ||
            conditional_target(code.word(*mode + 20), *mode + 20) != *distribution)
            return false;

        const auto screen_width = dart::displacement(code.word(*distribution + 12));
        const auto count = dart::displacement(code.word(*distribution + 16));
        const auto position_width = unique_window(code, *position, std::array<uint32_t, 4>{
                0xfc4b7022, 0x6e231c63, 0x1e632040, 0x5400008d,
        });
        const auto count_slot = dart::displacement(code.word(position->begin + 16));
        // The tagged controller's double can be only 4-byte aligned. All three
        // LDUR D sites must agree on its offset, and the callback uses memcpy.
        if (!position_width || !dart::slot(count_slot) || screen_width < 7 || count < 7 ||
            !dart::field(screen_width) || (count & 7) != 7 ||
            screen_width != dart::displacement(code.word(*position_width)) ||
            screen_width != dart::displacement(code.word(width->begin + 20)) ||
            count != dart::displacement(code.word(width->begin + 24)) ||
            count_slot != dart::displacement(code.word(returns[1] + 8)))
            return false;

        plan = {{capacity + 9 * 4, drag->begin + 34 * 4}, overflow_cmp, stock_limit,
                {returns[0] + 4, returns[1] + 4}, *mode + 8, *distribution + 13 * 4,
                width->begin + 14 * 4, count_slot, screen_width, count, doubled_capacity / 2,
                {*controller, {capacity, capacity_end}, *drag,
                 {fixed, fallback + fallback_pattern.size_bytes()}, *overflow,
                 *position, *screen, *width}};
        return true;
    }
}
