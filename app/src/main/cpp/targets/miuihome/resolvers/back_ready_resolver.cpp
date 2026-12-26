#include "back_haptic_resolver.h"
#include "core/resolve/arm64.h"
#include <algorithm>
#include <array>
#include <cstring>

namespace mihelper::detail {
    namespace {
        using namespace resolve;
        using namespace resolve::a64;

        uint32_t word(const ElfSnapshot &im, uint64_t pc) { return im.word(pc).value_or(0); }

        const Function *owner(const std::vector<Function> &fs, uint64_t pc) {
            auto i = std::upper_bound(fs.begin(), fs.end(), pc,
                                      [](uint64_t p, const Function &f) { return p < f.begin; });
            if (i == fs.begin()) return nullptr;
            --i;
            return pc < i->end ? &*i : nullptr;
        }

        void capture(const ElfSnapshot &im, Function f, BackHapticPlan &plan) {
            for (uint64_t pc = f.begin; pc + 4 <= f.end; pc += 4)
                plan.checks.push_back({pc, word(im, pc)});
        }

        std::optional<Function> anchor(const ElfSnapshot &im, const std::vector<Function> &fs,
                                       std::string_view text) {
            auto literal = im.unique_literal(text);
            if (!literal) return {};
            std::optional<Function> result;
            for (const auto &s: im.headers) {
                if (s.p_type != PT_LOAD || !(s.p_flags & PF_X)) continue;
                const Function range{s.p_vaddr, s.p_vaddr + s.p_filesz};
                const auto code = im.executable_words(range);
                if (!code) continue;
                for (auto pc = range.begin; pc + 8 <= range.end; pc += 4) {
                    const auto a = code->word(pc);
                    if (!adrp(a)) continue;
                    const auto b = code->word(pc + 4);
                    if (rd(b) != 0) continue;
                    auto target = address(a, b, pc);
                    if (!target || *target > *literal || *literal - *target > 4) continue;
                    auto f = owner(fs, pc);
                    if (!f || result) return {};
                    result = *f;
                }
            }
            return result;
        }

        bool branch(uint32_t w) { return (w & 0xfc000000) == 0x14000000; }

        bool eq_branch(uint32_t w) { return (w & 0xff00001f) == 0x54000000; }

        bool cmp_immediate(uint32_t w) { return (w & 0xffc0001f) == 0x7100001f; }

        bool add_w(uint32_t w) { return (w & 0xffc00000) == 0x11000000; }

        bool sub_w(uint32_t w) { return (w & 0xffc00000) == 0x51000000; }

        bool and_byte(uint32_t w) { return (w & 0xfffffc00) == 0x12001c00; }

        bool movz_w(uint32_t w) { return (w & 0xffe00000) == 0x52800000; }

        unsigned mov_imm(uint32_t w) { return (w >> 5) & 65535; }

// Decode the native discriminant from the actual 24-byte config string test.
// No assumption that INTENT_BALL keeps enum value 1 across builds.
        bool intent_ball_value(const ElfSnapshot &im, Function f, uint32_t value) {
            constexpr char name[] = "VoiceAssistantIntentBall";
            std::array<uint64_t, 3> expected{};
            std::memcpy(expected.data(), name, 24);
            std::array<std::optional<uint64_t>, 32> constants{};
            unsigned matched = 0;
            for (uint64_t pc = f.begin; pc + 12 <= f.end; pc += 4) {
                auto w = word(im, pc);
                if ((w & 0xff800000) == 0xd2800000) {
                    constants[rd(w)] = uint64_t(mov_imm(w)) << (((w >> 21) & 3) * 16);
                } else if ((w & 0xff800000) == 0xf2800000 && constants[rd(w)]) {
                    const unsigned shift = ((w >> 21) & 3) * 16;
                    constants[rd(w)] = (*constants[rd(w)] & ~(uint64_t(65535) << shift)) |
                                       (uint64_t(mov_imm(w)) << shift);
                } else if ((w & 0xffe0fc1f) == 0xeb00001f ||
                           ((w & 0xffe00c10) == 0xfa400000 && ((w >> 12) & 15) == 0)) {
                    if (matched < 3 && constants[rm(w)] && *constants[rm(w)] == expected[matched]) {
                        ++matched;
                        if (matched != 3) continue;
                        const auto b = word(im, pc + 4), v = word(im, pc + 8), merge = word(im, pc +
                                                                                                12);
                        if ((b & 0xff00001f) != 0x54000001 || !movz_w(v) || mov_imm(v) != value ||
                            rd(v) < 19 || rd(v) > 28 || !branch(merge))
                            return false;
                        const auto join = call_target(merge, pc + 12);
                        if (conditional_target(b, pc + 4) <= pc + 12 || join <= pc + 12 ||
                            join >= f.end)
                            return false;
                        // The selected discriminant is returned through the ABI W0.
                        for (uint64_t at = join; at + 4 <= f.end; at += 4)
                            if (move_w(word(im, at)) && rd(word(im, at)) == 0 &&
                                rm(word(im, at)) == rd(v))
                                return true;
                        return false;
                    }
                } else if (bl(w)) {
                    for (unsigned r = 0; r <= 18; ++r) constants[r].reset();
                } else if (rd(w) < 31) {
                    // Conservative invalidation: never carry a synthesized literal
                    // through a later load/arithmetic definition of the same register.
                    constants[rd(w)].reset();
                }
            }
            return false;
        }

