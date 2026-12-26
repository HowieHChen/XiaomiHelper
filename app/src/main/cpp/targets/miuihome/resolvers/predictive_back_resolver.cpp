#include "predictive_back_resolver.h"
#include "core/resolve/arm64.h"
#include <algorithm>
#include <cstring>
#include <span>

namespace mihelper {
    namespace {
        using namespace resolve;
        using namespace resolve::a64;

        uint32_t word(const ElfSnapshot &image, uint64_t pc) { return image.word(pc).value_or(0); }

        enum EventImport {
            Make, Send, Drop, RawX, RawY, MetricsBase
        };
        constexpr const char *import_names[]{
                "BackMotionEvent_new", "IOnBackInvokedCallback_on_back_progress",
                "BackMotionEvent_drop",
                "input_MotionEvent_getRawX", "input_MotionEvent_getRawY",
                "Runtime_get_context", "context_get_configuration", "DisplayMetrics_get_metrics",
                "DisplayMetrics_get_width_pixels", "DisplayMetrics_get_density",
                "DisplayMetrics_drop",
                "Configuration_drop",
        };
        static_assert(std::size(import_names) == MetricsBase + size_t(HomeMetricsPlan::Count));

        struct Import {
            std::optional<uint64_t> slot, target;
            bool ambiguous = false;
        };

        auto find_imports(const ElfSnapshot &image) {
            std::array<Import, std::size(import_names)> result{};
            for (size_t i = 0; i < result.size(); ++i)
                result[i].slot = image.import_slot(import_names[i]);
            for (const auto &segment: image.headers) {
                constexpr auto executable = PF_R | PF_X;
                if (segment.p_type != PT_LOAD || (segment.p_flags & executable) != executable ||
                    segment.p_vaddr % 4 ||
                    !image.contains(segment.p_vaddr, segment.p_filesz, executable))
                    continue;
                // All four words are inside this validated executable range.
                // Decode stubs once and join them to the requested GOT slots.
                const auto *code = image.bytes.data() + segment.p_vaddr;
                const auto read = [code](uint64_t offset) {
                    uint32_t w;
                    std::memcpy(&w, code + offset, sizeof(w));
                    return w;
                };
                for (uint64_t offset = 0; offset + 16 <= segment.p_filesz; offset += 4) {
                    const auto a = read(offset);
                    if (!adrp(a) || rd(a) != 16) continue;
                    const auto b = read(offset + 4);
                    if ((b & 0xffc003ff) != 0xf9400211) continue;
                    const auto c = read(offset + 8);
                    if ((c & 0xffc003ff) != 0x91000210 || imm12(c) != imm12(b) * 8 ||
                        read(offset + 12) != 0xd61f0220)
                        continue;
                    const auto pc = segment.p_vaddr + offset;
                    const auto slot = page(a, pc) + imm12(b) * 8;
                    for (auto &entry: result) {
                        if (entry.slot != slot) continue;
                        if (entry.target) entry.ambiguous = true;
                        entry.target = pc;
                    }
                }
            }
            for (auto &entry: result)
                if (entry.ambiguous) entry.target.reset();
            return result;
        }

        std::vector<uint64_t> calls(const ElfSnapshot &image, Function f, uint64_t to) {
            std::vector<uint64_t> result;
            for (auto pc = f.begin; pc < f.end; pc += 4)
                if (bl(word(image, pc)) && call_target(word(image, pc), pc) == to)
                    result.push_back(pc);
            return result;
        }

        bool fmov_s(uint32_t w) { return (w & 0xfffffc00) == 0x1e204000; }

        bool binary_s(uint32_t w, uint32_t opcode, unsigned out, unsigned a, unsigned b) {
            return (w & 0xffe0fc00) == opcode && rd(w) == out && rn(w) == a && rm(w) == b;
        }

