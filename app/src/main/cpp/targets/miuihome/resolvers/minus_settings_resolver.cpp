#include "minus_settings_resolver.h"
#include "core/resolve/arm64.h"
#include <algorithm>
#include <span>

namespace mihelper {
    namespace {
        using resolve::a64::call_target;

        struct Instruction {
            uint32_t value, mask;
        };

        struct Shape {
            std::span<const Instruction> words;
            unsigned site;
        };

        // Match instruction roles and registers. Immediates carrying build-specific
        // field, pool, stack and branch offsets are decoded from the selected image.
        constexpr uint32_t immediate = 0xffc003ff;
        constexpr uint32_t unscaled = 0xffe00fff;
        constexpr uint32_t branch = 0xfc000000;
        constexpr uint32_t testBit = 0xfff8001f;
        constexpr uint32_t conditional = 0xff00001f;
        constexpr uint32_t exact = 0xffffffff;

        // DeviceTypeManager region guard around the call that prepares the settings state.
        constexpr Instruction settingsEntry[] = {
                {0xf84003a1, unscaled},
                {0x94000000, branch},
                {0xf84003a0, unscaled},
                {0xb8400001, unscaled},
                {0x8b1c8021, exact},
                {0x37200001, testBit},
                {0xf84003a1, unscaled},
                {0x94000000, branch},
                {0xaa0003e1, exact},
                {0xf80003a1, unscaled},
                {0x94000000, branch},
                {0xf9400340, immediate},
        };
        // Read of the capability followed by saving canSwitch and onlyGoogle separately.
        constexpr Instruction settingsCanSwitch[] = {
                {0x6b16001f, exact},
                {0x54000000, conditional},
                {0xf9400342, immediate},
                {0xf9400042, immediate},
                {0xf80003a2, unscaled},
                {0xf9400341, immediate},
                {0xf9400021, immediate},
                {0xf80003a1, unscaled},
                {0xf9400343, immediate},
                {0xf9400063, immediate},
                {0x6b16007f, exact},
                {0x54000001, conditional},
        };
        // The corresponding capability read that selects the setting row’s label.
        constexpr Instruction titleCanSwitch[] = {
                {0xaa0003e5, exact},
                {0xf84003a0, unscaled},
                {0xf80003a5, unscaled},
                {0x37200000, testBit},
                {0xf84003a2, unscaled},
                {0xb8400041, unscaled},
                {0x8b1c8021, exact},
                {0x94000000, branch},
                {0x14000000, branch},
                {0xf84003a2, unscaled},
        };
        // Callback branches on useExternal before constructing the external intent.
        constexpr Instruction localClick[] = {
                {0xb8400001, unscaled},
                {0x8b1c8021, exact},
                {0xb8400020, unscaled},
                {0x8b1c8000, exact},
                {0xb8400002, unscaled},
                {0x8b1c8042, exact},
                {0x37200002, testBit},
                {0x94000000, branch},
                {0x6b16001f, exact},
                {0x54000000, conditional},
                {0xaa0003e1, exact},
                {0x94000000, branch},
                {0xaa0003e1, exact},
                {0x94000000, branch},
        };
        // The region wrapper can return false directly or call the Rust bridge.
        constexpr Instruction googleQuery[] = {
                {0x36200000, testBit},
                {0x910002c0, immediate},
                {0xaa1d03ef, exact},
                {0xa8c179fd, exact},
                {0xd65f03c0, exact},
                {0x94000000, branch},
                {0xaa1d03ef, exact},
                {0xa8c179fd, exact},
                {0xd65f03c0, exact},
        };
        // initControllers calls the region wrapper before logging the result.
        constexpr Instruction startControllers[] = {
                {0xf9400063, immediate},
                {0xf80003a0, unscaled},
                {0xf9400364, immediate},
                {0x94000000, branch},
                {0x94000000, branch},
                {0xf80003a0, unscaled},
                {0xf9400340, immediate},
                {0xf9400000, immediate},
                {0xf9400370, immediate},
                {0x6b10001f, exact},
        };
        // Region branch immediately after logging the initial Google selection.
        constexpr Instruction dualControllers[] = {
                {0xf84003a1, unscaled},
                {0xaa0003e3, exact},
                {0x91400362, immediate},
                {0xf9400042, immediate},
                {0xf9400364, immediate},
                {0x94000000, branch},
                {0xf84003a0, unscaled},
                {0x37200000, testBit},
                {0xf84003a1, unscaled},
                {0xf84003a2, unscaled},
                {0x94000000, branch},
                {0xaa0003e1, exact},
                {0xf80003a0, unscaled},
                {0x94000000, branch},
        };
        // All four dual-controller fields are populated before the initial provider branch.
        constexpr Instruction controllersReady[] = {
                {0xf84003a1, unscaled},
                {0xb8000020, unscaled},
                {0x38400030, unscaled},
                {0x38400011, unscaled},
                {0x8a500a30, exact},
                {0xea5c821f, exact},
                {0x54000000, conditional},
                {0x94000000, branch},
                {0xf84003a2, unscaled},
                {0x37200002, testBit},
                {0xb8400020, unscaled},
                {0x8b1c8000, exact},
                {0xf80003a0, unscaled},
                {0x6b16001f, exact},
                {0x54000000, conditional},
                {0x94000000, branch},
                {0xaa0003e1, exact},
                {0x94000000, branch},
        };
        // Region early return in the selection observer, paired with its actual reload callee.
        constexpr Instruction reloadOnChange[] = {
                {0x36200000, testBit},
                {0xaa1603e0, exact},
                {0xaa1d03ef, exact},
                {0xa8c179fd, exact},
                {0xd65f03c0, exact},
                {0xf9400340, immediate},
                {0xf9400000, immediate},
                {0xf9400370, immediate},
                {0x6b10001f, exact},
                {0x54000001, conditional},
                {0xf9400362, immediate},
                {0x94000000, branch},
        };
        // Boolean result after freeing both temporary strings, before the leaf epilogue.
        constexpr Instruction rustCanSwitch[] = {
                {0xf94003f4, immediate},
                {0x52800035, exact},
                {0xf94003e0, immediate},
                {0xaa1403e1, exact},
                {0x94000000, branch},
                {0xf94003e0, immediate},
                {0xaa1303e1, exact},
                {0x94000000, branch},
                {0x2a1503e0, exact},
                {0xa9464ff4, exact},
                {0xf94003f7, immediate},
                {0xa94557f6, exact},
                {0xa9437bfd, exact},
                {0x910003ff, immediate},
                {0xd65f03c0, exact},
        };

