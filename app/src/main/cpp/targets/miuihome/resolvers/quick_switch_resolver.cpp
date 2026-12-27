#include "quick_switch_resolver.h"
#include "back_anchors.h"
#include <cstring>

namespace mihelper {
    namespace {
        using namespace back;

        bool calls(const ElfSnapshot &im, uint64_t pc, uint64_t target) {
            const auto w = word(im, pc);
            return bl(w) && call_target(w, pc) == target;
        }

        // The logger takes &stub_pos and a formatter. Verify the formatter actually
        // reads a byte and selects Left for zero, Right otherwise.
        unsigned side_field(const ElfSnapshot &im, const Anchor &start, uint64_t site) {
            const auto p = start.reference + 32;
            if (site <= p || site + 4 > start.function.end ||
                word(im, p - 72) != 0xaa0003f3 || // mov x19,x0
                (word(im, p) & 0xffc003ff) != 0x91000268)
                return 0;
            const auto fmt = address(word(im, p + 4), word(im, p + 8), p + 4);
            if (!fmt || word(im, *fmt) != 0x39400009 || word(im, *fmt + 20) != 0x7100013f ||
                word(im, *fmt + 36) != 0x9a8a1121)
                return 0;
            auto left = address(word(im, *fmt + 12), word(im, *fmt + 16), *fmt + 12);
            auto right = address(word(im, *fmt + 24), word(im, *fmt + 28), *fmt + 24);
            if (!left || !right || *right != *left + 4 || !im.contains(*left, 9) ||
                std::memcmp(im.bytes.data() + *left, "LeftRight", 9))
                return 0;
            // Same receiver still live at the shared swipe-start observer.
            if (word(im, site - 68) != 0xf9402e75)
                return 0; // ldr x21,[x19,#0x58]
            return imm12(word(im, p));
        }

        // Distinguish a negative Binder reply from the early disconnected path.
        // Resolve the native guards skipped by the latter before admitting it.
        void resolve_availability(const ElfSnapshot &im, const std::vector<Function> &fs, const Anchor &start,
                                  Function stop, QuickSwitchPlan &out) {
            auto denied = anchor(
                im, fs, "SidebarEvokeHelper is_sidebar_enabled=false: canShowSidebar returned false");
            if (!denied)
                return;
            const auto entry = denied->function.begin;
            const auto test = denied->reference - 48;
            // The frame holds the caller LR and its saved X19 (swipe receiver).
            if (test < entry + 120 || word(im, entry) != 0xd10243ff ||
                word(im, entry + 4) != 0xa9077bfd || word(im, entry + 8) != 0xa9084ff4 ||
                word(im, entry + 12) != 0x9101c3fd || word(im, test - 116) != 0x3940c3e8 ||
                word(im, test - 112) != 0x36000368 || word(im, test - 4) != 0x3940c7e8 ||
                word(im, test) != 0x36000068 || !one(word(im, test + 4), 0))
                return;
            auto caller = [&](Function f) -> uint64_t {
                uint64_t result = 0;
                for (auto p = f.begin; p < f.end; p += 4) {
                    if (!calls(im, p, entry))
                        continue;
                    if (result)
                        return 0;
                    result = p + 4;
                }
                return result;
            };
            const auto a = caller(start.function), b = caller(stop);
            if (!a || !b || word(im, a - 8) != 0x910022a0 || word(im, a) != 0x2a0003f4 ||
                word(im, b - 12) != 0x91002000 || word(im, b) != 0xf9406288)
                return;
            out.start_check = a;
            out.stop_check = b;
            out.availability = test;

            const auto window = anchor(im, fs, "expand_window_for_sidebar: post_refresh_action=");
            if (window) {
                const auto w = caller(window->function);
                const auto side = start.reference + 32;
                const auto fmt = address(word(im, side + 4), word(im, side + 8), side + 4);

                // X20 owns GestureStubViewWindow. Verify the same side field and
                // the branch selecting the resource-aware Sidebar window width.
                if (w && word(im, w - 16) == 0xaa0003f5 && word(im, w - 12) == 0x91002000 &&
                    word(im, w) == 0x2a0003f7 && word(im, w + 20) == 0x360002f7 &&
                    word(im, w + 40) == 0x528021d5 && word(im, w + 228) == 0xf9402688 &&
                    out.side_offset >= 16 && w + 1156 <= window->function.end &&
                    word(im, w + 1144) == (0x91000288u | ((out.side_offset - 16) << 10)) &&
                    fmt && address(word(im, w + 1148), word(im, w + 1152), w + 1148) == fmt)
                    out.window_check = w;
            }
            const auto guard = address(word(im, entry + 36), word(im, entry + 40), entry + 36);
            if (!guard || test != entry + 456 ||
                word(im, a - 24) != 0xaa0003f5 || word(im, b - 16) != 0xaa0003f7 ||
                word(im, entry + 16) != 0x3940e008 || word(im, entry + 20) != 0xf9400013 ||
                word(im, entry + 24) != 0x390033e8 || word(im, entry + 28) != 0xb40002b3 ||
                word(im, entry + 32) != 0x36000288 || word(im, entry + 48) != 0x08dffd08 ||
                word(im, entry + 52) != 0x34000528 || word(im, entry + 216) != 0x3940d401 ||
                word(im, entry + 220) != 0x3940d000 || !bl(word(im, entry + 224)) ||
                word(im, entry + 228) != 0x36000300 || word(im, entry + 304) != 0x2a1f03e0 ||
                word(im, entry + 308) != 0xa9484ff4 || word(im, entry + 312) != 0xa9477bfd)
                return;
            const auto scene = call_target(word(im, entry + 224), entry + 224);
            const auto *fn = owner(fs, scene);
            if (!fn || fn->begin != scene || word(im, scene + 12) != 0x52800033 ||
                word(im, scene + 16) != 0x37000320 || word(im, scene + 20) != 0x37000301)
                return;
            out.keyguard = *guard;
            out.scene_check = scene;
            out.offline_return = entry + 308;
        }