        // Express the flag relative to the mutex, as in the swipe-start store.
        // Some getters save the outer receiver and advance X0 to the mutex.
        std::optional<unsigned> hold_field(const ElfSnapshot &im, Function getter, uint64_t at) {
            const auto load = word(im, at);
            if (!ldr_b(load)) return {};
            const auto base = rn(load);
            if (base == 0) return imm12(load);
            if (base == 31 || at < getter.begin + 28) return {};
            const auto save = word(im, at - 28), add = word(im, at - 24);
            const auto acquire = word(im, at - 20), busy = word(im, at - 16);
            const auto set = word(im, at - 12), store = word(im, at - 8);
            const auto retry = word(im, at - 4);
            if (!move_x(save) || rd(save) != base || rm(save) != 0 ||
                !add_imm(add) || rn(add) != 0 || rd(add) != 0 || imm12(add) >= imm12(load) ||
                (acquire & 0xffffffe0) != 0x085ffc00 || rd(acquire) == base ||
                rd(acquire) == 0 || rd(acquire) == 31 ||
                !cbnz(busy) || rd(busy) != rd(acquire) || !one(set, rd(acquire)) ||
                (store & 0xffe0ffe0) != 0x08007c00 || rd(store) != rd(acquire) ||
                rm(store) == base || rm(store) == 0 || rm(store) == 31 ||
                rm(store) == rd(store) || !cbnz(retry) || rd(retry) != rm(store))
                return {};
            return imm12(load) - imm12(add);
        }

        struct ReadyGuards {
            Function caller{}, getter{};
            uint64_t flag = 0, compare = 0;
            uint32_t value = 0;
            unsigned mode_reg = 0, field = 0, receiver_reg = 0;
        };

