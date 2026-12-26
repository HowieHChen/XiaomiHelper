#include "clear_button_resolver.h"
#include "core/dart/aot_code.h"

namespace mihelper {
    namespace {
        using namespace resolve::a64;
        using resolve::Function;

        // Dart phone visibility and its boolean consumer. The first reactive
        // value controls temporary visibility. Later guards gate the scene.
        constexpr uint32_t phone[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10041ef, 0xf9403f40, 0xf94e8000, 0xf9402370,
                0x6b10001f, 0x54000061, 0xf97bf362, 0x94000000, 0x91402b70, 0xf941de10,
                0xf90001f0, 0xf9402b64, 0x94000000, 0xf81f83a0, 0xd2804171, 0xb8716801,
                0x8b1c8021, 0x94000000, 0x9100c2d0, 0x6b10001f, 0x540002a0, 0xf85f83a0,
                0xb8467001, 0x8b1c8021, 0x94000000, 0x36200200, 0xf85f83a1, 0xb8427020,
                0x8b1c8000, 0xb8407002, 0x8b1c8042, 0x6b16005f, 0x540000a0, 0xb840b002,
                0x8b1c8042, 0x6b16005f, 0x540000a0, 0x94000000, 0xd27c0001, 0xaa0103e0,
                0x14000002, 0x9100c2c0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t phone_consumer[] = {
                0xf85f83a0, 0xb844b001, 0x8b1c8021, 0xb8407022, 0x8b1c8042, 0xb840b041,
                0x340000a1, 0xb848b001, 0x8b1c8021, 0x94000000, 0x372000a0, 0xf9712b60,
                0xaa1d03ef, 0xa8c179fd, 0xd65f03c0, 0xf85f03a2, 0xb840f040, 0x8b1c8000,
                0xaa0003e1, 0xf81f83a0, 0x94000000, 0xf85f83a1, 0xaa0003e2, 0x94000000,
        };
        // The layout and animation builders both skip the visibility predicate
        // when the task list's length is zero.
        constexpr uint32_t phone_layout[] = {
                0xf85f83a0, 0xb844b001, 0x8b1c8021, 0xb8407022, 0x8b1c8042, 0xb840b041,
                0x34000161, 0xb848b001, 0x8b1c8021, 0x94000000, 0x362000e0, 0xf85f03a2,
                0xb840f041, 0x8b1c8021, 0x94000000, 0xaa0003e3, 0x14000002, 0x9100c2c3,
        };
        constexpr size_t task_count_branch = 6;
        // Fold Dock's opacity uses the same reactive fields as the phone path.
        constexpr uint32_t dock_opacity[] = {
                0xf85f83a2, 0xb8413041, 0x8b1c8021, 0xd2804171, 0xb8716823, 0x8b1c8063,
                0xaa0303e1, 0x94000000, 0x9100c2d0, 0x6b10001f, 0x54000160, 0xf85f83a0,
                0xb8413001, 0x8b1c8021, 0xb8467022, 0x8b1c8042, 0xaa0203e1, 0x94000000,
                0x36200060, 0x1e6e1000, 0x14000002, 0x6e201c00, 0xf85f83a0, 0xfc1a03a0,
                0xb8413001, 0x8b1c8021, 0x94000000,
        };
        constexpr uint32_t dock_button_entry[] = {
                0xa9bf79fd, 0xaa0f03fd, 0xd10161ef, 0xf81f83a1, 0xaa0203f0, 0xaa0103e2,
                0xaa1003e1, 0xf81f03a1, 0xd2800041, 0x94000000, 0xf85f83a2, 0xf81e83a0,
                0xb800f002, 0xf85f03a1, 0xf9420f64, 0x94000000, 0xf85f03a1, 0x94000000,
                0xf85ff001, 0xd34c7c21, 0xaa0003f0, 0xaa0103e0, 0xaa1003e1, 0xf9623762,
                0xd13f781e, 0xf87e7abe, 0xd63f03c0, 0xfc407000, 0x9141ef71, 0xfd421621,
                0x1e610802, 0x1e601000, 0x1e601841, 0xfc1b83a1,
        };
        // The dispatch table displacement varies with the snapshot's class layout.
        // Keep the class-ID extraction, table base, index register and BLR in the shape.
        constexpr size_t dock_dispatch_index = 24;
        constexpr uint32_t dock_button_build[] = {
                0x94000000, 0xf85e83a2, 0x91432361, 0xf9449c21, 0xf81f03a0, 0x94000000,
                0xaa0003e1, 0xf85f03a0, 0xb800f001, 0xf85e83a2, 0x91432361, 0xf944a021,
                0x94000000, 0xaa0003e1, 0xf85f03a0, 0xb8017001, 0xf85e83a2, 0x91432361,
                0xf944a421, 0x94000000, 0xaa0003e1, 0xf85f03a0, 0xb801f001, 0xf9730b61,
                0xb8033001, 0xf85f83a1, 0xb800b001, 0x94000000, 0xf81f83a0, 0x910082d0,
                0xf85f03be, 0xa90041fe, 0xaa0003e1, 0x91432364, 0xf944a884, 0x94000000,
                0xf85f83a0,
        };
        // Newer builders pass the first widget to a wrapper and return the wrapper.
        // Match the field read, null guard, dispatch, construction and X0 reload.
        constexpr uint32_t dock_wrapper[] = {
                0xb842f002, 0x8b1c8042, 0xf85f03a1, 0xf81e03a2, 0x94000000, 0x6b16001f,
                0x54000400, 0xf85ff001, 0xd34c7c21, 0xaa0003f0, 0xaa0103e0, 0xaa1003e1,
                0xd2800011, 0xf2a00011, 0x8b11001e, 0xf87e7abe, 0xd63f03c0, 0xf81f83a0,
                0x94000000, 0xf81f03a0, 0xf85e03b0, 0xf85f83be, 0xa900c1fe, 0xf85e83b0,
                0xf90001f0, 0xaa0003e1, 0x91400364, 0xf9400084, 0x94000000, 0xf85f03a0,
        };
        constexpr uint32_t dock_return[] = {0xaa1d03ef, 0xa8c179fd, 0xd65f03c0};
        constexpr uint32_t dock_empty[] = {
                0xb84e7001, 0x8b1c8021, 0x36200081, 0xf85f03a1, 0x94000000, 0x362000a0,
                0xf9712b60, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };

        template<size_t N>
        std::optional<Function> entry(const dart::AotCode &code, const uint32_t (&words)[N],
                                      size_t operand_index = SIZE_MAX,
                                      uint32_t operand_mask = UINT32_MAX) {
            std::array<uint32_t, N> shape{};
            std::transform(std::begin(words), std::end(words), shape.begin(),
                           [](uint32_t word) { return word & dart::AotCode::mask(word); });
            return code.unique(shape, operand_index, operand_mask);
        }

        std::optional<Function> window(const resolve::ElfSnapshot &image,
                                       std::span<const uint32_t> words, size_t anchor,
                                       std::optional<Function> limit = {}) {
            std::vector<uint32_t> masks;
            for (auto word: words) masks.push_back(dart::AotCode::mask(word));
            std::optional<Function> found;
            const auto scan = [&](uint64_t begin, uint64_t end) {
                const auto code = image.executable_words({begin, end});
                if (!code) return true;
                const auto anchor_word = words[anchor] & masks[anchor];
                for (auto pc = begin; pc + words.size_bytes() <= end; pc += 4) {
                    if ((code->word(pc + anchor * 4) & masks[anchor]) != anchor_word)
                        continue;
                    size_t i = 0;
                    for (; i < words.size(); ++i)
                        if ((code->word(pc + i * 4) & masks[i]) != (words[i] & masks[i])) break;
                    if (i != words.size()) continue;
                    if (found) return false;
                    found = Function{pc, pc + words.size_bytes()};
                }
                return true;
            };
            if (limit) {
                if (image.contains(limit->begin, limit->end - limit->begin, PF_R | PF_X) &&
                    scan(limit->begin, limit->end))
                    return found;
                return {};
            }
            for (const auto &segment: image.headers)
                if (segment.p_type == PT_LOAD &&
                    (segment.p_flags & (PF_R | PF_X)) == (PF_R | PF_X) &&
                    !scan((segment.p_vaddr + 3) & ~uint64_t(3), segment.p_vaddr + segment.p_filesz))
                    return {};
            return found;
        }
    }