        bool
        literal_100(const ElfSnapshot &image, Function owner, uint64_t divide, unsigned divisor) {
            for (auto pc = std::max(owner.begin + 4, divide > 64 ? divide - 64 : 0);
                 pc < divide; pc += 4) {
                const auto move = word(image, pc), constant = word(image, pc - 4);
                if ((move & 0xfffffc00) != 0x1e270000 || rd(move) != divisor ||
                    (constant & 0xff800000) != 0x52800000 || rd(constant) != rn(move))
                    continue;
                const auto shift = (constant >> 21) & 3;
                if (shift > 1 || (((constant >> 5) & 65535) << (shift * 16)) != 0x42c80000)
                    continue;
                bool valid = true;
                for (auto at = pc + 4; at < divide; at += 4) {
                    const auto w = word(image, at);
                    // No calls or unproven FP/SIMD writes between the literal and divide.
                    if (bl(w) || ((w & 0x1e000000) == 0x1e000000 &&
                                  ((w & 0xffe0fc00) != 0x7ea0d400 || rd(w) == divisor)))
                        valid = false;
                }
                if (valid) return true;
            }
            return false;
        }

        // In the outlined path the caller passes start X, raw X and raw Y in
        // S0..S2. Only admit a single caller so the hook cannot affect other inputs.
        std::optional<Function> progress_caller(const ElfSnapshot &image,
                                                const std::vector<Function> &functions,
                                                Function helper, uint64_t raw_x, uint64_t raw_y) {
            std::optional<Function> result;
            for (const auto f: functions) {
                const auto code = image.executable_words(f);
                if (!code || f.end % 4) return {};
                for (auto pc = f.begin; pc < f.end; pc += 4) {
                    const auto w = code->word(pc);
                    if ((w & 0x7c000000) != 0x14000000 || call_target(w, pc) != helper.begin)
                        continue;
                    if (result || !bl(w) || pc < f.begin + 20) return {};
                    const auto xs = calls(image, f, raw_x), ys = calls(image, f, raw_y);
                    if (xs.size() != 1 || ys.size() != 1 || xs[0] + 12 >= ys[0] ||
                        ys[0] + 12 >= pc - 20)
                        return {};
                    const auto from_raw = [&](uint64_t call, uint32_t arg, unsigned dest) {
                        if (!fmov_s(arg) || rd(arg) != dest || rn(arg) < 8 || rn(arg) > 15)
                            return false;
                        for (auto at = call + 4; at <= call + 12; at += 4) {
                            const auto save = code->word(at);
                            if (fmov_s(save) && rn(save) == 0 && rd(save) == rn(arg)) return true;
                        }
                        return false;
                    };
                    const auto x = code->word(pc - 16), y = code->word(pc - 12);
                    if ((code->word(pc - 20) & 0xffc0001f) != 0xbd400000 || // LDR S0
                        !from_raw(xs[0], x, 1) || !from_raw(ys[0], y, 2) || rn(x) == rn(y) ||
                        (code->word(pc - 8) & 0xffc0001f) != 0xf9400000 ||
                        !move_w(code->word(pc - 4)) || rd(code->word(pc - 4)) != 1)
                        return {};
                    result = f;
                }
            }
            return result;
        }

        bool outlined_progress(const ElfSnapshot &image, Function owner, uint64_t event) {
            // Preserve Y in S3 before S2 becomes the divisor. After FDIV the
            // host reuses S2 for min(distance / 100, 1) and restores X,Y to S0,S1.
            constexpr uint32_t sequence[]{
                    0x7ea0d420, 0x52a85908, 0x1e204043, 0x1e270102, // FABD; 100.f; save Y; FMOV
                    0xaa0003f4, 0x2a1f03e0, 0xaa1f03e2, 0x52800143, // integer arguments
                    0x1e221800, 0x1e2e1002, 0x1e222000, 0x1e20cc42, // FDIV; 1.f; FCMP; FCSEL
                    0x1e204020, 0x1e204061,                         // FMOV S0,S1; FMOV S1,S3
            };
            if (event < owner.begin + sizeof(sequence)) return false;
            auto pc = event - sizeof(sequence);
            for (const auto expected: sequence) {
                if (word(image, pc) != expected) return false;
                pc += 4;
            }
            return true;
        }

