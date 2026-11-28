#pragma once

#include "core/resolve/elf_snapshot.h"
#include "core/resolve/arm64.h"
#include <algorithm>
#include <bit>
#include <span>

namespace mihelper::dart {
// Candidate entries are evidence, not identities. Each consumer must prove a
// unique code shape and its owning call/data graph. Section names are unused.
    class AotCode {
    public:
        explicit AotCode(const resolve::ElfSnapshot &image) : image_(image) {}

        static uint32_t mask(uint32_t w) {
            if ((w & 0xfc000000) == 0x94000000) return 0xfc000000;
            if ((w & 0x3b200c00) == 0x38000000) return 0xffe00fff;
            if ((w & 0x3b000000) == 0x39000000) return 0xffc003ff;
            if ((w & 0xffc003ff) == 0xd10001ef) return 0xffc003ff;
            if ((w & 0xffc003e0) == 0x91400360) return 0xffc003ff;
            if ((w & 0xff800000) == 0xd2800000 || (w & 0xff800000) == 0xf2800000)
                return 0xffe0001f;
            return 0xffffffff;
        }

        [[nodiscard]] std::optional<resolve::Function> unique(std::span<const uint32_t> shape,
                                                size_t operand_index = SIZE_MAX,
                                                uint32_t operand_mask = UINT32_MAX) const {
            if (shape.empty()) return {};
            std::optional<resolve::Function> result;
            const bool framed = shape.size() > 2 && shape[0] == 0xa9bf79fd && shape[1] == 0xaa0f03fd;
            std::vector<uint32_t> masks(shape.size());
            for (size_t i = 0; i < shape.size(); ++i)
                masks[i] = i == operand_index ? operand_mask : mask(shape[i]);
            // When both prologue words must match exactly, every valid
            // candidate already appears in the prologue index.
            const auto &candidates = framed && masks[0] == UINT32_MAX && masks[1] == UINT32_MAX
                ? prologues() : entries();
            for (const auto &p: image_.headers) {
                if (p.p_type != PT_LOAD || (p.p_flags & (PF_R | PF_X)) != (PF_R | PF_X) ||
                    p.p_filesz < shape.size_bytes())
                    continue;
                const resolve::Function range{(p.p_vaddr + 3) & ~uint64_t(3),
                                               p.p_vaddr + p.p_filesz};
                const auto code = image_.executable_words(range);
                if (!code) continue;
                // Validate the segment once and restrict candidates to windows
                // wholly inside it before performing any raw instruction reads.
                const auto last = range.end - shape.size_bytes();
                for (auto entry = std::lower_bound(candidates.begin(), candidates.end(), range.begin);
                     entry != candidates.end() && *entry <= last; ++entry) {
                    const auto pc = *entry;
                    bool same = true;
                    const auto frame_size = framed ? int32_t((code->word(pc + 8) >> 10) & 4095) : 0;
                    for (size_t i = 0; i < shape.size(); ++i) {
                        const auto w = code->word(pc + i * 4);
                        const auto bits = masks[i];
                        const auto expected = i == operand_index ? shape[i] & bits : shape[i];
                        if ((w & bits) != expected) {
                            same = false;
                            break;
                        }
                        if ((w & 0x3b200c00) == 0x38000000 && resolve::a64::rn(w) == 29) {
                            const auto off = int32_t(resolve::a64::sign((w >> 12) & 511, 9));
                            if (!framed || off >= 0 || off < -frame_size || (off & 7)) {
                                same = false;
                                break;
                            }
                        }
                    }
                    if (!same) continue;
                    if (result) return {};
                    result = resolve::Function{pc, pc + shape.size_bytes()};
                }
            }
            return result;
        }

        [[nodiscard]] uint32_t word(uint64_t pc) const { return image_.word(pc).value_or(0); }

        [[nodiscard]] std::optional<resolve::Function> framed_function(uint64_t entry) const {
            const auto &index = entries();
            const auto n = std::upper_bound(index.begin(), index.end(), entry);
            if (n == index.end() || *n - entry < 12 || *n - entry > 4096 ||
                !image_.contains(entry, *n - entry, PF_R | PF_X) ||
                word(entry) != 0xa9bf79fd || word(entry + 4) != 0xaa0f03fd ||
                (word(entry + 8) & 0xffc003ff) != 0xd10001ef)
                return {};
            return resolve::Function{entry, *n};
        }