        std::optional<ReadyGuards>
        ready_guards(const ElfSnapshot &im, const std::vector<Function> &fs,
                     Function ready, Function mode) {
            std::optional<ReadyGuards> result;
            for (const auto &s: im.headers) {
                if (s.p_type != PT_LOAD || !(s.p_flags & PF_X)) continue;
                const Function range{s.p_vaddr, s.p_vaddr + s.p_filesz};
                const auto code = im.executable_words(range);
                if (!code) continue;
                for (auto call = range.begin; call + 4 <= range.end; call += 4) {
                    const auto w = code->word(call);
                    if (!bl(w) || call_target(w, call) != ready.begin) continue;
                    auto f = owner(fs, call);
                    if (!f || f->end - f->begin > 32768 || call < f->begin + 4) continue;
                    const auto receiver = word(im, call - 4);
                    if (!add_imm(receiver) || rd(receiver) != 0 || rn(receiver) < 19 ||
                        rn(receiver) > 28)
                        continue;
                    const uint64_t join = call + 4;
                    for (uint64_t cmp = f->begin + 12; cmp + 8 < call; cmp += 4) {
                        if (cmp + 12 != call) continue; // CMP; B.EQ; receiver ADD; ready BL only
                        const auto compare = word(im, cmp), eq = word(im, cmp + 4);
                        if (!cmp_immediate(compare) || !eq_branch(eq) ||
                            conditional_target(eq, cmp + 4) != join)
                            continue;
                        const unsigned reg = rn(compare), value = imm12(compare);
                        if (reg > 18 || !intent_ball_value(im, mode, value)) continue;
                        // Exact local data flow of a cached enum: load cache, call getter
                        // on cache miss, store enum+1, compare enum. Registers/fields decoded.
                        if (cmp < f->begin + 40) continue;
                        const uint64_t start = cmp - 36;
                        const auto l = word(im, start), miss = word(im, start + 4);
                        const auto sub = word(im, start + 8), jump = word(im, start + 12);
                        const auto get = word(im, start + 16), byte = word(im, start + 20);
                        const auto add = word(im, start + 24), store = word(im, start + 28);
                        const auto mask = word(im, start + 32);
                        if (!ldr_b(l) || rd(l) != reg || !cbz(miss) || rd(miss) != reg ||
                            conditional_target(miss, start + 4) != start + 16 ||
                            !sub_w(sub) || rd(sub) != reg || rn(sub) != reg || imm12(sub) != 1 ||
                            !branch(jump) || call_target(jump, start + 12) != start + 32 ||
                            !bl(get) || call_target(get, start + 16) != mode.begin ||
                            !and_byte(byte) || rd(byte) != reg || rn(byte) != 0 ||
                            !add_w(add) || rn(add) != reg || imm12(add) != 1 || rd(add) == reg ||
                            rd(add) > 18 ||
                            !str_b(store) || rd(store) != rd(add) || rn(store) != rn(l) ||
                            imm12(store) != imm12(l) ||
                            !and_byte(mask) || rd(mask) != reg || rn(mask) != reg)
                            continue;
                        if (start < f->begin + 16) continue;
                        const uint64_t flag = start - 8;
                        const auto guard = word(im, flag), flag_call = word(im, flag - 4);
                        const auto self = word(im, flag - 8), cache_base = word(im, start - 4);
                        if (!tbnz(guard) || rd(guard) != 0 || test_target(guard, flag) != join ||
                            !bl(flag_call) || !move_x(self) || rd(self) != 0 ||
                            rm(self) < 19 || rm(self) > 28 || !adrp(cache_base) ||
                            rd(cache_base) != rn(l))
                            continue;
                        auto getter = owner(fs, call_target(flag_call, flag - 4));
                        if (!getter || getter->begin != call_target(flag_call, flag - 4) ||
                            getter->end - getter->begin > 512)
                            continue;
                        std::optional<unsigned> field;
                        bool returned = false, captured = false;
                        for (uint64_t at = getter->begin; at + 4 <= getter->end; at += 4) {
                            const auto offset = hold_field(im, *getter, at);
                            if (!offset) continue;
                            const auto v = word(im, at);
                            if (field) {
                                field.reset();
                                break;
                            }
                            field = *offset;
                            if (at + 28 > getter->end) continue;
                            const auto lock = word(im, at + 4), compare_lock = word(im, at + 8);
                            const auto panic = word(im, at + 12), unlock = word(im, at + 16);
                            const auto retry = word(im, at + 20), ret_value = word(im, at + 24);
                            returned = (lock & 0xfffffc00) == 0x085f7c00 && rn(lock) == 0 &&
                                       rd(lock) != rd(v) &&
                                       cmp_one(compare_lock, rd(lock)) &&
                                       (panic & 0xff00001f) == 0x54000001 &&
                                       (unlock & 0xffe0fc1f) == 0x0800fc1f && rn(unlock) == 0 &&
                                       ((unlock >> 16) & 31) != rd(v) && cbnz(retry) &&
                                       rd(retry) == ((unlock >> 16) & 31) &&
                                       conditional_target(retry, at + 20) == at + 4 &&
                                       move_w(ret_value) && rd(ret_value) == 0 &&
                                       rm(ret_value) == rd(v);
                        }
                        for (uint64_t at = f->begin; at < std::min(f->begin + 128, flag); at += 4)
                            captured |= move_x(word(im, at)) && rd(word(im, at)) == rm(self) &&
                                        rm(word(im, at)) == 0;
                        if (!field || !*field || !returned || !captured || result) return {};
                        result = ReadyGuards{*f, *getter, flag, cmp, value, reg, *field, rm(self)};
                    }
                }
            }
            return result;
        }

// Tie the flag getter to the selected hold-mode initializer, not an unrelated
// nearby boolean. The Arc/data displacement and byte field are both decoded.
        struct StartFeedback {
            uint64_t site;
            unsigned flag_register;
        };