    bool resolve_clear_button(const resolve::ElfSnapshot &image, ClearButtonPlan &plan) {
        const dart::AotCode code(image);
        const auto phone_owner = entry(code, phone);
        const auto dock_button = entry(code, dock_button_entry, dock_dispatch_index, 0xffc003ff);
        if (!phone_owner || !dock_button) return false;
        const auto consumed = window(image, phone_consumer, 6);
        const auto layout = window(image, phone_layout, task_count_branch);
        const auto dock = window(image, dock_opacity, 19);
        const auto empty = window(image, dock_empty, 5);
        auto tail = window(image, dock_button_build, 31,
                           Function{dock_button->end, dock_button->begin + 0x900});
        if (!consumed || !layout || !dock || !empty || !tail) return false;

        const auto word = [&](Function owner, size_t index) {
            return code.word(owner.begin + index * 4);
        };
        const auto target = [&](Function owner, size_t index) {
            return call_target(word(owner, index), owner.begin + index * 4);
        };
        const auto field = [&](Function owner, size_t index) {
            return dart::displacement(word(owner, index));
        };
        const auto indexed_field = word(*phone_owner, 16) >> 5 & 0xffff;
        const auto empty_offset = imm12(word(*empty, 6)) * 8;
        for (size_t index: {1u, 3u, 5u, 7u})
            if (field(*layout, index) != field(*consumed, index) ||
                !dart::field(field(*layout, index)))
                return false;
        if (!dart::field(indexed_field) || indexed_field != (word(*dock, 3) >> 5 & 0xffff) ||
            field(*phone_owner, 24) != field(*dock, 14) || !dart::field(field(*dock, 14)) ||
            field(*phone_owner, 15) != field(*phone_owner, 23) ||
            field(*phone_owner, 15) != field(*phone_owner, 28) ||
            target(*consumed, 20) != phone_owner->begin ||
            target(*layout, 14) != phone_owner->begin ||
            target(*phone_owner, 19) != target(*phone_owner, 26) ||
            target(*phone_owner, 19) != target(*consumed, 9) ||
            target(*phone_owner, 19) != target(*layout, 9) ||
            target(*phone_owner, 19) != target(*dock, 7) ||
            target(*phone_owner, 19) != target(*dock, 17) ||
            target(*phone_owner, 39) != target(*empty, 4) ||
            !empty_offset || empty_offset != imm12(word(*consumed, 11)) * 8 ||
            word(*dock_button, 8) != dock_button_entry[8] ||
            target(*tail, 5) != target(*tail, 12) || target(*tail, 5) != target(*tail, 19))
            return false;
        // The Dock widget has one normal return. Limit the tail to its owner.
        for (auto pc = dock_button->end; pc < tail->begin; pc += 4)
            if (code.word(pc) == 0xd65f03c0 ||
                (code.word(pc) == 0xa9bf79fd && code.word(pc + 4) == 0xaa0f03fd))
                return false;

        // In both paths replace X0 only after the final widget is reloaded.
        if (code.word(tail->end) == dock_return[0]) {
            if (field(*tail, 28) != field(*tail, 36)) return false;
        } else {
            const Function wrapper{tail->end, tail->end + sizeof(dock_wrapper)};
            // The builder reloads its original arguments, then passes the saved
            // child to the same allocator/constructor pair used for the child.
            if (!window(image, dock_wrapper, 16, wrapper) ||
                field(*dock_button, 3) != field(*tail, 36) ||
                field(*dock_button, 7) != field(wrapper, 2) ||
                field(*tail, 28) != field(wrapper, 23) ||
                target(*tail, 27) != target(wrapper, 18) ||
                target(*tail, 35) != target(wrapper, 28) ||
                !dart::field(field(wrapper, 0)) ||
                field(wrapper, 3) != field(wrapper, 20) ||
                field(wrapper, 17) != field(wrapper, 21) ||
                field(wrapper, 19) != field(wrapper, 29))
                return false;
            tail->end = wrapper.end;
        }
        const Function exit{tail->end, tail->end + sizeof(dock_return)};
        if (!window(image, dock_return, 0, exit)) return false;
        tail->end = exit.end;

        const auto site = [&](Function owner, size_t i, ClearButtonAction action) {
            return ClearButtonSite{owner.begin + i * 4, word(owner, i), action};
        };
        using Action = ClearButtonAction;
        plan = {{site(*phone_owner, 20, Action::Show), site(*phone_owner, 44, Action::HidePhone),
                 site(*dock, 8, Action::Show), site(exit, 0, Action::HideDock),
                 site(*layout, task_count_branch, Action::ShowWhenEmpty),
                 site(*consumed, task_count_branch, Action::ShowWhenEmpty)},
                {*phone_owner, *consumed, *dock, *empty, *dock_button, *tail, *layout},
                empty_offset};
        return true;
    }
}
