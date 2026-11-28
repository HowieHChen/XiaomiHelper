#pragma once

#include <cstdint>
#include <optional>

namespace mihelper::resolve::a64 {
    inline unsigned rd(uint32_t w) { return w & 31; }

    inline unsigned rn(uint32_t w) { return (w >> 5) & 31; }

    inline unsigned rm(uint32_t w) { return (w >> 16) & 31; }

    inline int64_t sign(uint64_t v, unsigned bits) {
        return int64_t((v ^ (uint64_t(1) << (bits - 1))) - (uint64_t(1) << (bits - 1)));
    }

    inline bool adrp(uint32_t w) { return (w & 0x9f000000) == 0x90000000; }

    inline uint64_t page(uint32_t w, uint64_t pc) {
        return uint64_t(int64_t(pc & ~4095ULL) + sign(((w >> 5) & 0x7ffff) * 4 | ((w >> 29) & 3),
                                                      21) * 4096);
    }

    inline bool add_imm(uint32_t w) { return (w & 0xffc00000) == 0x91000000; }

    inline unsigned imm12(uint32_t w) { return (w >> 10) & 4095; }

    inline std::optional<uint64_t> address(uint32_t a, uint32_t b, uint64_t pc) {
        if (!adrp(a) || !add_imm(b) || rd(a) != rn(b)) return {};
        return page(a, pc) + imm12(b);
    }

    inline bool bl(uint32_t w) { return (w & 0xfc000000) == 0x94000000; }

    inline uint64_t call_target(uint32_t w, uint64_t pc) {
        return uint64_t(int64_t(pc) + sign(w & 0x3ffffff, 26) * 4);
    }

    inline bool tbz(uint32_t w) { return (w & 0xfff80000) == 0x36000000; }

    inline bool tbnz(uint32_t w) { return (w & 0xfff80000) == 0x37000000; }

    inline uint64_t test_target(uint32_t w, uint64_t pc) {
        return uint64_t(int64_t(pc) + sign((w >> 5) & 0x3fff, 14) * 4);
    }

    inline bool cbz(uint32_t w) { return (w & 0xff000000) == 0x34000000; }

    inline bool cbnz(uint32_t w) { return (w & 0xff000000) == 0x35000000; }

    inline uint64_t conditional_target(uint32_t w, uint64_t pc) {
        return uint64_t(int64_t(pc) + sign((w >> 5) & 0x7ffff, 19) * 4);
    }

    inline bool move_x(uint32_t w) { return (w & 0xffe0ffe0) == 0xaa0003e0; }

    inline bool move_w(uint32_t w) { return (w & 0xffe0ffe0) == 0x2a0003e0; }

    inline bool one(uint32_t w, unsigned reg) { return w == (0x52800020 | reg); }

    inline bool zero(uint32_t w, unsigned reg) {
        return w == (0x2a1f03e0 | reg) || w == (0x52800000 | reg);
    }

    inline bool cmp_one(uint32_t w, unsigned reg) { return w == (0x7100041f | (reg << 5)); }

    inline bool ldr_w(uint32_t w) { return (w & 0xffc00000) == 0xb9400000; }

    inline bool ldr_b(uint32_t w) { return (w & 0xffc00000) == 0x39400000; }

    inline bool str_b(uint32_t w) { return (w & 0xffc00000) == 0x39000000; }
}
