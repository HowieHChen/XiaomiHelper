#include "fake_nav_bar_resolver.h"
#include "core/dart/aot_code.h"
#include <algorithm>

namespace mihelper {
    namespace {
        using namespace resolve::a64;
        using resolve::Function;
        using dart::AotCode;

        // _FakeNavPainter.paint centers the pill by (width - pillWidth) / 2.
        constexpr uint32_t painter_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10101ef, 0x1e601003, 0x91400371, 0xfd400222,
                0x1e631001, 0x91400371, 0xfd400220, 0xaa0103e0, 0xaa0203e1, 0xf81f83a2,
                0xfc40f064, 0x1e613885, 0x1e6238a1, 0xfc1d03a1,
                0xfc407064, 0x1e603885, 0x1e6318a4, 0xfc1d83a4,
        };
        // Reload left and the same width, compute right, then construct the Rect.
        constexpr uint32_t rect[] = {
                0xfc5d83a1, 0x91400371, 0xfd400220, 0x1e602822, 0xfc5d03a3,
                0xfc1c03a2, 0x91400371, 0xfd400220, 0x1e602864, 0xfc1c83a4,
                0x94000000, 0xfc5d83a0, 0xf81e83a0, 0xfc007000, 0xfc5d03a0,
                0xfc00f000, 0xfc5c03a0, 0xfc017000, 0xfc5c83a0, 0xfc01f000,
        };
        // The final call draws the RRect with the painter's original Canvas and Paint.
        constexpr uint32_t draw[] = {
                0xaa0003e1, 0xf85e83a2, 0xf85e03a3, 0xf81e83a0, 0x94000000,
                0xf85f83a1, 0xf85e83a2, 0xf85f03a3, 0x94000000,
                0xaa1603e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t canvas[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10101ef, 0xf81f83a1, 0xf81f03a2, 0xf81e83a3,
                0xfc40b040, 0x1e624001, 0xfc1c83a1, 0xd2800304, 0x94000000,
                0xfc5c83a0, 0xf81d03a0, 0xbc017000, 0xf85f03a1, 0xfc413020, 0x1e624001,
                0xbc01b001, 0xfc41b020, 0x1e624001, 0xbc01f001,
        };
        constexpr uint32_t overview_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10081ef, 0xf81f83a1, 0xf9403f40, 0xf9400000,
                0x6b16001f, 0x540001c1, 0xf9403f40, 0xf9400000, 0xf9402370, 0x6b10001f,
                0x54000061, 0xf9400362, 0x94000000, 0xf9400370, 0xf90001f0,
                0xf9402b64, 0x94000000, 0xaa0003e1, 0x14000002, 0xaa0003e1,
                0x94000000, 0x362002c0,
        };
        constexpr uint32_t hide_call[] = {
                0xf85f83a0, 0x910082c1, 0xb800b001, 0x94000000,
                0x91400361, 0xf9400021, 0xaa1603e2, 0xf81f83a0, 0x94000000,
                0xf85f83a1, 0xaa0003e2, 0xf9403b64, 0x94000000,
        };
        constexpr uint32_t status_bar[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10021ef, 0xaa0103e2, 0xf81f83a1,
                0xf9403f40, 0xf9400000, 0xf9402370, 0x6b10001f, 0x54000061, 0xf9400362,
                0x94000000, 0xb840b001, 0x8b1c8021, 0x6b16003f, 0x54000120,
                0xb8413020, 0x8b1c8000, 0xaa0003e1, 0xf85f83a2, 0x94000000,
                0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t exit_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10081ef, 0xf81f83a1, 0xd2800021, 0x94000000,
                0xaa0003e1, 0xf85f83a0, 0xf81f03a1, 0xb800f020, 0xb8400002, 0x8b1c8042,
                0x372006a2, 0xf9403f42, 0xf9400042, 0x6b16005f, 0x540001a1,
                0xf9403f40, 0xf9400000, 0xf9402370, 0x6b10001f, 0x54000061,
        };
        constexpr uint32_t restore[] = {0xf85f83a0, 0x9100c2c1, 0xb800b001};
        constexpr uint32_t rotation_flag[] = {
                0xf100041f, 0x54000061, 0x910082c0, 0x14000006, 0xf1000c1f,
                0x910082d0, 0x9100c2d1, 0x9a910202, 0xaa0203e0, 0xb8013020,
        };
        constexpr uint32_t return_null[] = {0xaa1603e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0};

        // Allow pool slots, instance fields, frame size and direct call
        // displacements to move in entry signatures.
        template<size_t N>
        std::optional<Function> owner(const AotCode &code, const uint32_t (&words)[N]) {
            std::array<uint32_t, N> shape{};
            std::transform(std::begin(words), std::end(words), shape.begin(),
                           [](auto word) { return word & AotCode::mask(word); });
            const auto entry = code.unique(shape);
            if (!entry) return {};
            const auto function = code.framed_function(entry->begin);
            return function && function->end >= entry->end ? function : std::nullopt;
        }