        [[nodiscard]] std::vector<resolve::Function> callees(resolve::Function caller) const {
            std::vector<resolve::Function> result;
            for (auto pc = caller.begin; pc < caller.end; pc += 4) {
                const auto w = word(pc);
                if (!resolve::a64::bl(w)) continue;
                const auto target = resolve::a64::call_target(w, pc);
                if (std::any_of(result.begin(), result.end(),
                                [target](auto f) { return f.begin == target; }))
                    continue;
                if (const auto f = framed_function(target)) result.push_back(*f);
            }
            return result;
        }

        [[nodiscard]] std::vector<uint64_t> calls(resolve::Function f, uint64_t target) const {
            std::vector<uint64_t> result;
            const auto code = image_.executable_words(f);
            for (auto pc = f.begin; pc < f.end; pc += 4) {
                const auto w = code && f.end - pc >= 4 ? code->word(pc) : word(pc);
                if (resolve::a64::bl(w) && resolve::a64::call_target(w, pc) == target)
                    result.push_back(pc);
            }
            return result;
        }

    private:
        const std::vector<uint64_t> &prologues() const {
            if (prologues_) return *prologues_;
            auto &index = prologues_.emplace();
            for (const auto &p: image_.headers) {
                if (p.p_type != PT_LOAD || !(p.p_flags & PF_X)) continue;
                const resolve::Function range{(p.p_vaddr + 3) & ~uint64_t(3),
                                               p.p_vaddr + p.p_filesz};
                const auto code = image_.executable_words(range);
                if (!code) continue;
                for (auto pc = range.begin; pc + 8 <= range.end; pc += 4)
                    if (code->word(pc) == 0xa9bf79fd && code->word(pc + 4) == 0xaa0f03fd)
                        index.push_back(pc);
            }
            std::sort(index.begin(), index.end());
            index.erase(std::unique(index.begin(), index.end()), index.end());
            return index;
        }

        const std::vector<uint64_t> &entries() const {
            if (entries_) return *entries_;
            auto &index = entries_.emplace();
            const auto &framed = prologues();
            index.reserve(framed.size());
            // Enumerating the marked addresses also puts the union in order.
            constexpr size_t addresses_per_word = 64;
            constexpr size_t bytes_per_word = addresses_per_word * 4;
            std::vector<uint64_t> seen((image_.bytes.size() + bytes_per_word - 1) / bytes_per_word);
            const auto mark = [&](uint64_t pc) {
                seen[pc / bytes_per_word] |= uint64_t(1) << (pc / 4 % addresses_per_word);
            };
            for (const auto pc: framed) mark(pc);
            for (const auto &p: image_.headers) {
                if (p.p_type != PT_LOAD || !(p.p_flags & PF_X)) continue;
                const resolve::Function range{(p.p_vaddr + 3) & ~uint64_t(3),
                                               p.p_vaddr + p.p_filesz};
                const auto code = image_.executable_words(range);
                if (!code) continue;
                for (auto pc = range.begin; pc + 8 <= range.end; pc += 4) {
                    const auto w = code->word(pc);
                    if (!resolve::a64::bl(w)) continue;
                    const auto target = resolve::a64::call_target(w, pc);
                    if (target < image_.bytes.size()) mark(target);
                }
            }
            for (size_t i = 0; i < seen.size(); ++i) {
                for (auto bits = seen[i]; bits; bits &= bits - 1) {
                    const uint64_t pc = i * bytes_per_word + std::countr_zero(bits) * 4;
                    if (image_.contains(pc, 4, PF_R | PF_X)) index.push_back(pc);
                }
            }
            return index;
        }

        const resolve::ElfSnapshot &image_;
        mutable std::optional<std::vector<uint64_t>> prologues_, entries_;
    };

    inline int32_t displacement(uint32_t w) {
        return int32_t(resolve::a64::sign((w >> 12) & 511, 9));
    }

    inline bool memory(uint32_t w, uint32_t opcode, unsigned base, unsigned value) {
        return (w & 0xffe00fff) == (opcode | base << 5 | value);
    }

    inline bool slot(int32_t v) { return v < 0 && v >= -4096 && !(v & 7); }

    inline bool field(int32_t v) { return v > 0 && v < 4096 && ((v + 1) & 3) == 0; }
}