        bool metrics_plan(const ElfSnapshot &image, const std::vector<Function> &functions,
                          std::span<const Import, HomeMetricsPlan::Count> imports,
                          PredictiveBackPlan &out) {
            std::array<uint64_t, HomeMetricsPlan::Count> targets{};
            for (size_t i = 0; i < targets.size(); ++i) {
                const auto &entry = imports[i];
                const auto slot = entry.slot, target = entry.target;
                if (!slot || !target) return false;
                out.metrics.slots[i] = *slot;
                targets[i] = *target;
                out.checks.push_back({*target, *target + 16});
            }
            bool found = false;
            for (const auto f: functions) {
                if (f.end - f.begin > 256) continue;
                const auto contexts = calls(image, f, targets[HomeMetricsPlan::Context]);
                if (contexts.size() != 1) continue;
                const auto context = contexts[0];
                // Exact API sequence establishes ownership and native return ABIs.
                if (!bl(word(image, context + 4)) ||
                    call_target(word(image, context + 4), context + 4) !=
                    targets[HomeMetricsPlan::Configuration] ||
                    calls(image, f, targets[HomeMetricsPlan::Metrics]).size() != 1 ||
                    calls(image, f, targets[HomeMetricsPlan::Density]).size() != 1 ||
                    calls(image, f, targets[HomeMetricsPlan::DropMetrics]).size() != 1 ||
                    calls(image, f, targets[HomeMetricsPlan::DropConfiguration]).size() != 1)
                    continue;
                const auto load = word(image, context - 4);
                if ((load & 0xffc0001f) != 0xf9400000) continue; // LDR X0,[page,#slot]
                std::optional<uint64_t> runtime, guard;
                for (auto pc = std::max(f.begin, context > 48 ? context - 48 : 0);
                     pc + 4 < context; pc += 4) {
                    const auto a = word(image, pc), b = word(image, pc + 4);
                    if (adrp(a) && rd(a) == rn(load) && pc >= context - 16)
                        runtime = page(a, pc) + uint64_t(imm12(load)) * 8;
                    const auto address_value = address(a, b, pc);
                    if (address_value && (word(image, pc + 8) & 0xfffffc00) == 0x88dffc00 &&
                        rn(word(image, pc + 8)) == rd(b) && cbnz(word(image, pc + 12)) &&
                        rd(word(image, pc + 12)) == rd(word(image, pc + 8)))
                        guard = *address_value;
                }
                if (!runtime || !guard || !image.contains(*runtime, 8) ||
                    !image.contains(*guard, 4))
                    continue;
                if (found &&
                    (out.metrics.runtime_slot != *runtime || out.metrics.ready_guard != *guard))
                    return false;
                if (!found) out.checks.push_back(f);
                found = true;
                out.metrics.runtime_slot = *runtime;
                out.metrics.ready_guard = *guard;
            }
            // Width's W0 ABI is additionally witnessed by its callers, not a guessed float return.
            bool width_abi = false;
            for (const auto f: functions)
                for (const auto pc: calls(image, f, targets[HomeMetricsPlan::Width])) {
                    const auto next = word(image, pc + 4);
                    if ((next & 0xffe0ffe0) == 0x2a0003e0 && rd(next) >= 19 && rd(next) <= 28) {
                        width_abi = true;
                        out.checks.push_back({pc, pc + 8});
                        break;
                    }
                }
            return found && width_abi;
        }
    }

