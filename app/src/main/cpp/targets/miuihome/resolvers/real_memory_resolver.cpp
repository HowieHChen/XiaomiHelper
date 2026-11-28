#include "real_memory_resolver.h"
#include "core/dart/aot_code.h"
#include <array>

namespace mihelper {
    namespace {
        using dart::AotCode;
        using resolve::a64::call_target;

        constexpr uint32_t total_display[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd100e1ef, 0xf9400ba0, 0xb8417002, 0x8b1c8042,
                0xf81f83a2, 0xb8413041, 0x8b1c8021, 0x94000000, 0xf81e83a0, 0x6b16001f,
                0x540020e0, 0xf85f83a2, 0xb8417043, 0x8b1c8063, 0xaa0303e1, 0xf81f03a3,
                0x94000000, 0xf85e83a1, 0xf85ff022, 0xd34c7c42, 0xaa0003f0, 0xaa0203e0,
                0xaa1003e2, 0xd2800011, 0xf2a00011, 0x8b11001e, 0xf87e7abe, 0xd63f03c0,
        };
        constexpr uint32_t available_display[] = {
                0xaa0003e1, 0xf85f83a0, 0xb8413003, 0x8b1c8063, 0x93417c22,
                0x36000041, 0xf8407022, 0xf85e03a1, 0x94000000,
        };
        // The formatter accepts unboxed bytes and a BuildContext. Its GB path
        // uses the same localization dispatch slot as the stock total.
        constexpr uint32_t byte_formatter[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10081ef, 0xd2a00200, 0xaa0303f3, 0x9ac00c43,
                0xf81f83a3, 0xf110007f, 0x540004ca, 0xaa1303e1, 0x94000000,
        };
        constexpr uint32_t gb_formatter[] = {
                0xf85f03a1, 0xf85ff022, 0xd34c7c42, 0xaa0003f0, 0xaa0203e0, 0xaa1003e2,
                0xd2800011, 0xf2a00011, 0x8b11001e, 0xf87e7abe, 0xd63f03c0,
                0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t stock_total[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10081ef, 0xaa0103e0, 0xf81f03a1, 0xd2800011,
                0xb8716801, 0x8b1c8021, 0xf9402370, 0x6b10003f, 0x54000900, 0x372004a1,
                0x6e201c00, 0xd2800011, 0xb8716803,
        };

        template<size_t N>
        bool matches(const AotCode &code, resolve::Function owner, uint64_t pc,
                     const uint32_t (&pattern)[N]) {
            if (pc < owner.begin || pc > owner.end || owner.end - pc < sizeof(pattern)) return false;
            for (const auto expected: pattern) {
                const auto mask = (expected & 0x3b200c00) == 0x38000000 &&
                                  resolve::a64::rn(expected) == 29 ? UINT32_MAX : AotCode::mask(expected);
                if ((code.word(pc) & mask) != (expected & mask)) return false;
                pc += 4;
            }
            return true;
        }

        template<size_t N>
        uint64_t unique_window(const AotCode &code, resolve::Function owner, uint64_t start,
                               const uint32_t (&pattern)[N]) {
            uint64_t found = 0;
            for (auto pc = start; pc + sizeof(pattern) <= owner.end; pc += 4) {
                if (!matches(code, owner, pc, pattern)) continue;
                if (found) return 0;
                found = pc;
            }
            return found;
        }
    }

    bool resolve_real_memory(const resolve::ElfSnapshot &image, RealMemoryPlan &plan) {
        const AotCode code(image);
        std::array<uint32_t, std::size(total_display)> shape{};
        std::transform(std::begin(total_display), std::end(total_display), shape.begin(),
                       [](auto word) { return word & AotCode::mask(word); });
        const auto prefix = code.unique(shape);
        if (!prefix) return false;
        const auto display = code.framed_function(prefix->begin);
        if (!display || !matches(code, *display, display->begin, total_display)) return false;
        const auto available = unique_window(code, *display, prefix->end, available_display);
        if (!available) return false;
        const auto target = [&](uint64_t pc) { return call_target(code.word(pc), pc); };
        const auto formatter_entry = target(available + 8 * 4);
        const auto stock = code.framed_function(target(prefix->begin + 18 * 4));
        // The GB path has an inline native transition with its own frame.
        // Bound it by the adjacent stock formatter and verify the GB dispatch
        // on the forward path from the unit branch.
        if (!stock || formatter_entry >= stock->begin || stock->begin - formatter_entry > 1024)
            return false;
        const resolve::Function formatter{formatter_entry, stock->begin};
        if (!image.executable_words(formatter) ||
            !matches(code, formatter, formatter.begin, byte_formatter) ||
            !matches(code, *stock, stock->begin, stock_total) ||
            code.word(formatter.begin + 3 * 4) != byte_formatter[3] ||
            target(formatter.begin + 10 * 4) != target(prefix->begin + 9 * 4))
            return false;
        const auto unit_branch = formatter.begin + 8 * 4;
        const auto gb_start = resolve::a64::conditional_target(code.word(unit_branch), unit_branch);
        if (gb_start < formatter.begin + sizeof(byte_formatter) || gb_start >= formatter.end)
            return false;
        const auto gb = unique_window(code, formatter, gb_start, gb_formatter);
        if (!gb || code.word(gb + 6 * 4) != code.word(prefix->begin + 25 * 4) ||
            code.word(gb + 7 * 4) != code.word(prefix->begin + 26 * 4))
            return false;

        const auto field = dart::displacement(code.word(available + 2 * 4));
        const auto slot = dart::displacement(code.word(prefix->begin + 6 * 4));
        if (!dart::field(field) || !dart::slot(slot) ||
            field != dart::displacement(code.word(prefix->begin + 7 * 4)))
            return false;
        plan = {prefix->begin + 28 * 4, available + 7 * 4, formatter.begin, slot, field,
                {*display, formatter, *stock}};
        return true;
    }
}
