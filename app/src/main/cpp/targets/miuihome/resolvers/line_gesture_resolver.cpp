#include "line_gesture_resolver.h"
#include "core/dart/aot_code.h"

namespace mihelper {
    namespace {
        using dart::AotCode;
        using resolve::Function;
        using namespace resolve::a64;

        constexpr uint32_t return_null = 0xaa1603e0;
        constexpr uint32_t restore_frame = 0xaa1d03ef;
        constexpr uint32_t pop_frame = 0xa8c179fd;
        constexpr uint32_t ret = 0xd65f03c0;
        constexpr uint32_t bool_tbnz = 0x37200000;

        // Activation takes a gesture-kind string in X3. Its initial equality
        // check identifies the pooled long-press argument used by the callers.
        constexpr std::array activate_head{
                0xa9bf79fdu, 0xaa0f03fdu, 0xd10001efu, 0xaa0103e0u, 0xf80003a1u,
                0xaa0303e1u, 0xf80003a2u, 0xf80003a3u, 0x91400370u, 0xf9400210u,
                0xa90005f0u, 0x94000000u,
        };

        bool null_epilogue(const AotCode &code, uint64_t pc) {
            return code.word(pc) == return_null && code.word(pc + 4) == restore_frame &&
                   code.word(pc + 8) == pop_frame && code.word(pc + 12) == ret;
        }

        std::optional<uint64_t> pool_slot(const AotCode &code, uint64_t pc, unsigned reg) {
            const auto add = code.word(pc);
            const auto load = code.word(pc + 4);
            if ((add & 0xffc003ff) != (0x91400360 | reg) ||
                (load & 0xffc003ff) != (0xf9400000 | reg << 5 | reg))
                return {};
            return uint64_t(imm12(add)) * 4096 + imm12(load) * 8;
        }

        struct ActionPath {
            uint64_t hotspot, branch, call;
        };

        std::optional<std::array<ActionPath, 2>> action_paths(
                const AotCode &code, Function owner, int32_t trigger_slot) {
            std::array<ActionPath, 2> paths{};
            size_t count = 0;
            for (auto pc = owner.begin; pc + 20 <= owner.end; pc += 4) {
                const auto branch = code.word(pc + 4);
                const auto kind = code.word(pc + 8);
                const auto args = code.word(pc + 12);
                if (!bl(code.word(pc)) || (branch & 0xfff8001f) != bool_tbnz ||
                    !dart::memory(kind, 0xf8400000, 29, 1) ||
                    dart::displacement(kind) != trigger_slot ||
                    (args & 0xffc003ff) != 0xf9400364 || !bl(code.word(pc + 16)))
                    continue;
                if (count == paths.size()) return {};
                paths[count++] = {call_target(code.word(pc), pc), pc + 4, pc + 16};
            }
            if (count != paths.size() || paths[0].hotspot == paths[1].hotspot ||
                !code.framed_function(paths[0].hotspot) || !code.framed_function(paths[1].hotspot))
                return {};
            const auto first_skip = test_target(code.word(paths[0].branch), paths[0].branch);
            const auto last_skip = test_target(code.word(paths[1].branch), paths[1].branch);
            const auto join = paths[0].call + 4;
            const auto branch = code.word(join);
            if (first_skip <= join || first_skip >= paths[1].branch ||
                last_skip != paths[1].call + 4 || last_skip + 16 > owner.end ||
                !null_epilogue(code, last_skip) || (branch & 0xfc000000) != 0x14000000 ||
                call_target(branch, join) != last_skip)
                return {};
            return paths;
        }

        // The first early exit in the stock action tests keyguard. Its locked
        // branch returns through the same Dart async return stub as stock.
        std::optional<uint64_t> stock_gate(const AotCode &code, Function owner) {
            for (auto pc = owner.begin + 12; pc + 8 < owner.end; pc += 4) {
                const auto w = code.word(pc);
                if ((w & 0xfff8001f) != bool_tbnz ||
                    !bl(code.word(pc - 4)) || code.word(pc - 8) != 0xaa0003e1)
                    continue;
                const auto target = test_target(w, pc);
                if (target < pc + 12 || target >= owner.end ||
                    code.word(target - 8) != return_null ||
                    (code.word(target - 4) & 0xfc000000) != 0x14000000)
                    return {};
                const auto getter = code.framed_function(call_target(code.word(pc - 4), pc - 4));
                if (!getter) return {};
                const auto async_return = call_target(code.word(target - 4), target - 4);
                if (!code.word(async_return)) return {};
                for (auto tail = target; tail + 8 <= owner.end; tail += 4) {
                    const auto branch = code.word(tail + 4);
                    if ((branch & 0xfc000000) == 0x14000000 &&
                        call_target(branch, tail + 4) == async_return)
                        return pc;
                }
                return {};
            }
            return {};
        }

