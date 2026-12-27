#pragma once

#include "core/resolve/elf_snapshot.h"
#include "core/resolve/arm64.h"
#include <algorithm>

namespace mihelper::back {
    using namespace resolve;
    using namespace resolve::a64;
    inline uint32_t word(const ElfSnapshot &image, uint64_t at) {
        return image.word(at).value_or(0);
    }
    inline const Function *owner(const std::vector<Function> &functions, uint64_t pc) {
        auto it = std::upper_bound(functions.begin(), functions.end(), pc,
                                   [](uint64_t value, const Function &f) { return value < f.begin; });
        if (it == functions.begin())
            return nullptr;
        --it;
        return pc < it->end ? &*it : nullptr;
    }
    struct Anchor {
        Function function{};
        uint64_t reference = 0;
    };
    inline std::optional<Anchor> anchor(const ElfSnapshot &image, const std::vector<Function> &functions,
                                        std::string_view text) {
        const auto literal = image.unique_literal(text);
        if (!literal)
            return {};
        std::optional<Anchor> result;
        for (const auto &segment : image.headers) {
            if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X))
                continue;
            const Function range{segment.p_vaddr, segment.p_vaddr + segment.p_filesz};
            const auto code = image.executable_words(range);
            if (!code)
                continue;
            for (auto at = range.begin; at + 8 <= range.end; at += 4) {
                const auto a = code->word(at);
                if (!adrp(a))
                    continue;
                const auto b = code->word(at + 4);
                if (rd(b) != 0)
                    continue; // Rust logger's format argument, not arbitrary data
                const auto target = address(a, b, at);
                if (!target || *target > *literal || *literal - *target > 4)
                    continue;
                const auto *function = owner(functions, at);
                if (!function || at + 8 > function->end || result)
                    return {};
                result = Anchor{*function, at + 4};
            }
        }
        return result;
    }
    inline std::optional<uint64_t> plt(const ElfSnapshot &image, uint64_t slot) {
        std::optional<uint64_t> result;
        for (const auto &segment : image.headers) {
            if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X))
                continue;
            const Function range{segment.p_vaddr, segment.p_vaddr + segment.p_filesz};
            const auto code = image.executable_words(range);
            if (!code)
                continue;
            for (auto at = range.begin; at + 16 <= range.end; at += 4) {
                const auto a = code->word(at);
                if (!adrp(a) || rd(a) != 16)
                    continue;
                const auto b = code->word(at + 4);
                // Standard AArch64 ELF PLT stub; this is an ABI contract, not a ROM offset.
                if ((b & 0xffc003ff) != 0xf9400211 || page(a, at) + imm12(b) * 8 != slot)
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
} // namespace mihelper::back