        // The country path can substitute the global App Vault package when Google is in use.
        constexpr Instruction countryAppVault[] = {
                {0x2a0003f8, exact},
                {0xaa1703e0, exact},
                {0x94000000, branch},
                {0x37000018, testBit},
                {0x94000000, branch},
                {0x34000000, conditional},
                {0x90000018, 0x9f00001f},
                {0x91000318, immediate},
                {0x52800317, exact},
                {0x14000000, branch},
                {0x90000018, 0x9f00001f},
                {0x91000318, immediate},
                {0x52800357, exact},
                {0xaa1703e0, exact},
        };
        constexpr Shape shapes[] = {
                {settingsEntry,     5},
                {settingsCanSwitch, 4},
                {titleCanSwitch,    3},
                {localClick,        6},
                {googleQuery,       0},
                {startControllers,  4},
                {dualControllers,   7},
                {controllersReady,  9},
                {reloadOnChange,    0},
                {rustCanSwitch,     9},
                {countryAppVault,   5},
        };

        constexpr size_t index(MinusPoint point) {
            return static_cast<size_t>(point);
        }

        static_assert(std::size(shapes) == index(MinusPoint::Count));

        template<class Predicate>
        bool select(const resolve::ElfSnapshot &image, MinusSettingsPlan &plan,
                    MinusPoint point, Predicate accepts,
                    resolve::Function sites = {0, UINT64_MAX}) {
            const auto &shape = shapes[index(point)];
            const auto anchor = std::find_if(shape.words.begin(), shape.words.end(),
                                             [](auto insn) { return insn.mask == exact; });
            const size_t skip = size_t(anchor - shape.words.begin()) * sizeof(uint32_t);
            const size_t size = shape.words.size_bytes();
            const size_t site_offset = shape.site * sizeof(uint32_t);
            auto &site = plan.sites[index(point)];
            for (const auto &segment: image.headers) {
                if (segment.p_type != PT_LOAD || (segment.p_flags & (PF_R | PF_X)) != (PF_R | PF_X)
                    || segment.p_filesz < size)
                    continue;
                const resolve::Function range{(segment.p_vaddr + 3) & ~uint64_t(3),
                                              segment.p_vaddr + segment.p_filesz};
                const auto code = image.executable_words(range);
                if (!code || range.end - range.begin < size) continue;
                if (sites.end <= site_offset) continue;
                const auto last = std::min(range.end - size, sites.end - site_offset - 1);
                auto pc = range.begin;
                if (sites.begin > pc + site_offset) pc = sites.begin - site_offset;
                for (; pc <= last; pc += 4) {
                    if (code->word(pc + skip) != anchor->value) continue;
                    auto address = pc;
                    bool matches = true;
                    for (const auto &insn: shape.words) {
                        if ((code->word(address) & insn.mask) != insn.value) {
                            matches = false;
                            break;
                        }
                        address += 4;
                    }
                    const auto at = pc + site_offset;
                    if (!matches || !accepts(at)) continue;
                    if (site.pc) return false;
                    site = {{pc, pc + size}, at, code->word(at)};
                }
            }
            return site.pc != 0;
        }

        uint32_t word(const resolve::ElfSnapshot &image, uint64_t pc) {
            return image.word(pc).value_or(0);
        }

        bool calls(const resolve::ElfSnapshot &image, uint64_t pc, uint64_t target) {
            const auto insn = word(image, pc);
            return resolve::a64::bl(insn) && call_target(insn, pc) == target;
        }

