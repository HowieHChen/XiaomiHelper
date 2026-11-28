#include "icon_anim_resolver.h"
#include "core/dart/aot_code.h"
#include <bit>
#include <initializer_list>

namespace mihelper {
    namespace {
        using namespace resolve::a64;

        // Dart instruction shapes from the press handlers and renderers.
        // The matcher checks the relationships between the resolved operands
        // and calls before publishing any interception site.
        constexpr uint32_t shortcut_down[] = {
                0xfc400060, 0x91402f71, 0xfd420221, 0x1e612000, 0x54000080, 0xb8400060,
                0x8b1c8000, 0x362002a0, 0xd2800040, 0xfc000061, 0xaa0003e2, 0xaa1603e1,
                0x94000000, 0xf81f03a0, 0x9141f770, 0xf943be10, 0xb800f010, 0xf9498f61,
                0x94000000, 0xaa0003e1, 0xf85f03a0, 0xb800f020, 0xd2800042, 0xb800b022,
                0xf90001e1, 0xf85f83a1, 0xf941c764, 0x94000000, 0xf85f83a0, 0xb8400001,
                0x8b1c8021, 0x362002c1, 0x910082c1, 0xd2800043, 0xb8000001,
        };
        constexpr uint32_t shortcut_mask[] = {
                0xf9400ba0, 0xb8487002, 0x8b1c8042, 0x372000a2, 0xb8483002, 0x8b1c8042,
                0xaa0203e0, 0x14000002, 0x9100c2c0, 0xf81f03a0, 0xb840f022, 0x8b1c8042,
                0xf81f83a2, 0x94000000, 0xf85f03a1, 0xb800b001, 0xf85f83a1, 0xb800f001,
        };
        constexpr uint32_t folder_scale[] = {
                0x94000000, 0xb849b001, 0x8b1c8021, 0x94000000, 0xaa0003e1, 0xf85f83a0,
                0xb841f002, 0x8b1c8042, 0xf81e03a2, 0xfc407020, 0xfc1d83a0, 0xf9621761,
                0x94000000, 0xfc5d83a0, 0xf81f83a0, 0xfc01f000,
        };
        constexpr uint32_t folder_preview[] = {
                0x94000000, 0xb84a3001, 0x8b1c8021, 0x94000000, 0xaa0003e1, 0xf85f83a0,
                0xf81d83a1, 0xb841b002, 0x8b1c8042, 0x372007e2, 0x372000c1, 0x94000000,
                0x36200080, 0x9141f763, 0xf9422c63, 0x14000003, 0x91403763, 0xf941bc63,
        };
        constexpr uint32_t folder_original_preview[] = {
                0xb8413040, 0x8b1c8000, 0xb84a3001, 0x8b1c8021, 0x94000000, 0xaa0003e1,
                0xf85f83a0, 0xf81e83a1, 0xb841b002, 0x8b1c8042, 0xf81f03a2, 0x94000000,
                0xf85e83a1, 0xb800b001, 0xf85f03a1, 0xb800f001,
        };
        constexpr uint32_t folder_child_down[] = {
                0xaa0203e1, 0xaa0003e2, 0x94000000, 0xf85f83a1, 0x91409b71, 0xfd44b220,
                0x94000000, 0xaa1603e0, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };
        constexpr uint32_t folder_child_alpha[] = {
                0x4ea01c02, 0xfc1e83a0, 0xd2803271, 0xb8716820, 0x8b1c8000, 0xf9402370,
                0x6b10001f, 0x540003e0, 0xf81f83a0, 0xaa1603e1,
        };
        constexpr uint32_t folder_thumbnail[] = {
                0xf85f83a1, 0xf85f03a2, 0x94000000, 0xaa0003e1, 0x14000005, 0xf85f83a1,
                0xf85f03a2, 0x94000000, 0xaa0003e1, 0xf85f83a0, 0xf81e83a1, 0xb841b002,
                0x8b1c8042, 0xf81f03a2, 0x94000000, 0xf85f03a1, 0xb800b001, 0xf85e83a1,
                0xb800f001, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0,
        };

        struct Operand {
            unsigned index, shift;

            [[nodiscard]] uint32_t mask() const { return 31u << shift; }

            [[nodiscard]] unsigned reg(uint32_t word) const { return (word >> shift) & 31; }
        };

        constexpr Operand dest(unsigned i) { return {i, 0}; }

        constexpr Operand base(unsigned i) { return {i, 5}; }

        constexpr Operand source(unsigned i) { return {i, 16}; }