        // Resolve the show/hide target where the converted 24dp width and
        // 53dp height are still in S15/S14. Leave the spring and radius intact.
        uint64_t dimensions(const ElfSnapshot &im, const std::vector<Function> &fs) {
            auto anim = anchor(im, fs, "run_abstract_sidebar_anim_target, is_show sidebar ");
            if (!anim)
                return 0;
            uint64_t site = 0;
            for (auto p = anim->reference + 40; p + 84 <= anim->function.end; p += 4) {
                if (word(im, p) != 0x1e202168 || word(im, p + 4) != 0x36000155 ||
                    word(im, p - 40) != 0x1e271000 || word(im, p - 32) != 0x52a84a88 ||
                    word(im, p - 28) != 0x1e20400f || word(im, p - 24) != 0x1e270100 ||
                    word(im, p - 16) != 0x1e20400e || word(im, p - 12) != 0x1e241000 ||
                    word(im, p - 4) != 0x1e204008 || word(im, p + 80) != 0x1e2041e1 ||
                    !bl(word(im, p - 36)))
                    continue;
                const auto convert = call_target(word(im, p - 36), p - 36);
                if (site || !calls(im, p - 20, convert) || !calls(im, p - 8, convert))
                    return 0;
                site = p;
            }
            return site;
        }