        std::optional<Function> launch_bridge(const AotCode &code, Function segment,
                                              uint64_t pc, uint64_t async_return) {
            const auto trigger_load = code.word(pc - 12);
            const auto tail = code.word(pc + 8);
            if (!pool_slot(code, pc - 8, 4) ||
                !dart::memory(trigger_load, 0xf8400000, 29, 1) ||
                code.word(pc - 16) != 0xf90001e0 || code.word(pc + 4) != return_null ||
                (tail & 0xfc000000) != 0x14000000 || call_target(tail, pc + 8) != async_return)
                return {};
            const auto slot = dart::displacement(trigger_load);

            // The async bridge saves its method argument, replaces that slot
            // with the decoded trigger and passes the optional arguments via X15.
            for (auto entry = pc - 20; entry >= segment.begin && pc - entry <= 4096; entry -= 4) {
                if (code.word(entry) != 0xa9bf79fd || code.word(entry + 4) != 0xaa0f03fd) {
                    if (entry == segment.begin) break;
                    continue;
                }
                const auto owner = code.framed_function(entry);
                const auto save = code.word(entry + 16);
                if (!owner || pc + 12 > owner->end ||
                    !dart::memory(code.word(entry + 12), 0xf8000000, 29, 22) ||
                    !dart::memory(save, 0xf8000000, 29, 1) ||
                    !dart::slot(slot) || slot < -int32_t(imm12(code.word(entry + 8))) ||
                    dart::displacement(save) != slot ||
                    code.word(entry + 20) != 0xaa0203f0 ||
                    code.word(entry + 24) != 0xaa0103e2 ||
                    code.word(entry + 28) != 0xaa1003e1)
                    return {};
                return Function{entry, pc + 12};
            }
            return {};
        }

        bool callback_returns(const resolve::ElfSnapshot &image, const AotCode &code,
                              uint64_t activate, uint64_t action, uint64_t async_return,
                              LineGesturePlan &plan) {
            std::optional<Function> bridge;
            bool ambiguous_bridge = false;
            for (const auto &segment: image.headers) {
                if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X)) continue;
                const Function range{(segment.p_vaddr + 3) & ~uint64_t(3),
                                     segment.p_vaddr + segment.p_filesz};
                const auto words = image.executable_words(range);
                if (!words) continue;
                for (auto pc = range.begin + 20; pc + 20 <= range.end; pc += 4) {
                    const auto call = words->word(pc);
                    if (!bl(call)) continue;
                    const auto target = call_target(call, pc);
                    if (target == action && !ambiguous_bridge &&
                        pc + 4 != plan.action_returns[0] && pc + 4 != plan.action_returns[1]) {
                        if (const auto candidate = launch_bridge(code, range, pc, async_return)) {
                            if (bridge) ambiguous_bridge = true;
                            else bridge = candidate;
                        }
                    }
                    if (target != activate || !null_epilogue(code, pc + 4)) continue;
                    const auto slot = pool_slot(code, pc - 8, 3);
                    if (!slot || code.word(pc - 12) != 0xaa0003e2 ||
                        !dart::memory(code.word(pc - 16), 0xf8400000, 29, 1) ||
                        code.word(pc - 20) != 0xd63f03c0)
                        return false;
                    auto &result = plan.gesture_returns[*slot == plan.long_press_pool_slot ? 1 : 0];
                    if (result) return false;
                    result = pc + 4;
                    plan.evidence.push_back({pc - 20, pc + 20});
                }
            }
            if (bridge && !ambiguous_bridge) {
                plan.bridge_return = bridge->end - 8;
                plan.evidence.push_back(*bridge);
            }
            return plan.gesture_returns[0] && plan.gesture_returns[1];
        }
    }

    bool resolve_line_gesture(const resolve::ElfSnapshot &image, LineGesturePlan &out) {
        const AotCode code(image);
        const auto head = code.unique(activate_head);
        if (!head) return false;
        const auto activate = code.framed_function(head->begin);
        const auto long_slot = pool_slot(code, head->begin + 32, 16);
        if (!activate || !long_slot) return false;
        const auto kind_check = head->end;
        const auto stock_check = kind_check + 12;
        const auto kind_branch = code.word(kind_check);
        const auto stock_branch = code.word(stock_check);
        const auto body = stock_check + 20;
        if (body >= activate->end || (kind_branch & 0xfff8001f) != bool_tbnz ||
            (stock_branch & 0xfff8001f) != 0x36200000 ||
            test_target(kind_branch, kind_check) != body ||
            test_target(stock_branch, stock_check) != body ||
            !null_epilogue(code, stock_check + 4))
            return false;
        const auto trigger_slot = dart::displacement(code.word(head->begin + 28));
        const auto paths = action_paths(code, *activate, trigger_slot);
        if (!paths) return false;
        const auto first_call = (*paths)[0].call;
        const auto second_call = (*paths)[1].call;
        const auto action = call_target(code.word(first_call), first_call);
        if (action != call_target(code.word(second_call), second_call)) return false;
        const auto owner = code.framed_function(action);
        if (!owner) return false;
        const auto gate = stock_gate(code, *owner);
        if (!gate) return false;
        const auto trigger_save = code.word(owner->begin + 16);
        const auto launch_trigger = dart::displacement(trigger_save);
        if (!dart::memory(trigger_save, 0xf8000000, 29, 1) ||
            !dart::slot(launch_trigger) ||
            launch_trigger < -int32_t(imm12(code.word(owner->begin + 8))))
            return false;
        const auto locked_exit = test_target(code.word(*gate), *gate);
        const auto async_return = call_target(code.word(locked_exit - 4), locked_exit - 4);
        LineGesturePlan plan{};
        plan.stock_gate = *gate;
        plan.gate_register = rd(code.word(*gate));
        plan.action_returns = {first_call + 4, second_call + 4};
        plan.long_press_pool_slot = *long_slot;
        plan.action_trigger_slot = launch_trigger;
        plan.evidence = {*activate, {owner->begin, locked_exit}};
        if (!callback_returns(image, code, activate->begin, action, async_return, plan)) return false;
        out = std::move(plan);
        return true;
    }
}
