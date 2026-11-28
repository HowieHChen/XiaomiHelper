#include "remove_report_resolver.h"
#include "core/dart/aot_code.h"

namespace mihelper {
    namespace {
        using namespace resolve::a64;

        // The count check and virtual lookup converge at a Dart boolean
        // inversion. Frame/pool offsets and object fields use AotCode masks.
        constexpr uint32_t predicate[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10041ef, 0xb840b040, 0x93417c01, 0xb4000061,
                0xf100043f, 0x5400006d, 0x910082c1, 0x14000015, 0xaa0103e0, 0xd2800001,
                0xeb00003f, 0x540002a2, 0xb840f040, 0x8b1c8000, 0xb840f001, 0x8b1c8021,
                0xb84c7020, 0x8b1c8000, 0xf85ff001, 0xd34c7c21, 0x91405f70, 0xf9420210,
                0xa90001f0, 0xaa0103e0, 0xaa0003fe, 0xf87e7abe, 0xd63f03c0, 0xaa0003e1,
                0xd27c0020, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr size_t return_site = 31;

        // Both covered confirmation builders save the result in a frame slot
        // before constructing the dialog data. Follow that same slot to its
        // boolean store, beside the separate false-valued reminder setting.
        std::optional<resolve::Function> dialog_consumer(const dart::AotCode &code, uint64_t call,
                                                         uint64_t segment_end) {
            auto spill = call + 4;
            unsigned value = 0;
            const auto copy = code.word(spill);
            if (move_x(copy) && rm(copy) == 0 && rd(copy) != 0 && rd(copy) < 15 &&
                dart::memory(code.word(spill + 4), 0xf8400000, 29, 0) &&
                dart::slot(dart::displacement(code.word(spill + 4)))) {
                value = rd(copy);
                spill += 8;
            }
            const auto save = code.word(spill);
            const auto slot = dart::displacement(save);
            if (!dart::memory(save, 0xf8000000, 29, value) || !dart::slot(slot)) return {};
            const auto end = std::min(segment_end, call + 0x200);
            for (auto pc = spill + 4; pc + 16 <= end; pc += 4) {
                const auto load = code.word(pc);
                if (!dart::memory(load, 0xf8400000, 29, rd(load)) ||
                    dart::displacement(load) != slot)
                    continue;
                const auto store = code.word(pc + 4);
                const auto false_value = code.word(pc + 8);
                const auto reminder = code.word(pc + 12);
                if (!dart::memory(store, 0xb8000000, 0, rd(load)) ||
                    (false_value & ~31u) != 0x9100c2c0 ||
                    !dart::memory(reminder, 0xb8000000, 0, rd(false_value)) ||
                    !dart::field(dart::displacement(store)) ||
                    !dart::field(dart::displacement(reminder)) ||
                    dart::displacement(store) == dart::displacement(reminder))
                    continue;
                return resolve::Function{call, pc + 16};
            }
            return {};
        }
    }

    bool resolve_remove_report(const resolve::ElfSnapshot &image, RemoveReportPlan &plan) {
        uint32_t shape[std::size(predicate)];
        std::transform(std::begin(predicate), std::end(predicate), std::begin(shape),
                       [](uint32_t word) { return word & dart::AotCode::mask(word); });
        const dart::AotCode code(image);
        const auto owner = code.unique(shape);
        if (!owner) return false;
        const auto word = [&](size_t index) { return code.word(owner->begin + index * 4); };
        // These are semantic constants masked by the shared opcode matcher.
        if (word(11) != predicate[11] || word(20) != predicate[20] || word(24) != predicate[24] ||
            !dart::field(dart::displacement(word(3))) ||
            !dart::field(dart::displacement(word(14))) ||
            !dart::field(dart::displacement(word(16))) ||
            !dart::field(dart::displacement(word(18))) ||
            dart::displacement(word(3)) == dart::displacement(word(14)))
            return false;

        for (const auto &segment: image.headers) {
            if (segment.p_type != PT_LOAD || (segment.p_flags & (PF_R | PF_X)) != (PF_R | PF_X))
                continue;
            const auto end = segment.p_vaddr + segment.p_filesz;
            for (auto pc: code.calls({segment.p_vaddr, end}, owner->begin)) {
                const auto dialog = dialog_consumer(code, pc, end);
                if (!dialog) continue;
                plan = {*owner, *dialog, owner->begin + return_site * 4, word(return_site)};
                return true;
            }
        }
        return false;
    }
}