        // The split effect interpolates from cached half extents independently
        // of the sidebar_width/height springs. Derive the field from the renderer
        // (gap, half width, half height, radius) and verify all four consumers.
        bool resolve_geometry(const ElfSnapshot &im, Function render, QuickSwitchPlan &out) {
            const auto dot = out.returns[0];
            if (dot < render.begin + 480)
                return false;
            const auto gap = word(im, dot - 480);
            const auto field = imm12(gap) * 4 + 4;
            if ((gap & 0xffc0001f) != 0xbd40000d || (field != 0x1f4 && field != 0x224) ||
                word(im, dot - 472) != 0xd10203a0 || word(im, dot - 464) != 0x1e204008 ||
                !out.dimensions ||
                !calls(im, dot - 476, call_target(word(im, out.dimensions - 36), out.dimensions - 36)))
                return false;
            const auto width = 0xbd400260u | (field << 8); // ldr sN,[x19,#half_width]
            const auto height = width + 0x400;
            std::array<uint64_t, 4> sites{};
            for (const auto &segment : im.headers) {
                if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X))
                    continue;
                const Function range{segment.p_vaddr, segment.p_vaddr + segment.p_filesz};
                auto code = im.executable_words(range);
                if (!code)
                    continue;
                for (auto p = range.begin + 8; p + 48 <= range.end; p += 4) {
                    const auto w = code->word(p);
                    if ((w & ~31u) != width)
                        continue;
                    auto at = [&](int delta) { return code->word(p + delta); };
                    unsigned index;
                    if (w == width + 2 && at(-8) == height && at(-4) == 0x1e2c1001 &&
                        at(16) == 0x1e2a3800 && at(20) == 0x1e2a3842)
                        index = 2;
                    else if (at(8) != 0xaa1303e0)
                        continue;
                    else if (w == width + 9 && at(4) == height + 10 && at(24) == 0x1e2a3901 &&
                             at(28) == 0x1e293802 && bl(at(20)))
                        index = 0;
                    else if (w == width + 1 && at(4) == height + 2 && at(12) == height + 0x403 &&
                             at(20) == 0x1e2a3821 && at(24) == 0x1e2a3842)
                        index = 1;
                    else if (w == width + 10 && at(4) == height + 12 && at(12) == 0x1e214001 &&
                             at(16) == 0x72001d1f && bl(at(36)))
                        index = 3;
                    else
                        continue;
                    if (sites[index])
                        return false;
                    sites[index] = p + (index == 2 ? 16 : 8);
                }
            }
            if (std::find(sites.begin(), sites.end(), 0) != sites.end())
                return false;
            out.inset = dot - 464;
            out.extents = sites;
            return true;
        }

        bool resolve_dots(const ElfSnapshot &im, Function f, QuickSwitchPlan &out) {
            const auto stub = [&](const char *name) {
                auto slot = im.import_slot(name);
                return slot ? plt(im, *slot).value_or(0) : 0;
            };
            const auto rect = stub("RustCanvas_draw_round_rect");
            const auto alpha = stub("RustPaint_set_alpha");
            if (!rect || !alpha)
                return false;
            unsigned count = 0;
            for (auto p = f.begin + 108; p + 12 <= f.end; p += 4) {
                if (!calls(im, p, rect) || word(im, p + 4) != 0xf100327f ||
                    word(im, p + 8) != 0x54fffea1)
                    continue; // cmp x19,12; b.ne p-36
                const auto load = word(im, p - 36);
                if (count >= 2 || (load & 0xfffffc1f) != 0xbc736801 || rn(load) < 20 || rn(load) > 23 ||
                    // The three floats must be consecutive saved stack locals.
                    word(im, p - (count ? 48 : 92)) !=
                        ((count ? 0xd10383a0u : 0xd103c3a0u) | rn(load)) ||
                    word(im, p - 44) != (count ? 0x2d243badu : 0x2d220fa0u) ||
                    word(im, p - 40) != (count ? 0xbc1283afu : 0xbc1183a2u) ||
                    word(im, p - 32) != 0x1e204120 || word(im, p - 28) != 0x1e204142 ||
                    word(im, p - 24) != 0x1e204104 || word(im, p - 20) != 0x1e204105 ||
                    !move_x(word(im, p - 16)) || rd(word(im, p - 16)) != 0 || !move_x(word(im, p - 8)) ||
                    rd(word(im, p - 8)) != 1 || word(im, p - 4) != 0x91001273 ||
                    word(im, p - 12) != (count ? 0x1e212963u : 0x1e2129a3u))
                    return false;
                out.returns[count] = p + 4;
                out.tops[count++] = rn(load);
            }
            if (count != 2 || !calls(im, out.returns[0] - 112, alpha) ||
                !calls(im, out.returns[1] - 68, alpha))
                return false;
            constexpr const char *names[] = {"Path_new",      "Path_move_to", "Path_line_to",
                                             "Path_cubic_to", "Path_close",   "RustCanvas_draw_path",
                                             "Path_drop"};
            for (unsigned i = 0; i < out.paths.size(); ++i) {
                out.paths[i] = stub(names[i]);
                if (!out.paths[i])
                    return false;
            }
            const auto background = out.returns[0] - 136;
            if (calls(im, background, rect) && calls(im, background + 12, stub("RustPaint_set_color")))
                out.background_return = background + 4;
            out.draw_branch = rect + 12;
            return true;
        }
    } // namespace

    QuickSwitchPlan resolve_quick_switch(const resolve::ElfSnapshot &im, const BackHapticSites &sites) {
        std::vector<Function> fs;
        if (!im.functions(fs) || sites.ready_mode_value != 1)
            return {};
        const auto start = anchor(im, fs, " on_swipe_start: down_position_y=");
        const auto handle = anchor(im, fs, " handle_swipe_stop: show_sidebar=");
        const auto overlay = anchor(im, fs, "show_sidebar_overlay at: ");
        const auto stop = owner(fs, sites.release_return);
        if (!start || !handle || !overlay || !stop || handle->function.begin != overlay->function.begin)
            return {};
        QuickSwitchPlan result;
        result.side_offset = side_field(im, *start, sites.start_site);
        if (!result.side_offset)
            return {};
        // The same routine handles cancellation and a second non-input caller.
        // Accept only the call following the final back decision.
        if (word(im, handle->function.begin + 16) != 0xa9047bfd ||
            word(im, handle->function.begin + 40) != 0x910103fd)
            return {};
        for (auto p = sites.release_return; p < stop->end; p += 4) {
            if (!calls(im, p, handle->function.begin))
                continue;
            if (result.stop_return)
                return {};
            result.stop_return = p + 4;
        }
        if (!result.stop_return)
            return {};

        // show_sidebar -> cached mode or its initializer -> local mode switch.
        // Only the local operand is overridden. Both non-sidebar arms converge.
        for (auto p = handle->reference; p + 24 < overlay->reference; p += 4) {
            if (!tbz(word(im, p)) || test_target(word(im, p), p) != p + 24 || !adrp(word(im, p + 4)) ||
                rd(word(im, p + 4)) != 21 || (word(im, p + 8) & 0xffc003ff) != 0x394002a8 ||
                !cbz(word(im, p + 12)) || rd(word(im, p + 12)) != 8 || word(im, p + 16) != 0x51000508 ||
                word(im, p + 20) >> 26 != 5)
                continue;
            const auto g = call_target(word(im, p + 20), p + 20);
            if (g < p + 40 || g + 24 >= overlay->reference ||
                conditional_target(word(im, p + 12), p + 12) != g - 16 || !bl(word(im, g - 16)) ||
                word(im, g - 12) != 0x12001c08 || word(im, g - 8) != 0x11000509 ||
                word(im, g - 4) != (word(im, p + 8) ^ 0x400001) || word(im, g) != 0x72001d08 ||
                word(im, g + 4) != 0x540000a0 || !cmp_one(word(im, g + 8), 8) ||
                (word(im, g + 12) & 0xff00001f) != 0x54000001 || word(im, g + 20) >> 26 != 5)
                continue;
            auto join = conditional_target(word(im, g + 12), g + 12);
            if (join <= overlay->reference || join >= handle->function.end ||
                call_target(word(im, g + 20), g + 20) != join || result.gate)
                return {};
            const auto init = call_target(word(im, g - 16), g - 16);
            auto cache = page(word(im, p + 4), p + 4) + imm12(word(im, p + 8));
            bool shared = false;
            for (auto q = start->reference; q + 24 < sites.start_site; q += 4)
                if (adrp(word(im, q)) && rd(word(im, q)) == 21 && word(im, q + 4) == word(im, p + 8) &&
                    calls(im, q + 20, init) && page(word(im, q), q) + imm12(word(im, q + 4)) == cache)
                    shared = true;
            if (!shared)
                return {};
            result.gate = g;
            result.mode_cache = cache;
        }
        const auto render = owner(fs, sites.sidebar_return);
        if (result.gate) {
            resolve_availability(im, fs, *start, *stop, result);
            if (render && resolve_dots(im, *render, result)) {
                result.dimensions = dimensions(im, fs);
                resolve_geometry(im, *render, result);
            }
        }
        return result;
    }
} // namespace mihelper
