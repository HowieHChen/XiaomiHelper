#include "back_haptic_resolver.h"
#include "core/resolve/arm64.h"
#include <algorithm>

namespace mihelper {
    namespace {
        using namespace resolve;
        using namespace resolve::a64;

        uint32_t word(const ElfSnapshot &image, uint64_t at) { return image.word(at).value_or(0); }

        const Function *owner(const std::vector<Function> &functions, uint64_t pc) {
            auto it = std::upper_bound(functions.begin(), functions.end(), pc,
                                       [](uint64_t value, const Function &f) {
                                           return value < f.begin;
                                       });
            if (it == functions.begin()) return nullptr;
            --it;
            return pc < it->end ? &*it : nullptr;
        }

        struct Anchor {
            Function function{};
            uint64_t reference = 0;
        };

        std::optional<Anchor>
        anchor(const ElfSnapshot &image, const std::vector<Function> &functions,
               std::string_view text) {
            const auto literal = image.unique_literal(text);
            if (!literal) return {};
            std::optional<Anchor> result;
            for (const auto &segment: image.headers) {
                if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X)) continue;
                const Function range{segment.p_vaddr, segment.p_vaddr + segment.p_filesz};
                const auto code = image.executable_words(range);
                if (!code) continue;
                for (auto at = range.begin; at + 8 <= range.end; at += 4) {
                    const auto a = code->word(at);
                    if (!adrp(a)) continue;
                    const auto b = code->word(at + 4);
                    if (rd(b) != 0) continue; // Rust logger's format argument, not arbitrary data
                    const auto target = address(a, b, at);
                    if (!target || *target > *literal || *literal - *target > 4) continue;
                    const auto *function = owner(functions, at);
                    if (!function || at + 8 > function->end || result) return {};
                    result = Anchor{*function, at + 4};
                }
            }
            return result;
        }

        std::optional<uint64_t> plt(const ElfSnapshot &image, uint64_t slot) {
            std::optional<uint64_t> result;
            for (const auto &segment: image.headers) {
                if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X)) continue;
                const Function range{segment.p_vaddr, segment.p_vaddr + segment.p_filesz};
                const auto code = image.executable_words(range);
                if (!code) continue;
                for (auto at = range.begin; at + 16 <= range.end; at += 4) {
                    const auto a = code->word(at);
                    if (!adrp(a) || rd(a) != 16) continue;
                    const auto b = code->word(at + 4);
                    // Standard AArch64 ELF PLT stub; this is an ABI contract, not a ROM offset.
                    if ((b & 0xffc003ff) != 0xf9400211 ||
                        page(a, at) + imm12(b) * 8 != slot)
                        continue;
                    const auto c = code->word(at + 8), d = code->word(at + 12);
                    if (!add_imm(c) || rd(c) != 16 || rn(c) != 16 || imm12(c) != imm12(b) * 8 ||
                        d != 0xd61f0220 || result)
                        return {};
                    result = at;
                }
            }
            return result;
        }

        struct Call {
            uint64_t pc, argument;
        };

        std::optional<Call>
        effect_zero_call(const ElfSnapshot &image, Function function, uint64_t plt_target) {
            std::optional<Call> result;
            for (uint64_t at = function.begin + 12; at + 4 <= function.end; at += 4) {
                const uint32_t call = word(image, at);
                if (!bl(call) || call_target(call, at) != plt_target) continue;
                const auto argument = address(word(image, at - 12), word(image, at - 8), at - 12);
                if (!argument || rd(word(image, at - 8)) != 0 ||
                    word(image, at - 4) != 0x2a1f03e1 ||
                    !image.contains(*argument, 8) || result)
                    return {};
                result = Call{at, *argument};
            }
            return result;
        }

        bool ready_latch(const ElfSnapshot &image, Function f, Call call) {
            if (call.pc + 12 > f.end) return false;
            const uint32_t one_word = word(image, call.pc + 4), store = word(image, call.pc + 8);
            const unsigned temp = rd(one_word), receiver = rn(store), field = imm12(store);
            if (temp == 31 || receiver < 19 || receiver > 28 || !one(one_word, temp) ||
                !str_b(store) || rd(store) != temp)
                return false;
            bool captured = false, checked = false;
            for (uint64_t at = f.begin; at + 8 <= call.pc; at += 4) {
                const uint32_t w = word(image, at), next = word(image, at + 4);
                if (move_x(w) && rd(w) == receiver && rm(w) == 0) captured = true;
                if (ldr_b(w) && rn(w) == 0 && imm12(w) == field && cbnz(next) &&
                    rd(w) == rd(next) && conditional_target(next, at + 4) == call.pc + 12)
                    checked = true;
            }
            // The call's result is not tested; the original latch and epilogue still run.
            return captured && checked && word(image, f.end - 4) != 0;
        }

        std::optional<unsigned> logged_back_register(const ElfSnapshot &image, Anchor stop) {
            // Bind the FIRST boolean log argument, not a nearby similarly named flag.
            std::optional<unsigned> stack_field;
            const uint64_t begin = std::max(stop.function.begin,
                                            stop.reference > 64 ? stop.reference - 64 : 0);
            for (uint64_t at = begin; at + 16 <= stop.reference; at += 4) {
                const uint32_t a = word(image, at), b = word(image, at + 4);
                const uint32_t c = word(image, at + 8), d = word(image, at + 12);
                if (!add_imm(a) || rn(a) != 31 || rd(a) == 31 || !address(b, c, at + 4) ||
                    (d & 0xffc00000) != 0xa9000000 || (rn(d) != 29 && rn(d) != 31) ||
                    rd(d) != rd(a) || ((d >> 10) & 31) != rd(c))
                    continue;
                if (stack_field) return {};
                stack_field = imm12(a);
            }
            if (!stack_field) return {};
            std::optional<unsigned> source;
            bool true_value = false, false_value = false;
            for (uint64_t at = stop.function.begin; at + 4 <= stop.function.end; at += 4) {
                const uint32_t w = word(image, at);
                if (!str_b(w) || rn(w) != 31 || imm12(w) != *stack_field || rd(w) == 31) continue;
                if (source && *source != rd(w)) return {};
                source = rd(w);
            }
            if (!source || *source < 19 || *source > 28) return {};
            for (uint64_t at = stop.function.begin; at + 4 <= stop.function.end; at += 4) {
                const auto w = word(image, at);
                true_value |= one(w, *source);
                false_value |= zero(w, *source);
            }
            return true_value && false_value ? source : std::nullopt;
        }

        bool terminal_wrapper(const ElfSnapshot &image, const std::vector<Function> &functions,
                              uint64_t target) {
            const auto *f = owner(functions, target);
            if (!f || f->begin != target || f->end - target > 128 ||
                !bl(word(image, f->end - 4)))
                return false;
            const auto *next = owner(functions, f->end);
            const auto first = word(image, f->end);
            if (!next || next->begin != f->end ||
                ((first & 0xffc003ff) != 0xd10003ff && (first & 0xffc07fff) != 0xa9807bfd))
                return false;
            // These straight-line wrappers end in a call and have no normal return.
            // Treating the call as falling through would enter a different unwind owner.
            for (auto pc = target; pc < f->end; pc += 4) {
                const auto w = word(image, pc);
                if ((w & 0xfe000000) == 0xd6000000 || (w & 0xfc000000) == 0x14000000 ||
                    (w & 0x7c000000) == 0x34000000 || (w & 0xff000010) == 0x54000000)
                    return false;
            }
            return true;
        }

        // A preserved register can carry the permission across the logger call. Walk
        // back through the stop owner's direct predecessors and require every reaching
        // definition to reload the same stack flag (either LDR or a member of LDP).
        std::optional<unsigned> permission_stack_slot(const ElfSnapshot &image, Function f,
                                                      const std::vector<Function> &functions,
                                                      uint64_t use, unsigned reg) {
            const size_t count = (f.end - f.begin) / 4;
            std::vector<std::vector<size_t>> predecessors(count);
            for (size_t i = 0; i < count; ++i) {
                const auto pc = f.begin + i * 4;
                const auto w = word(image, pc);
                const auto add_edge = [&](uint64_t target) {
                    if (target >= f.begin && target < f.end)
                        predecessors[(target - f.begin) / 4].push_back(i);
                };
                if ((w & 0xfc000000) == 0x14000000) {
                    add_edge(call_target(w, pc));
                    continue;
                }
                if ((w & 0xfffffc1f) == 0xd61f0000) return {}; // unknown successors
                if ((w & 0xfe000000) == 0xd6000000 && (w & 0xfffffc1f) != 0xd63f0000)
                    continue; // RET
                if ((w & 0xffe0001f) == 0xd4200000) continue; // BRK has no fallthrough
                if (bl(w) && terminal_wrapper(image, functions, call_target(w, pc))) continue;
                if ((w & 0x7e000000) == 0x36000000) add_edge(test_target(w, pc));
                if ((w & 0x7e000000) == 0x34000000 || (w & 0xff000010) == 0x54000000)
                    add_edge(conditional_target(w, pc));
                add_edge(pc + 4);
            }
            std::optional<unsigned> slot;
            std::vector<size_t> pending{(use - f.begin) / 4};
            std::vector<bool> seen(count);
            while (!pending.empty()) {
                const auto index = pending.back();
                pending.pop_back();
                if (seen[index]) continue;
                seen[index] = true;
                if (predecessors[index].empty()) return {};
                for (const auto pred: predecessors[index]) {
                    const auto w = word(image, f.begin + pred * 4);
                    std::optional<unsigned> source;
                    const bool pair = (w & 0xffc00000) == 0x29400000;
                    const unsigned second = (w >> 10) & 31;
                    if (ldr_w(w) && rd(w) == reg && rn(w) == 31) source = imm12(w) * 4;
                    if (pair && rn(w) == 31 && (rd(w) == reg || second == reg)) {
                        const auto offset = sign((w >> 15) & 127, 7) * 4 + (second == reg ? 4 : 0);
                        if (offset < 0) return {};
                        source = unsigned(offset);
                    }
                    if (source) {
                        if (slot && *slot != *source) return {};
                        slot = source;
                        continue;
                    }
                    // Branches, calls and stores do not assign the preserved register.
                    const bool branch_or_call = (w & 0x7c000000) == 0x14000000 ||
                                                (w & 0x7c000000) == 0x34000000 ||
                                                (w & 0xff000010) == 0x54000000 ||
                                                (w & 0xfffffc1f) == 0xd63f0000;
                    const bool store = (w & 0x3b400000) == 0x39000000 ||
                                       (w & 0x3a400000) == 0x28000000;
                    const bool load_pair = (w & 0x3a400000) == 0x28400000;
                    const bool writes_base = ((w & 0x3b200400) == 0x38000400) ||
                                             ((w & 0x3a800000) == 0x28800000);
                    const bool adjusts_stack = (w & 0x3f00001f) == 0x1100001f;
                    if ((!branch_or_call && !store && rd(w) == reg) ||
                        (load_pair && second == reg) || adjusts_stack ||
                        (writes_base && (rn(w) == reg || rn(w) == 31)))
                        return {};
                    pending.push_back(pred);
                }
            }
            return slot;
        }

        struct ReleaseGate {
            uint64_t branch;
            unsigned tested_mode;
        };

        std::optional<ReleaseGate>
        release_gate(const ElfSnapshot &image, Function f, const std::vector<Function> &functions,
                     Call call, unsigned back) {
            std::optional<ReleaseGate> result;
            for (uint64_t at = f.begin + 20; at + 28 <= call.pc; at += 4) {
                const uint32_t gate = word(image, at);
                if (!tbz(gate) || test_target(gate, at) != call.pc + 4) continue;
                const unsigned permission = rd(gate);
                if (permission == 31 || permission == back) continue;
                // The restriction may be spilled across the logger. Only accept a
                // stack reload feeding the ORR directly, before the same six-op gate.
                const auto first = word(image, at + 4);
                const bool reload = ldr_w(first) && rn(first) == 31;
                const auto expr = at + (reload ? 8 : 4);
                const auto guard = expr + 24;
                if (guard + 16 != call.pc - 12) continue;
                const uint32_t eor = word(image, expr), orr = word(image, expr + 4);
                const unsigned temp = rd(eor), restriction = rn(orr);
                if (reload) {
                    if (rd(first) != restriction || restriction > 18 ||
                        restriction == temp)
                        continue;
                } else if (restriction < 19 || restriction > 28) {
                    continue;
                }
                if ((eor & 0xfffffc00) != 0x52000000 || rn(eor) != back || temp == 31 ||
                    temp == back ||
                    (orr & 0xffe0fc00) != 0x2a000000 || rd(orr) != temp || rm(orr) != temp ||
                    restriction == back || !cmp_one(word(image, expr + 8), temp))
                    continue;
                const auto branch = word(image, expr + 12), and_word = word(image, expr + 16);
                const auto zero_branch = word(image, expr + 20);
                // AND is commutative. The other operand must still be preserved.
                const auto other = rn(and_word) == back ? rm(and_word) : rn(and_word);
                if ((branch & 0xff00001f) != 0x54000001 ||
                    conditional_target(branch, expr + 12) != guard ||
                    (and_word & 0xffe0fc00) != 0x0a000000 || rd(and_word) != temp ||
                    (rn(and_word) != back && rm(and_word) != back) ||
                    other < 19 || other > 28 || other == back || !cbz(zero_branch) ||
                    rd(zero_branch) != temp ||
                    conditional_target(zero_branch, expr + 20) != call.pc + 4)
                    continue;
                // Prove this gate is the feedback permission expression (two stack flags),
                // rather than a commit/cancel decision elsewhere in the same function.
                const auto e = word(image, at - 4);
                if ((e & 0xfffffc00) != 0x1a9f1400 || rd(e) != permission) continue;
                const auto value_reg = rn(e);
                auto compare_pc = at - 8;
                const auto load = word(image, compare_pc);
                std::optional<unsigned> permission_slot;
                if (ldr_w(load) && rn(load) == 31 && rd(load) == value_reg) {
                    permission_slot = imm12(load) * 4;
                    compare_pc -= 4;
                } else if (value_reg >= 19 && value_reg <= 28 && value_reg != back) {
                    permission_slot = permission_stack_slot(image, f, functions, at - 4, value_reg);
                }
                if (!permission_slot) continue;
                const auto a = word(image, compare_pc - 8), b = word(image, compare_pc - 4);
                const auto c = word(image, compare_pc);
                const unsigned source = rd(a);
                if (!ldr_w(a) || rn(a) != 31 || (b & 0xfffffc00) != 0x12001c00 || rd(b) != source ||
                    rn(b) != source || (c & 0xffc0001f) != 0x7100001f || rn(c) != source ||
                    imm12(a) * 4 == *permission_slot ||
                    (compare_pc == at - 8 && source == value_reg))
                    continue;
                // Remaining instructions only guard the shared native context before BL.
                const auto g0 = word(image, guard), g1 = word(image, guard + 4);
                const auto g2 = word(image, guard + 8), g3 = word(image, guard + 12);
                if (!address(g0, g1, guard) || (g2 & 0xfffffc00) != 0x88dffc00 ||
                    rd(g0) != rn(g1) || rd(g1) != rn(g2) || rd(g2) != rd(g3) || !cbnz(g3))
                    continue;
                // The original return decision must still consume the logged register.
                bool consumed = false;
                for (uint64_t pc = call.pc + 4; pc < std::min(f.end, call.pc + 128); pc += 4)
                    if (const auto w = word(image, pc); tbnz(w) && rd(w) == back) consumed = true;
                if (!consumed || result) return {};
                result = ReleaseGate{at, imm12(c)};
            }
            return result;
        }

        std::optional<uint64_t>
        action_result(const ElfSnapshot &image, Function function, uint64_t plt_target) {
            std::optional<uint64_t> result;
            for (uint64_t at = function.begin; at + 8 <= function.end; at += 4) {
                const uint32_t w = word(image, at), next = word(image, at + 4);
                if (!bl(w) || call_target(w, at) != plt_target) continue;
                // W0 is still the plt_target's result. The original event dispatch bounds
                // check must follow, before W0 is reused for another function argument.
                if ((next & 0xffc003ff) != 0x7100001f || imm12(next) < 3 || imm12(next) > 32 ||
                    result)
                    return {};
                result = at + 4;
            }
            return result;
        }
    }

    bool resolve_back_haptic(const resolve::ElfSnapshot &image, BackHapticPlan &out,
                             const char *&error) {
        out = {};
        error = "unwind";
        std::vector<resolve::Function> functions;
        if (!image.functions(functions)) return false;
        error = "log anchors (missing/ambiguous)";
        const auto ready = anchor(image, functions,
                                  " execute haptic feedback, ready_state: READY_STATE_BACK");
        const auto stop = anchor(image, functions, "on_swipe_stop result: should_invoke_back=");
        if (!ready || !stop || ready->function.begin == stop->function.begin) return false;
        error = "owner bounds";
        if (ready->function.end - ready->function.begin < 64 ||
            ready->function.end - ready->function.begin > 4096 ||
            stop->function.end - stop->function.begin < 128 ||
            stop->function.end - stop->function.begin > 65536)
            return false;
        error = "imports/PLT (missing/ambiguous)";
        const auto haptic_slot = image.import_slot("HapticFeedback_perform_ext_haptic_feedback");
        const auto action_slot = image.import_slot("input_MotionEvent_getActionMasked");
        if (!haptic_slot || !action_slot) return false;
        const auto haptic = plt(image, *haptic_slot), action = plt(image, *action_slot);
        if (!haptic || !action) return false;
        error = "effect-zero callers/latch";
        const auto ready_call = effect_zero_call(image, ready->function, *haptic);
        const auto stop_call = effect_zero_call(image, stop->function, *haptic);
        if (!ready_call || !stop_call || ready_call->argument != stop_call->argument ||
            !ready_latch(image, ready->function, *ready_call))
            return false;
        error = "logged return decision";
        const auto back = logged_back_register(image, *stop);
        if (!back) return false;
        error = "release feedback gate";
        const auto gate = release_gate(image, stop->function, functions, *stop_call, *back);
        if (!gate) return false;
        error = "input action result";
        const auto input = action_result(image, stop->function, *action);
        if (!input || *input >= gate->branch) return false;
        out.sites = {ready_call->pc + 4, stop_call->pc + 4, *input, gate->branch, *haptic + 12,
                     ready_call->argument,
                     word(image, *input), word(image, gate->branch), word(image, *haptic + 12),
                     uint8_t(*back), uint8_t(rd(word(image, gate->branch))),
                     uint8_t(rn(word(image, *haptic + 12)))};
        if (!detail::resolve_ready_extension(image, functions, ready->function, *haptic,
                                             gate->tested_mode, out, error))
            return false;
        // Capture the resolved source itself, not a known ROM's words. Recheck
        // before installation to reject changes between snapshot and live patching.
        for (const auto f: {ready->function, stop->function, Function{*haptic, *haptic + 16},
                            Function{*action, *action + 16}})
            for (uint64_t at = f.begin; at + 4 <= f.end; at += 4)
                out.checks.push_back({at, word(image, at)});
        error = "resolved";
        return true;
    }

}