        // Within a bound owner, keep stack/Rect slots exact so the modified
        // value can be followed all the way to the final draw.
        bool matches(const AotCode &code, uint64_t pc, uint64_t end,
                     std::span<const uint32_t> shape) {
            if (pc > end || end - pc < shape.size_bytes()) return false;
            for (auto expected: shape) {
                const bool fixed_slot = (expected & 0x3b200c00) == 0x38000000 &&
                                        expected != 0xb800b001;
                const auto mask = fixed_slot ? UINT32_MAX : AotCode::mask(expected);
                if ((code.word(pc) & mask) != (expected & mask)) return false;
                pc += 4;
            }
            return true;
        }

        std::optional<uint64_t> unique_window(const AotCode &code, Function owner,
                                              std::span<const uint32_t> shape) {
            std::optional<uint64_t> found;
            for (auto pc = owner.begin; pc + shape.size_bytes() <= owner.end; pc += 4) {
                if (!matches(code, pc, owner.end, shape)) continue;
                if (found) return {};
                found = pc;
            }
            return found;
        }

        uint32_t pool_double(const AotCode &code, uint64_t pc) {
            return imm12(code.word(pc)) * 4096 + imm12(code.word(pc + 4)) * 8;
        }
    }

    bool resolve_fake_nav_bar(const resolve::ElfSnapshot &image, FakeNavBarPlan &plan) {
        const AotCode code(image);
        const auto painter = owner(code, painter_entry);
        const auto overview = owner(code, overview_entry);
        if (!painter || !overview || !matches(code, painter->begin, painter->end, painter_entry))
            return false;
        const auto bounds = unique_window(code, *painter, rect);
        const auto drawing = unique_window(code, *painter, draw);
        const auto ipc = unique_window(code, *overview, hide_call);
        if (!bounds || !drawing || !ipc || *bounds + sizeof(rect) >= *drawing ||
            pool_double(code, painter->begin + 7 * 4) != pool_double(code, *bounds + 4) ||
            pool_double(code, painter->begin + 4 * 4) != pool_double(code, *bounds + 6 * 4))
            return false;

        const auto draw_call = *drawing + 8 * 4;
        const auto canvas_entry = call_target(code.word(draw_call), draw_call);
        const auto canvas_owner = code.framed_function(canvas_entry);
        const auto hide = *ipc + 3 * 4;
        const auto status_entry = call_target(code.word(hide), hide);
        const auto status_owner = code.framed_function(status_entry);
        if (!canvas_owner || !matches(code, canvas_entry, canvas_owner->end, canvas) ||
            !status_owner || !matches(code, status_entry, status_owner->end, status_bar))
            return false;

        // Resolve the opposite call and its state reset. Both directions
        // must use the same status-bar API and the same launcher flag.
        const auto exit_overview = owner(code, exit_entry);
        if (!exit_overview) return false;
        const auto restore_flag = unique_window(code, *exit_overview, restore);
        const auto show = code.calls(*exit_overview, status_entry);
        const auto flag = dart::displacement(code.word(*ipc + 8));
        if (!restore_flag || !dart::field(flag) ||
            imm12(code.word(exit_overview->begin + 14 * 4)) !=
                    imm12(code.word(overview->begin + 5 * 4)) ||
            flag != dart::displacement(code.word(*restore_flag + 8)) ||
            flag != dart::displacement(code.word(exit_overview->begin + 10 * 4)) ||
            show.size() != 1 || show.front() <= exit_overview->begin ||
            show.front() >= *restore_flag || code.word(show.front() - 4) != 0x9100c2c1)
            return false;

        // The portrait/landscape rotation test and the redundant-hide test
        // already share a skip path. Only change the register consumed by the
        // first test, after its value has been copied to the logging closure.
        std::optional<uint64_t> skip_hide;
        for (auto pc = overview->begin + sizeof(rotation_flag); pc < *ipc; pc += 4) {
            if ((code.word(pc) & 0xfff8001f) != 0x37200000 ||
                !matches(code, pc - sizeof(rotation_flag), pc, rotation_flag))
                continue;
            const auto skip = test_target(code.word(pc), pc);
            if (skip <= *ipc + sizeof(hide_call) || skip >= overview->end ||
                code.word(skip) != 0xf9403f40)
                continue;
            const auto after_hide = *ipc + sizeof(hide_call);
            const auto jump = code.word(after_hide);
            const auto done = call_target(jump, after_hide);
            if ((jump & 0xfc000000) != 0x14000000 || done <= skip ||
                !matches(code, done, overview->end, return_null))
                continue;
            bool converges = false;
            for (auto next = pc + 4; next < *ipc; next += 4)
                if ((code.word(next) & 0xfff8001f) == 0x37200001 &&
                    test_target(code.word(next), next) == skip)
                    converges = true;
            if (!converges) continue;
            if (skip_hide) return false;
            skip_hide = pc;
        }
        if (!skip_hide) return false;

        plan = {*bounds + 3 * 4, *skip_hide,
                {*painter, *overview, *exit_overview, {canvas_entry, canvas_entry + sizeof(canvas)},
                 {status_entry, status_entry + sizeof(status_bar)}}};
        return true;
    }
}