        struct RegisterRole {
            bool floating_point;
            std::initializer_list<Operand> operands;
        };

        // Only rename local values whose entire use chain is covered here.
        // The Dart ABI's argument, return, frame and object-pool roles stay fixed.
        constexpr RegisterRole shortcut_down_roles[] = {
                {true,  {dest(0),  base(3)}},             // current scale
                {true,  {dest(2),  source(3), dest(9)}}, // pressed scale
                {false, {dest(1),  base(2)}},           // scale pool address
                {false, {dest(14), base(15),  dest(15), dest(16)}},
        };
        constexpr RegisterRole shortcut_mask_roles[] = {
                {false, {dest(1),  base(2),  dest(2),  dest(3)}},
                {false, {dest(4),  base(5),  dest(5),  source(6)}},
                {false, {dest(6),  dest(8),  dest(9)}},
                {false, {dest(10), base(11), dest(11), dest(12)}},
        };
        constexpr RegisterRole folder_scale_roles[] = {
                {false, {dest(4),  base(9)}},
                {false, {dest(6),  base(7), dest(7), dest(8)}},
                {true,  {dest(9),  dest(10)}},
                {true,  {dest(13), dest(15)}},
        };
        constexpr RegisterRole folder_preview_roles[] = {
                {false, {dest(4), dest(6), dest(10)}},
                {false, {dest(7), base(8), dest(8), dest(9)}},
        };
        constexpr RegisterRole folder_original_roles[] = {
                {false, {dest(5), dest(7)}},
                {false, {dest(8), base(9), dest(9), dest(10)}},
        };
        constexpr RegisterRole child_down_roles[] = {
                {false, {dest(4), base(5)}},
        };
        constexpr RegisterRole child_alpha_roles[] = {
                {false, {dest(2), source(3)}},
                {false, {dest(5), source(6)}},
        };
        constexpr RegisterRole thumbnail_roles[] = {
                {false, {dest(11), base(12), dest(12), dest(13)}},
        };

        struct Pattern {
            std::span<const uint32_t> words;
            size_t anchor;
            std::span<const RegisterRole> roles;
            // One forward branch may land beyond the matched window.
            size_t external_branch = SIZE_MAX;

            [[nodiscard]] uint32_t mask(size_t index) const {
                const auto word = words[index];
                uint32_t bits = dart::AotCode::mask(word);
                // Keep fixed immediates such as the Dart boolean encoding,
                // outgoing argument slot and boxed-double payload offset.
                if (((word & 0x3b000000) == 0x39000000 && (rn(word) == 15 || rn(word) == 29)) ||
                    (unscaled_access(word) && rn(word) == 15) ||
                    word == folder_scale[9] ||
                    (((word & 0xff800000) == 0xd2800000) && word != folder_child_alpha[2]))
                    bits = 0xffffffff;
                if (index == external_branch)
                    bits &= bit_test(word) ? ~0x0007ffe0u : ~0x00ffffe0u;
                for (const auto &role: roles)
                    for (const auto operand: role.operands)
                        if (operand.index == index) bits &= ~operand.mask();
                return bits;
            }

            static bool unscaled_access(uint32_t word) { return (word & 0x3b200c00) == 0x38000000; }

            static bool stack_slot(uint32_t word) {
                return unscaled_access(word) && rn(word) == 29;
            }

            static bool bit_test(uint32_t word) { return (word & 0x7e000000) == 0x36000000; }
        };

        constexpr Pattern patterns[] = {
                {shortcut_down,           3,  shortcut_down_roles,  31},
                {shortcut_mask,           8,  shortcut_mask_roles},
                {folder_scale,            10, folder_scale_roles},
                {folder_preview,          9,  folder_preview_roles, 9},
                {folder_original_preview, 7,  folder_original_roles},
                {folder_child_down,       5,  child_down_roles},
                {folder_child_alpha,      0,  child_alpha_roles,    7},
                {folder_thumbnail,        4,  thumbnail_roles},
        };

        bool registers_match(const Pattern &pattern, std::span<const uint32_t> actual) {
            // Local GPRs can use Dart's volatile scratch registers. In
            // particular, a remap cannot consume the heap base or Dart SP.
            constexpr uint32_t scratch = 0x37fe0;  // X5..X14, X16..X17
            for (const auto &role: pattern.roles) {
                const auto first = *role.operands.begin();
                const unsigned reg = first.reg(actual[first.index]);
                if (!role.floating_point && reg != first.reg(pattern.words[first.index]) &&
                    !(scratch & (1u << reg)))
                    return false;
                for (const auto operand: role.operands)
                    if (operand.reg(actual[operand.index]) != reg) return false;
                for (const auto &other: pattern.roles) {
                    if (&other == &role || other.floating_point != role.floating_point) continue;
                    const auto start = *other.operands.begin();
                    const auto end = (other.operands.end() - 1)->index;
                    if (start.index <= (role.operands.end() - 1)->index && first.index <= end &&
                        reg == start.reg(actual[start.index]))
                        return false;
                }
            }
            return true;
        }