    bool resolve_predictive_back(const resolve::ElfSnapshot &image, PredictiveBackPlan &out,
                                 const char *&reason) {
        out = {};
        reason = "predictive imports/PLT missing or ambiguous";
        const auto imports = find_imports(image);
        const auto make = imports[Make].target, send = imports[Send].target,
                drop = imports[Drop].target, raw_x = imports[RawX].target,
                raw_y = imports[RawY].target;
        if (!make || !send || !drop || !raw_x || !raw_y) return false;
        std::vector<Function> functions;
        reason = "predictive unwind unavailable";
        if (!image.functions(functions)) return false;
        reason = "predictive event owner/linear progress chain missing or ambiguous";
        bool found = false;
        for (const auto owner: functions) {
            const auto sends = calls(image, owner, *send);
            if (sends.empty()) continue;
            const auto makes = calls(image, owner, *make), xs = calls(image, owner, *raw_x);
            if (sends.size() != 1 || makes.size() != 1 || calls(image, owner, *drop).empty())
                continue;
            const auto event = makes[0], dispatch = sends[0];
            if (dispatch <= event || dispatch - event > 128) continue;
            // The event produced in X0 must be the one forwarded as callback X1.
            unsigned event_register = 32;
            for (auto pc = event + 4; pc < event + 16; pc += 4) {
                const auto w = word(image, pc);
                if (move_x(w) && rm(w) == 0 && rd(w) >= 19 && rd(w) <= 28) event_register = rd(w);
            }
            if (event_register == 32) continue;
            bool forwarded = false;
            for (auto pc = dispatch - 16; pc < dispatch; pc += 4)
                forwarded |= move_x(word(image, pc)) && rd(word(image, pc)) == 1 &&
                             rm(word(image, pc)) == event_register;
            if (!forwarded) continue;
            const auto record = [&](uint64_t pc) {
                found = true;
                out.divide = pc;
                out.word = word(image, pc);
                out.denominator_register = rm(out.word);
                out.distance_register = rn(out.word);
                out.checks = {owner, {*make, *make + 16}, {*send, *send + 16}, {*drop, *drop + 16},
                              {*raw_x, *raw_x + 16}, {*raw_y, *raw_y + 16}};
            };
            if (xs.empty() && outlined_progress(image, owner, event)) {
                const auto caller = progress_caller(image, functions, owner, *raw_x, *raw_y);
                if (!caller) continue;
                if (found) return false;
                record(event - 24);
                out.checks.push_back(*caller);
                continue;
            }
            if (xs.size() != 1 || calls(image, owner, *raw_y).empty()) continue;
            unsigned current_x = 32;
            for (auto pc = xs[0] + 4; pc < xs[0] + 16; pc += 4) {
                const auto w = word(image, pc);
                if (fmov_s(w) && rn(w) == 0 && rd(w) >= 8 && rd(w) <= 15) current_x = rd(w);
            }
            if (current_x == 32) continue;
            for (auto pc = std::max(owner.begin, event > 256 ? event - 256 : 0);
                 pc + 20 < event; pc += 4) {
                const auto divide = word(image, pc);
                if ((divide & 0xffe0fc00) != 0x1e201800 || rd(divide) != rn(divide) ||
                    rn(divide) == rm(divide))
                    continue;
                const unsigned value = rd(divide), divisor = rm(divide);
                const auto zero = word(image, pc + 4), maximum = word(image, pc + 8),
                        one = word(image, pc + 12), minimum = word(image, pc + 16);
                const unsigned temp = rd(zero), progress = rd(minimum);
                if (progress < 8 || progress > 15 || (zero & 0xffffffe0) != 0x2f00e400 ||
                    !binary_s(maximum, 0x1e206800, value, value, temp) ||
                    one != (0x1e2e1000 | temp) ||
                    !binary_s(minimum, 0x1e207800, progress, value, temp) ||
                    !literal_100(image, owner, pc, divisor))
                    continue;
                bool distance = false, argument = false;
                for (auto at = pc > owner.begin + 32 ? pc - 32 : owner.begin; at < pc; at += 4) {
                    const auto w = word(image, at);
                    distance |=
                            (w & 0xffe0fc00) == 0x7ea0d400 && rd(w) == value && rn(w) == current_x;
                }
                for (auto at = event - 24; at < event; at += 4)
                    argument |= fmov_s(word(image, at)) && rd(word(image, at)) == 2 &&
                                rn(word(image, at)) == progress;
                if (!distance || !argument) continue;
                if (found) return false;
                record(pc);
            }
        }
        if (found) {
            reason = "predictive host DisplayMetrics API/root missing or ambiguous";
            if (!metrics_plan(image, functions, std::span(imports).subspan<MetricsBase>(), out))
                return false;
            reason = nullptr;
        }
        return found;
    }
}