        std::optional<StartFeedback>
        initialized_hold_flag(const ElfSnapshot &im, Function start, Function mode,
                              unsigned field) {
            bool uses_mode = false;
            std::optional<StartFeedback> result;
            for (uint64_t pc = start.begin; pc + 4 <= start.end; pc += 4) {
                const auto w = word(im, pc);
                uses_mode |= bl(w) && call_target(w, pc) == mode.begin;
                if (!str_b(w) || rd(w) < 19 || rd(w) > 28 || rn(w) < 19 || rn(w) > 28) continue;
                const uint64_t low = pc > 64 ? std::max(start.begin, pc - 64) : start.begin;
                for (uint64_t at = low; at + 4 < pc; at += 4) {
                    auto add = word(im, at);
                    if (!add_imm(add) || rn(add) != rn(w) || imm12(add) + field != imm12(w))
                        continue;
                    // Require the derived data receiver to be used for the mutex acquire.
                    bool acquired = false, supplied = false;
                    for (uint64_t q = at + 4; q < pc; q += 4)
                        acquired |= (word(im, q) & 0xfffffc00) == 0x085ffc00 &&
                                    rn(word(im, q)) == rd(add);
                    for (uint64_t q = start.begin + 4; q < at; q += 4)
                        supplied |= move_w(word(im, q)) && rd(word(im, q)) == rd(w) &&
                                    rm(word(im, q)) == 0 &&
                                    bl(word(im, q - 4));
                    if (!acquired || !supplied || pc + 28 > start.end) continue;
                    // Observe AFTER the native mutex release. Calling the platform
                    // while this host lock is held would add a reentrancy hazard.
                    auto load = word(im, pc + 4), cmp = word(im, pc + 8);
                    auto panic = word(im, pc + 12), unlock = word(im, pc + 16);
                    auto retry = word(im, pc + 20);
                    const unsigned lock = rd(add), temp = rd(load);
                    if ((load & 0xfffffc00) != 0x085f7c00 || rn(load) != lock ||
                        !cmp_one(cmp, temp) || (panic & 0xff00001f) != 0x54000001 ||
                        conditional_target(panic, pc + 12) < start.begin ||
                        conditional_target(panic, pc + 12) >= start.end ||
                        (unlock & 0xffe0fc1f) != 0x0800fc1f || rn(unlock) != lock ||
                        ((unlock >> 16) & 31) != temp || !cbnz(retry) || rd(retry) != temp ||
                        conditional_target(retry, pc + 20) != pc + 4 || temp == rd(w))
                        continue;
                    if (result) return {};
                    result = StartFeedback{pc + 24, rd(w)};
                }
            }
            return uses_mode ? result : std::nullopt;
        }

        std::optional<uint64_t>
        effect_call(const ElfSnapshot &im, Function f, uint64_t plt, uint64_t context) {
            std::optional<uint64_t> result;
            for (uint64_t pc = f.begin + 12; pc + 4 <= f.end; pc += 4) {
                auto w = word(im, pc);
                if (!bl(w) || call_target(w, pc) != plt) continue;
                auto arg = address(word(im, pc - 12), word(im, pc - 8), pc - 12);
                if (!arg || *arg != context || rd(word(im, pc - 8)) != 0 ||
                    !zero(word(im, pc - 4), 1) || result)
                    return {};
                result = pc;
            }
            return result;
        }

        bool ball_latch(const ElfSnapshot &im, Function f, uint64_t call) {
            if (call + 16 > f.end) return false;
            const auto first = word(im, call + 4), set = word(im, call + 8);
            const bool indexed = move_x(first);
            if (indexed && call + 20 > f.end) return false;
            const auto load = indexed ? word(im, call + 12) : first;
            const auto store = word(im, call + (indexed ? 16 : 12));
            const auto self = indexed ? rm(first) : rn(load);
            if (!str_b(store) || rn(load) != rn(store) || self < 19 || self > 28 ||
                !one(set, rd(store)) || rd(store) == rn(store))
                return false;
            int64_t field = imm12(store);
            if (indexed) {
                // MOV copy,self; MOV Wt,1; LDR Xn,[copy,#delta]!; STRB Wt,[copy,#field].
                if ((load & 0xffe00c00) != 0xf8400c00 || rn(load) != rd(first) ||
                    rn(load) < 19 || rn(load) > 28 || rd(load) == rn(load) ||
                    rd(load) == rd(store))
                    return false;
                field += sign((load >> 12) & 511, 9);
            } else if ((load & 0xffc00000) != 0xf9400000) {
                return false;
            }
            unsigned checks = 0;
            for (uint64_t pc = f.begin; pc + 8 < call; pc += 4) {
                auto l = word(im, pc), b = word(im, pc + 4);
                if (ldr_b(l) && rn(l) == self && imm12(l) == field &&
                    tbnz(b) && rd(b) == rd(l) && test_target(b, pc + 4) < call)
                    ++checks;
            }
            return checks == 1;
        }