        resolve::Function dart_frame(const resolve::ElfSnapshot &image, uint64_t pc) {
            for (size_t i = 0; i <= 0x800 && i <= pc; i += 4) {
                const auto start = pc - i;
                const auto setup = image.word(start + 8).value_or(0);
                if (image.word(start) == 0xa9bf79fd && image.word(start + 4) == 0xaa0f03fd &&
                    (setup & 0xffc003ff) == 0xd10001ef)
                    return {start, start + 12};
            }
            return {};
        }

        bool operands_match(const resolve::ElfSnapshot &image, const Pattern &pattern,
                            std::span<const uint32_t> actual, resolve::Function window,
                            resolve::Function &frame) {
            frame = dart_frame(image, window.begin);
            if (!frame.end || frame.end > window.begin) return false;
            const auto frame_size = int32_t(imm12(image.word(frame.end - 4).value_or(0)));
            if (pattern.external_branch != SIZE_MAX) {
                const auto branch = actual[pattern.external_branch];
                const auto pc = window.begin + pattern.external_branch * 4;
                const auto target = Pattern::bit_test(branch) ? test_target(branch, pc)
                                                              : conditional_target(branch, pc);
                if (target < window.end || target - frame.begin > 0x1000 ||
                    !image.contains(target, 4, PF_R | PF_X))
                    return false;
            }
            for (size_t i = 0; i < actual.size(); ++i) {
                const auto expected = pattern.words[i];
                if (Pattern::stack_slot(expected)) {
                    const auto slot = dart::displacement(actual[i]);
                    if (!dart::slot(slot) || slot < -frame_size) return false;
                    for (size_t previous = 0; previous < i; ++previous) {
                        if (!Pattern::stack_slot(pattern.words[previous])) continue;
                        if ((dart::displacement(expected) ==
                             dart::displacement(pattern.words[previous])) !=
                            (slot == dart::displacement(actual[previous])))
                            return false;
                    }
                } else if (Pattern::unscaled_access(expected) && rn(expected) != 15 &&
                           !dart::field(dart::displacement(actual[i]))) {
                    return false;
                }
                if (bl(expected) &&
                    !image.contains(call_target(actual[i], window.begin + i * 4), 4, PF_R | PF_X))
                    return false;
            }
            return registers_match(pattern, actual);
        }

        struct Matches {
            std::array<resolve::Function, 2> windows{};
            std::array<resolve::Function, 2> frames{};
            size_t count = 0;
        };