        bool loads_static_slot(const resolve::ElfSnapshot &image, uint64_t end, uint64_t span,
                               uint32_t slot, unsigned reg) {
            if (span > end) return false;
            for (auto pc = end - span; pc < end; pc += 4) {
                if (word(image, pc) == (0xf9403f40u | reg) &&
                    word(image, pc + 4) == (0xf9400000u | slot | (reg << 5) | reg))
                    return true;
            }
            return false;
        }

        uint64_t test_target(uint64_t pc, uint32_t test) {
            return pc + 4 * resolve::a64::sign((test >> 5) & 0x3fff, 14);
        }
    }

    bool resolve_minus_settings(const resolve::ElfSnapshot &dart, const resolve::ElfSnapshot &rust,
                                MinusSettingsPlan &plan) {
        MinusSettingsPlan candidate;
        const auto get = [&](MinusPoint point) { return candidate.sites[index(point)].pc; };
        const auto any = [](uint64_t) { return true; };
        if (!select(dart, candidate, MinusPoint::SettingsEntry, any) ||
            !select(dart, candidate, MinusPoint::StartControllers, any) ||
            !select(dart, candidate, MinusPoint::LocalClick, any) ||
            !select(rust, candidate, MinusPoint::RustCanSwitch, [&](uint64_t pc) {
                // Both calls in this epilogue must release the same string representation.
                return calls(rust, pc - 8, call_target(word(rust, pc - 20), pc - 20));
            }) || !select(rust, candidate, MinusPoint::CountryAppVault, [&](uint64_t pc) {
            const auto package = [&](uint64_t at, std::string_view name) {
                const auto addr = resolve::a64::address(word(rust, at), word(rust, at + 4), at);
                return addr && rust.contains(*addr, name.size()) &&
                       std::string_view(reinterpret_cast<const char *>(rust.bytes.data() + *addr),
                                        name.size()) == name;
            };
            return test_target(pc - 8, word(rust, pc - 8)) == pc + 4 &&
                   resolve::a64::conditional_target(word(rust, pc), pc) == pc + 20 &&
                   package(pc + 4, "com.mi.globalminusscreen") &&
                   package(pc + 20, "com.miui.personalassistant");
        }))
            return false;

        const auto settingsCall = get(MinusPoint::SettingsEntry) + 8;
        const auto settings = call_target(word(dart, settingsCall), settingsCall);
        if (!select(dart, candidate, MinusPoint::SettingsCanSwitch, any,
                    {settings + 4, settings + 0x104}))
            return false;
        const auto capabilitySlot = word(dart, get(MinusPoint::SettingsCanSwitch) - 4) & 0x003ffc00;
        if (!select(dart, candidate, MinusPoint::TitleCanSwitch, [&](uint64_t pc) {
            return loads_static_slot(dart, pc, 0xa0, capabilitySlot, 0);
        }))
            return false;

        const auto start = get(MinusPoint::StartControllers);
        const auto google = call_target(word(dart, start), start);
        const auto regionSlot = word(dart, start + 12) & 0x003ffc00;
        if (!select(dart, candidate, MinusPoint::GoogleQuery, [&](uint64_t pc) {
            return loads_static_slot(dart, pc, pc - google, regionSlot, 0) &&
                   test_target(pc, word(dart, pc)) == pc + 20;
        }, {google + 4, google + 0x44}) ||
            !select(dart, candidate, MinusPoint::DualControllers, any, {start + 4, start + 0x104}))
            return false;

        const auto dual = get(MinusPoint::DualControllers);
        const auto stock = test_target(dual, word(dart, dual));
        if (!select(dart, candidate, MinusPoint::ControllersReady, [&](uint64_t pc) {
            // The chosen App Vault and Google slots are part of four consecutive
            // compressed fields written by the dual-controller path.
            const auto first = (word(dart, pc + 4) >> 12) & 0x1ff;
            if (((word(dart, pc - 32) >> 12) & 0x1ff) != first + 12) return false;
            unsigned writes = 0;
            for (auto at = dual + 4; at < pc; at += 4) {
                const auto insn = word(dart, at);
                const auto field = (insn >> 12) & 0x1ff;
                if ((insn & unscaled) == 0xb8000020 && field == first + writes * 4)
                    ++writes;
            }
            return writes == 4;
        }, {dual + 4, std::min(stock, dual + 0x304)}) ||
            !select(dart, candidate, MinusPoint::ReloadOnChange, [&](uint64_t pc) {
                if (!loads_static_slot(dart, pc, 0x30, regionSlot, 0)) return false;
                // Recover the actual reload call from the observer's tail. That
                // callee must query Google before switching controller pairs.
                for (auto at = pc + 20; at < pc + 0xb0; at += 4) {
                    const auto insn = word(dart, at);
                    if (!resolve::a64::bl(insn)) continue;
                    const auto callee = call_target(insn, at);
                    for (auto nested = callee; nested < callee + 0x90; nested += 4)
                        if (calls(dart, nested, google)) return true;
                }
                return false;
            }))
            return false;

        plan = candidate;
        return true;
    }
}