        bool
        sidebar_continuation(const ElfSnapshot &im, Function f, uint64_t call, Function animation) {
            // Original haptic return is unused: prepare X0, W1=true, X2, then call the
            // separately log-anchored sidebar animation. No new animation is invoked.
            if (call + 32 > f.end) return false;
            const auto a = word(im, call + 12), b = word(im, call + 16), c = word(im, call + 20);
            if (!add_imm(a) || rd(a) != 0 || rn(a) < 19 || rn(a) > 28 ||
                !one(b, 1) || !move_x(c) || rd(c) != 2)
                return false;
            const auto target = word(im, call + 28);
            return bl(target) && call_target(target, call + 28) == animation.begin;
        }
    } // namespace

    bool resolve_ready_extension(const ElfSnapshot &im, const std::vector<Function> &fs,
                                 Function ready, uint64_t haptic_plt, unsigned release_mode,
                                 BackHapticPlan &out, const char *&error) {
        error = "hold-mode/config and swipe-start anchors";
        auto mode = anchor(im, fs,
                           "read_from_settings: settings entry hidden (capability unsupported), fallback -> Sidebar");
        auto start = anchor(im, fs, " on_swipe_start: down_position_y=");
        if (!mode || !start) return false;
        error = "ready caller/enum/skip convergence";
        auto guards = ready_guards(im, fs, ready, *mode);
        if (!guards || release_mode != guards->value)
            return false;
        error = "hold flag initializer/receiver";
        auto start_feedback = initialized_hold_flag(im, *start, *mode, guards->field);
        if (!start_feedback) return false;
        // The same input owner that supplies ActionMasked must call the log-anchored
        // swipe-start function uniquely. A DOWN by itself never reaches our callback.
        error = "swipe-start input owner";
        auto input = owner(fs, out.sites.action_result);
        unsigned starts = 0;
        if (!input) return false;
        for (uint64_t pc = input->begin; pc + 4 <= input->end; pc += 4)
            if (bl(word(im, pc)) && call_target(word(im, pc), pc) == start->begin) ++starts;
        if (starts != 1) return false;
        // Match the native initialization guard immediately before ready's shared
        // context argument. A supplemental call must obey this same precondition.
        error = "ready platform initialization guard";
        const uint64_t guard_pc = out.sites.ready_return - 32;
        auto guard = address(word(im, guard_pc), word(im, guard_pc + 4), guard_pc);
        auto load = word(im, guard_pc + 8), branch_word = word(im, guard_pc + 12);
        if (!guard || *guard % 4 || !im.contains(*guard, 4) ||
            (load & 0xfffffc00) != 0x88dffc00 || rn(load) != rd(word(im, guard_pc + 4)) ||
            !cbnz(branch_word) || rd(branch_word) != rd(load) ||
            conditional_target(branch_word, guard_pc + 12) < ready.begin ||
            conditional_target(branch_word, guard_pc + 12) >= ready.end)
            return false;
        out.sites.start_site = start_feedback->site;
        out.sites.start_word = word(im, start_feedback->site);
        out.sites.start_flag_register = uint8_t(start_feedback->flag_register);
        out.sites.haptic_guard = *guard;
        error = "feature threshold anchors";
        auto ball = anchor(im, fs, " on_ball_ready_exit: starting haptic + exit anim");
        auto sidebar = anchor(im, fs, "draw_abstract_sidebar_icon, icon_scale: ");
        auto animation = anchor(im, fs, "run_abstract_sidebar_anim_target, is_show sidebar ");
        if (!ball || !sidebar || !animation || ball->begin == sidebar->begin) return false;
        error = "feature threshold calls/latch/continuation";
        auto ball_call = effect_call(im, *ball, haptic_plt, out.sites.argument);
        auto sidebar_call = effect_call(im, *sidebar, haptic_plt, out.sites.argument);
        if (!ball_call || !sidebar_call || !ball_latch(im, *ball, *ball_call) ||
            !sidebar_continuation(im, *sidebar, *sidebar_call, *animation))
            return false;
        out.sites.ready_flag_site = guards->flag;
        out.sites.ready_mode_site = guards->compare;
        out.sites.ready_flag_word = word(im, guards->flag);
        out.sites.ready_mode_word = word(im, guards->compare);
        out.sites.ready_flag_register = uint8_t(rd(out.sites.ready_flag_word));
        out.sites.ready_mode_register = uint8_t(guards->mode_reg);
        out.sites.ready_mode_value = guards->value;
        out.sites.ball_return = *ball_call + 4;
        out.sites.sidebar_return = *sidebar_call + 4;
        for (const auto f: {guards->caller, guards->getter, *mode, *start, *ball, *sidebar,
                            *animation})
            capture(im, f, out);
        return true;
    }
} // namespace mihelper::detail