        bool find_matches(const resolve::ElfSnapshot &image,
                          std::array<Matches, std::size(patterns)> &matches) {
            std::array<std::array<uint32_t, std::size(shortcut_down)>, std::size(patterns)> masks{};
            std::array<uint32_t, 64> opcode_candidates{};
            static_assert(std::size(patterns) <= 32);
            for (size_t j = 0; j < matches.size(); ++j)
                for (size_t i = 0; i < patterns[j].words.size(); ++i)
                    masks[j][i] = patterns[j].mask(i);
            for (size_t j = 0; j < matches.size(); ++j) {
                const auto anchor = patterns[j].anchor;
                const auto mask = masks[j][anchor] >> 26;
                const auto expected = (patterns[j].words[anchor] >> 26) & mask;
                for (uint32_t opcode = 0; opcode < opcode_candidates.size(); ++opcode)
                    if ((opcode & mask) == expected) opcode_candidates[opcode] |= 1u << j;
            }

            for (const auto &segment: image.headers) {
                if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X)) continue;
                const auto end = segment.p_vaddr + segment.p_filesz;
                const auto begin = (segment.p_vaddr + 3) & ~uint64_t(3);
                const auto code = image.executable_words({begin, end});
                if (!code) continue;
                for (auto pc = begin; pc + 4 <= end; pc += 4) {
                    const auto word = code->word(pc);
                    // The opcode bucket is only a prefilter derived from the
                    // same masks. Every surviving candidate gets the full check.
                    for (auto active = opcode_candidates[word >> 26]; active; active &= active - 1) {
                        const auto j = std::countr_zero(active);
                        const auto &pattern = patterns[j];
                        const auto anchor_mask = masks[j][pattern.anchor];
                        if ((word & anchor_mask) != (pattern.words[pattern.anchor] & anchor_mask) ||
                            pc < segment.p_vaddr + pattern.anchor * 4)
                            continue;
                        const auto start = pc - pattern.anchor * 4;
                        const auto size = pattern.words.size_bytes();
                        const auto candidate = image.executable_words({start, start + size});
                        if (!candidate) continue;
                        std::array<uint32_t, std::size(shortcut_down)> actual{};
                        bool equal = true;
                        for (size_t i = 0; i < pattern.words.size(); ++i) {
                            actual[i] = candidate->word(start + i * 4);
                            if ((actual[i] & masks[j][i]) != (pattern.words[i] & masks[j][i])) {
                                equal = false;
                                break;
                            }
                        }
                        if (!equal) continue;
                        const resolve::Function window{start, start + size};
                        resolve::Function frame{};
                        if (!operands_match(image, pattern,
                                            std::span(actual).first(pattern.words.size()),
                                            window, frame))
                            continue;
                        auto &result = matches[j];
                        if (result.count == (j == 0 ? 2u : 1u)) return false;
                        result.frames[result.count] = frame;
                        result.windows[result.count++] = window;
                    }
                }
            }
            return matches[0].count == 2 &&
                   std::all_of(matches.begin() + 1, matches.end(),
                               [](const Matches &match) { return match.count == 1; });
        }

        std::optional<resolve::Function> folder_press_writer(const resolve::ElfSnapshot &image,
                                                             uint64_t getter, uint64_t setter,
                                                             int32_t pressed, int32_t scale) {
            const dart::AotCode code(image);
            std::optional<resolve::Function> result;
            const auto field_read = [&](uint64_t pc, int32_t field) {
                const auto load = code.word(pc);
                return dart::memory(load, 0xb8400000, 0, 1) &&
                       dart::displacement(load) == field && code.word(pc + 4) == 0x8b1c8021;
            };
            for (const auto &segment: image.headers) {
                if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X)) continue;
                for (const auto set_pressed: code.calls(
                        {segment.p_vaddr, segment.p_vaddr + segment.p_filesz}, setter)) {
                    if (set_pressed < 36 || code.word(set_pressed - 4) != 0x910082c2 ||
                        !field_read(set_pressed - 12, pressed) ||
                        code.word(set_pressed + 4) != 0xaa1603e0 ||
                        code.word(set_pressed + 16) != 0xd65f03c0)
                        continue;
                    const auto receiver = code.word(set_pressed - 16);
                    const auto frame = dart_frame(image, set_pressed);
                    const auto slot = dart::displacement(receiver);
                    if (!frame.end || !dart::memory(receiver, 0xf8400000, 29, 0) ||
                        !dart::slot(slot) || slot < -int32_t(imm12(code.word(frame.end - 4))) ||
                        !dart::memory(code.word(frame.end), 0xf8000000, 29, 1) ||
                        dart::displacement(code.word(frame.end)) != slot)
                        continue;
                    const auto calls = code.calls({frame.end, set_pressed}, getter);
                    for (const auto read_pressed: calls) {
                        const auto skip = code.word(read_pressed + 4);
                        if (read_pressed < frame.end + 12 ||
                            !field_read(read_pressed - 8, pressed) ||
                            (skip & 0xfff8001f) != 0x36200000 ||
                            test_target(skip, read_pressed + 4) != set_pressed + 4)
                            continue;
                        auto reload = read_pressed - 12;
                        // Some builds also publish the current controller to
                        // its isolate static field before reading the Rx flag.
                        if (reload >= frame.end + 8 &&
                            (code.word(reload) & 0xffc003ff) == 0xf9000020 &&
                            (code.word(reload - 4) & 0xffc003ff) == 0xf9400341)
                            reload -= 8;
                        if (code.word(reload) != receiver) continue;
                        const auto writes = code.calls({read_pressed + 8, set_pressed}, setter);
                        if (writes.size() != 1 || writes.front() + 4 != set_pressed - 16) continue;
                        const auto set_scale = writes.front();
                        for (auto pc = read_pressed + 12; pc + 8 < set_scale; pc += 4) {
                            if (code.word(pc - 4) != receiver || !field_read(pc, scale)) continue;
                            // The scale Rx receiver either remains in X1 or is
                            // saved while the double is boxed and reloaded into X1.
                            const auto next = code.word(pc + 8);
                            const auto prev = code.word(set_scale - 4);
                            const bool pooled = pc + 16 == set_scale &&
                                                (next & 0xffc003ff) == 0x91400362 &&
                                                (prev & 0xffc003ff) == 0xf9400042;
                            const bool boxed = dart::memory(next, 0xf8000000, 29, 1) &&
                                               dart::slot(dart::displacement(next)) &&
                                               dart::displacement(next) >=
                                               -int32_t(imm12(code.word(frame.end - 4))) &&
                                               dart::memory(prev, 0xf8400000, 29, 1) &&
                                               dart::displacement(next) ==
                                               dart::displacement(prev) &&
                                               code.word(set_scale - 8) == 0xfc007040;
                            if (!pooled && !boxed) continue;
                            if (result) return {};
                            result = resolve::Function{frame.begin, set_pressed + 20};
                        }
                    }
                }
            }
            return result;
        }
    }

    bool resolve_icon_anim(const resolve::ElfSnapshot &image, IconAnimPlan &plan) {
        std::array<Matches, std::size(patterns)> matches;
        if (!find_matches(image, matches)) return false;
        const auto down = matches[0].windows[0];
        const auto second_down = matches[0].windows[1];
        const auto mask = matches[1].windows[0];
        const auto scale = matches[2].windows[0];
        const auto preview = matches[3].windows[0];
        const auto original = matches[4].windows[0];
        const auto child_down = matches[5].windows[0];
        const auto child_alpha = matches[6].windows[0];
        const auto thumbnail = matches[7].windows[0];
        const auto word = [&](resolve::Function window, size_t index) {
            return image.word(window.begin + index * 4).value_or(0);
        };
        const auto target = [&](resolve::Function window, size_t index) {
            return call_target(word(window, index), window.begin + index * 4);
        };
        const auto field = [&](resolve::Function window, size_t index) {
            return dart::displacement(word(window, index));
        };
        for (auto handler: {down, second_down}) {
            if (!dart::field(field(handler, 0)) || !dart::field(field(handler, 5)) ||
                field(handler, 0) != field(handler, 9) || field(handler, 5) != field(handler, 29) ||
                field(handler, 5) != field(handler, 34))
                return false;
        }
        if (field(down, 0) == field(second_down, 0) || field(down, 5) == field(second_down, 5) ||
            (field(mask, 4) != field(down, 5) && field(mask, 4) != field(second_down, 5)) ||
            target(down, 27) != target(second_down, 27) || target(scale, 0) != target(preview, 0) ||
            target(scale, 3) != target(preview, 3) || target(preview, 3) != target(original, 4) ||
            field(preview, 1) != field(original, 2) ||
            field(preview, 1) == field(scale, 1) ||
            target(mask, 13) != target(original, 11) || target(mask, 13) != target(thumbnail, 14) ||
            field(mask, 15) != field(original, 13) || field(mask, 15) != field(thumbnail, 16) ||
            field(mask, 17) != field(original, 15) || field(mask, 17) != field(thumbnail, 18) ||
            field(mask, 15) == field(mask, 17) ||
            !dart::field((word(child_alpha, 2) >> 5) & 0xffff) ||
            target(child_down, 6) != matches[6].frames[0].begin ||
            matches[6].frames[0].end != child_alpha.begin)
            return false;
        const auto folder_press = folder_press_writer(image, target(preview, 3),
                                                      target(child_down, 2), field(preview, 1),
                                                      field(scale, 1));
        if (!folder_press) return false;

        const auto site = [&](resolve::Function window, size_t index, IconAnimAction action,
                              Operand value) {
            return IconAnimSite{window.begin + index * 4, word(window, index), action,
                                value.reg(word(window, value.index))};
        };
        using Action = IconAnimAction;
        plan.sites = {site(down, 9, Action::IconScale, dest(9)),
                      site(second_down, 9, Action::IconScale, dest(9)),
                      site(mask, 9, Action::IconMask, dest(9)),
                      site(scale, 10, Action::FolderScale, dest(10)),
                      site(preview, 4, Action::FolderMask, source(4)),
                      site(original, 5, Action::FolderMask, source(5)),
                      site(child_alpha, 0, Action::FolderChildAlpha, source(0)),
                      site(thumbnail, 13, Action::FolderMask, dest(13))};
        size_t index = 0;
        for (const auto &match: matches)
            for (size_t i = 0; i < match.count; ++i)
                plan.windows[index++] = {match.frames[i].begin, match.windows[i].end};
        plan.windows[index] = *folder_press;
        plan.folder_child_down_return = child_down.begin + 28;
        return true;
    }
}
