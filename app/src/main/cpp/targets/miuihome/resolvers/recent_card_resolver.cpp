#include "recent_card_resolver.h"
#include "recent_card_shapes.h"
#include "core/dart/aot_code.h"
#include <algorithm>

namespace mihelper {
    namespace {
        using namespace resolve;
        using namespace resolve::a64;
        using namespace dart;
        using F = resolve::Function;

        template<class Predicate>
        std::optional<uint64_t> unique(const AotCode &, F f, Predicate predicate) {
            std::optional<uint64_t> result;
            for (auto pc = f.begin; pc < f.end; pc += 4)
                if (predicate(pc)) {
                    if (result) return {};
                    result = pc;
                }
            return result;
        }

        int32_t state_slot(const AotCode &c, F f) {
            const auto pc = unique(c, {f.begin, f.begin + 48}, [&](auto at) {
                return memory(c.word(at), 0xf8000000, 29, 1);
            });
            return pc ? displacement(c.word(*pc)) : 0;
        }

        bool one_call(const AotCode &c, F f, F to, uint64_t &out) {
            const auto calls = c.calls(f, to.begin);
            if (calls.size() != 1) return false;
            out = calls.front() + 4;
            return true;
        }

        // Decode a Dart PP-relative double load; neither pool offset is fixed.
        std::optional<uint64_t> pool_offset(const AotCode &c, uint64_t pc) {
            const auto add = c.word(pc), load = c.word(pc + 4);
            if ((add & 0xff800000) != 0x91000000 || rn(add) != 27 ||
                (load & 0xffc00000) != 0xfd400000 || rn(load) != rd(add))
                return {};
            const uint64_t offset = (uint64_t(imm12(add)) << ((add & 0x400000) ? 12 : 0)) +
                                    uint64_t(imm12(load)) * 8;
            return offset;
        }

        // Independently follow State -> Widget -> layout type in the dismissal
        // producer and the slow-release branch. Both compare against the same
        // pool object. Decode the offsets from the code, never from a ROM table.
        std::optional<F> layout_read(const AotCode &c, F owner, uint64_t begin,
                                     uint32_t state, bool release) {
            const auto widget_reg = release ? 3u : 1u;
            const auto type_reg = release ? 1u : 2u;
            const auto size = (release ? 12u : 11u) * 4;
            if (begin + size > owner.end) return {};
            const auto read = unique(c, {begin, owner.end - size + 4}, [&](auto pc) {
                if (c.word(pc) != state ||
                    !memory(c.word(pc + 4), 0xb8400000, 0, widget_reg) ||
                    c.word(pc + 8) != (release ? 0x8b1c8063u : 0x8b1c8021u))
                    return false;
                if (release && !memory(c.word(pc + 12), 0xf8000000, 29, widget_reg))
                    return false;
                const auto type = pc + (release ? 24 : 20);
                const auto null_branch = c.word(type - 4), different = c.word(type + 20);
                const auto forward = [&](uint32_t branch, uint64_t at) {
                    const auto target = conditional_target(branch, at);
                    return target > type + 20 && target < owner.end;
                };
                return c.word(type - 8) == (0x6b16001fu | widget_reg << 5) &&
                       (null_branch & 0xff00001f) == 0x54000000 && forward(null_branch, type - 4) &&
                       memory(c.word(type), 0xb8400000, widget_reg, type_reg) &&
                       c.word(type + 4) == (release ? 0x8b1c8021u : 0x8b1c8042u) &&
                       (c.word(type + 8) & 0xffc003ff) == 0x91400370 &&
                       (c.word(type + 12) & 0xffc003ff) == 0xf9400210 &&
                       c.word(type + 16) == (0x6b10001fu | type_reg << 5) &&
                       (different & 0xff00001f) == 0x54000001 && forward(different, type + 20);
            });
            if (!read) return {};
            return F{*read, *read + size};
        }

        bool verify_layout(const AotCode &c, F producer, RecentCardPlan &p) {
            // The first eight bytes hold the object header (tagged offset -1).
            if (p.widget_field < 7 || p.type_field < 7) return false;
            const auto compare = p.sites.back().offset;
            const auto state = c.word(compare - 24);
            const auto saved = c.word(producer.begin + 16);
            const auto reload = c.word(producer.begin + 44);
            if (!memory(state, 0xf8400000, 29, 0) || displacement(state) != p.state_slot ||
                !memory(saved, 0xf8000000, 29, 1) || !memory(reload, 0xf8400000, 29, 0) ||
                displacement(saved) != displacement(reload))
                return false;

            // Stay inside the frame containing the verified velocity/scale test.
            auto entry = compare;
            while (entry >= 4 && compare - entry < 4096 && c.word(entry) != 0xa9bf79fd)
                entry -= 4;
            const auto release = c.framed_function(entry);
            const auto dismiss = c.framed_function(producer.begin);
            const auto rejected = conditional_target(c.word(compare + 4), compare + 4);
            if (!release || !dismiss || rejected >= release->end) return false;
            const auto dismiss_read = layout_read(c, *dismiss, producer.begin + 26 * 4, reload,
                                                  false);
            const auto release_read = layout_read(c, *release, rejected, state, true);
            if (!dismiss_read || !release_read) return false;
            for (const auto read: {*dismiss_read, *release_read})
                if (displacement(c.word(read.begin + 4)) != p.widget_field ||
                    displacement(c.word(read.end - 24)) != p.type_field)
                    return false;
            // ADD from PP and LDR together identify the compared layout constant.
            for (const auto back: {16u, 12u})
                if (c.word(dismiss_read->end - back) != c.word(release_read->end - back))
                    return false;
            p.functions.push_back(*dismiss_read);
            p.functions.push_back(*release_read);
            return true;
        }

        bool release_threshold(const ElfSnapshot &image, const AotCode &c, RecentCardPlan &p) {
            std::optional<uint64_t> found;
            for (const auto &segment: image.headers) {
                if (segment.p_type != PT_LOAD || !(segment.p_flags & PF_X)) continue;
                const auto begin = (segment.p_vaddr + 3) & ~uint64_t(3);
                const auto end = segment.p_vaddr + segment.p_filesz;
                const auto code = image.executable_words({begin, end});
                if (!code) continue;
                for (uint64_t pc = (segment.p_vaddr + 43) & ~uint64_t(3);
                     pc + 8 <= end; pc += 4) {
                    const auto compare = code->word(pc);
                    if ((compare & 0xffe0fc1f) != 0x1e602000) continue;
                    const auto scale = c.word(pc - 4), receiver = c.word(pc - 12);
                    if ((c.word(pc + 4) & 0xff00001f) != 0x5400000b ||
                        !memory(scale, 0xfc400000, rd(receiver), rm(compare)) ||
                        displacement(scale) != p.scale_field ||
                        !memory(receiver, 0xb8400000, rn(receiver), rd(receiver)) ||
                        displacement(receiver) != p.swipe_field ||
                        c.word(pc - 8) != (0x8b1c8000u | (rd(receiver) << 5) | rd(receiver)))
                        continue;
                    const auto constant = pool_offset(c, pc - 20);
                    if (!constant || rd(c.word(pc - 16)) != rn(compare)) continue;
                    const auto state = c.word(pc - 24);
                    if (!memory(state, 0xf8400000, 29, rn(receiver)) ||
                        !slot(displacement(state)) ||
                        c.word(pc - 32) != state || !bl(c.word(pc - 40)) ||
                        c.word(pc - 36) != 0x37200060 || // Dart false: bit 4 -> slow path
                        (c.word(pc - 28) & 0xfc000000) != 0x14000000 ||
                        call_target(c.word(pc - 28), pc - 28) != pc + 8)
                        continue;
                    const auto rejected = conditional_target(c.word(pc + 4), pc + 4);
                    if (rejected <= pc + 8 || rejected - pc > 4096 ||
                        !image.contains(rejected, 8, PF_R | PF_X))
                        continue;
                    // Prove this is the fallback of the native velocity predicate.
                    const auto fast = call_target(c.word(pc - 40), pc - 40);
                    // PP points into the live Dart heap, not this ELF snapshot.
                    // Prove repeated threshold reads here; verify 0.8 at the callback.
                    std::optional<uint64_t> velocity_pool;
                    unsigned velocity_reads = 0;
                    bool returns_false = false;
                    uint64_t local_end = fast;
                    for (; local_end < fast + 256 &&
                           image.contains(local_end, 8, PF_R | PF_X); local_end += 4) {
                        if (const auto value = pool_offset(c, local_end); value &&
                                                                          *value != *constant) {
                            if (!velocity_pool) velocity_pool = *value;
                            if (*velocity_pool == *value) ++velocity_reads;
                        }
                        returns_false |= c.word(local_end) == 0x9100c2c0; // X0 = Dart false
                        if (c.word(local_end) == 0xd65f03c0) break;
                    }
                    if (velocity_reads != 2 || !returns_false || c.word(local_end) != 0xd65f03c0)
                        continue;
                    if (found) return false;
                    found = pc;
                    p.release_state_register = rn(receiver);
                    p.threshold_register = rn(compare);
                    p.release_scale_register = rm(compare);
                    p.sites.back() = {pc, compare, RecentAction::ReleaseThreshold};
                    p.functions.push_back({pc - 40, pc + 8});
                    p.functions.push_back({fast, local_end + 4});
                }
            }
            return found.has_value();
        }

        bool frame_slot(const AotCode &c, F f, int32_t offset) {
            return slot(offset) && offset >= -int32_t(imm12(c.word(f.begin + 8)));
        }

        uint64_t direct_target(const AotCode &c, uint64_t pc) {
            return bl(c.word(pc)) ? call_target(c.word(pc), pc) : 0;
        }

        bool allocation_stub(const AotCode &c, uint64_t entry) {
            // Fixed-size Dart allocation stub: class/size tag in X2, then a
            // tail branch to the allocator. The class tag varies by snapshot.
            return entry && (c.word(entry) & 0xffe0001f) == 0xd2800002 &&
                   (c.word(entry + 4) & 0xffe0001f) == 0xf2a00002 &&
                   (c.word(entry + 8) & 0xfc000000) == 0x14000000;
        }

        struct WidgetStores {
            uint64_t y, scale, alpha;
            uint64_t offset_class, widget_class;
        };

        bool returns_widget(const AotCode &c, F f, uint64_t pc) {
            for (const auto end = std::min(f.end, pc + 64); pc + 12 <= end; pc += 4) {
                const auto word = c.word(pc);
                if (word == 0xaa1d03ef && c.word(pc + 4) == 0xa8c179fd &&
                    c.word(pc + 8) == 0xd65f03c0)
                    return true;
                if (bl(word) || (word & 0xfc000000) == 0x14000000 ||
                    (word & 0xff000010) == 0x54000000 || (word & 0x7c000000) == 0x34000000 ||
                    (word & 0xfe000000) == 0xd6000000 || rd(word) == 0)
                    return false;
            }
            return false;
        }

        std::optional<WidgetStores> widget_stores(const AotCode &c, F f, bool fixed_opacity,
                                                  uint64_t after = 0) {
            std::optional<WidgetStores> result;
            for (auto y = std::max(f.begin + 20, after); y + 4 < f.end; y += 4) {
                const auto y_store = c.word(y);
                const auto y_load = c.word(y - 4);
                const auto offset_save = c.word(y - 12);
                const auto offset_slot = displacement(offset_save);
                const auto offset_class = direct_target(c, y - 16);
                if (!memory(y_store, 0xfc000000, 0, rd(y_load)) ||
                    !memory(y_load, 0xfc400000, 29, rd(y_load)) ||
                    (!fixed_opacity &&
                     (!memory(c.word(y - 20), 0xfc000000, 29, rd(y_load)) ||
                      displacement(c.word(y - 20)) != displacement(y_load))) ||
                    !frame_slot(c, f, displacement(y_load)) ||
                    !memory(c.word(y - 8), 0xf8000000, 0, 31) ||
                    !field(displacement(y_store)) || !field(displacement(c.word(y - 8))) ||
                    displacement(y_store) == displacement(c.word(y - 8)) ||
                    !memory(offset_save, 0xf8000000, 29, 0) || !frame_slot(c, f, offset_slot) ||
                    !allocation_stub(c, offset_class))
                    continue;
                // Find the widget allocation which consumes this exact offset
                // object. Its scalar fields must be populated before its return.
                for (auto alpha = y + 12; alpha + 24 <= f.end; alpha += 4) {
                    const auto alpha_load = c.word(alpha - 4), scale_load = c.word(alpha + 12);
                    const auto reuse = c.word(alpha + 4), child = c.word(alpha + 8);
                    const auto scale = alpha + 16;
                    const auto widget_class = direct_target(c, alpha - 8);
                    if (c.word(alpha - 4) == 0xd65f03c0) break;
                    if (!allocation_stub(c, widget_class) ||
                        call_target(c.word(offset_class + 8), offset_class + 8) !=
                        call_target(c.word(widget_class + 8), widget_class + 8) ||
                        !memory(c.word(alpha), 0xfc000000, 0, rd(alpha_load)) ||
                        !rd(reuse) || !memory(reuse, 0xf8400000, 29, rd(reuse)) ||
                        displacement(reuse) != offset_slot ||
                        !memory(child, 0xb8000000, 0, rd(reuse)) ||
                        !memory(scale_load, 0xfc400000, 29, rd(scale_load)) ||
                        !frame_slot(c, f, displacement(scale_load)) ||
                        !memory(c.word(scale), 0xfc000000, 0, rd(scale_load)) ||
                        !memory(c.word(scale + 4), 0xf8000000, 0, 31) ||
                        !field(displacement(c.word(alpha))) || !field(displacement(child)) ||
                        !field(displacement(c.word(scale))) ||
                        displacement(c.word(alpha)) == displacement(c.word(scale)) ||
                        displacement(c.word(alpha)) == displacement(child) ||
                        displacement(c.word(scale)) == displacement(child))
                        continue;
                    if (fixed_opacity ? (alpha_load & ~31u) != 0x1e6e1000 :
                        (!memory(alpha_load, 0xfc400000, 29, rd(alpha_load)) ||
                         !frame_slot(c, f, displacement(alpha_load))))
                        continue;
                    if (!returns_widget(c, f, scale + 4)) continue;
                    if (result) return {};
                    result = WidgetStores{y, scale, alpha, offset_class, widget_class};
                }
            }
            return result;
        }

        bool same_widget(const AotCode &c, const WidgetStores &a, const WidgetStores &b) {
            return a.offset_class == b.offset_class && a.widget_class == b.widget_class &&
                   displacement(c.word(a.y)) == displacement(c.word(b.y)) &&
                   displacement(c.word(a.scale)) == displacement(c.word(b.scale)) &&
                   displacement(c.word(a.alpha)) == displacement(c.word(b.alpha));
        }

        std::optional<uint64_t> offset_source(const AotCode &c, const WidgetStores &sites,
                                              unsigned receiver) {
            const auto scalar = c.word(sites.y - 24);
            const auto spill = c.word(sites.y - 28);
            const auto ref = c.word(sites.y - 36);
            if (!memory(ref, 0xb8400000, receiver, rd(ref)) ||
                c.word(sites.y - 32) != (0x8b1c8000u | rd(ref) << 5 | rd(ref)) ||
                !memory(spill, 0xf8000000, 29, rd(ref)) ||
                !memory(scalar, 0xfc400000, rd(ref), rd(c.word(sites.y - 20))))
                return {};
            return sites.y - 36;
        }

        bool widget_alpha(const AotCode &c, const WidgetStores &stores, uint64_t source,
                          int32_t alpha_field) {
            const auto alpha_slot = displacement(c.word(stores.alpha - 4));
            const auto swipe_slot = displacement(c.word(source + 8));
            const auto alpha_source = unique(c, {stores.y + 4, stores.alpha - 8},
                                             [&](auto pc) {
                                                 const auto load = c.word(pc);
                                                 return memory(load, 0xfc400000, rn(load),
                                                               rd(load)) &&
                                                        displacement(load) == alpha_field &&
                                                        memory(c.word(pc - 12), 0xf8400000, 29,
                                                               rn(load)) &&
                                                        displacement(c.word(pc - 12)) ==
                                                        swipe_slot &&
                                                        memory(c.word(pc - 8), 0xfc400000, rn(load),
                                                               rd(c.word(pc - 8))) &&
                                                        memory(c.word(pc - 4), 0xfc000000, 29,
                                                               rd(c.word(pc - 8)));
                                             });
            const auto clamp_call = stores.alpha - 20;
            const auto clamped = c.word(clamp_call + 4);
            const auto boxed = c.word(clamp_call - 12);
            if (!alpha_source || *alpha_source >= clamp_call - 12 ||
                !direct_target(c, clamp_call) ||
                !memory(boxed, 0xfc000000, 1, rd(c.word(*alpha_source))) ||
                !memory(clamped, 0xfc400000, 0, rd(clamped)) ||
                displacement(clamped) != displacement(boxed) ||
                !memory(c.word(clamp_call + 8), 0xfc000000, 29, rd(clamped)) ||
                displacement(c.word(clamp_call + 8)) != alpha_slot)
                return false;
            return true;
        }

        struct FollowSites {
            uint64_t y, scale, alpha;
        };

        // The matrix helper can coexist with a widget-based stack renderer.
        // Its shape fixes the registers, but not the frame slots, object fields
        // or call destinations. Tie all three to the selected drag/exit graph.
        std::optional<FollowSites> matrix_follow(const AotCode &c, F follow,
                                                 const RecentCardPlan &p,
                                                 uint64_t exit_y, uint64_t exit_scale,
                                                 uint64_t exit_alpha) {
            if (state_slot(c, follow) != p.state_slot) return {};
            // Instruction indices in the already matched recent_shapes::follow.
            constexpr size_t translate = 18, scale_box = 35, alpha_box = 52;
            const auto at = [&](size_t i) { return follow.begin + i * 4; };
            const auto offset = [&](size_t i) { return displacement(c.word(at(i))); };
            for (size_t i: {14u, 22u, 39u})
                if (offset(i) != p.state_slot || offset(i + 1) != p.swipe_field) return {};
            if (offset(17) != p.y_field || offset(25) != p.scale_field ||
                offset(42) != p.alpha_field || offset(scale_box) != p.double_field ||
                offset(alpha_box) != p.double_field || offset(56) != p.double_field ||
                offset(7) == p.state_slot || offset(10) != offset(7) ||
                offset(translate) != offset(7) || offset(scale_box + 1) != offset(7) ||
                direct_target(c, at(translate + 3)) != direct_target(c, exit_y + 12) ||
                direct_target(c, at(scale_box + 3)) != direct_target(c, exit_scale + 12) ||
                direct_target(c, at(alpha_box + 3)) != direct_target(c, exit_alpha + 12))
                return {};
            // D1 feeds translation. D0 feeds each boxed scalar before scale/clamp.
            return FollowSites{at(translate), at(scale_box), at(alpha_box)};
        }

        bool resolve_widget_rendering(const ElfSnapshot &image, const AotCode &c,
                                      F normal, F stack, F wrapper, F root,
                                      std::optional<F> matrix,
                                      RecentCardPlan &out, const char *&reason) {
            RecentCardPlan p;
            reason = "Dart widget rendering dispatcher missing or ambiguous";
            std::optional<F> drag;
            const auto children = c.callees(root);
            for (const auto f: children) {
                if (c.calls(f, normal.begin).size() != 2 || c.calls(f, wrapper.begin).size() != 1)
                    continue;
                if (drag) return false;
                drag = f;
            }
            uint64_t unused = 0;
            if (!drag || !one_call(c, root, *drag, p.drag_return) ||
                !one_call(c, wrapper, stack, unused))
                return false;

            reason = "Dart widget follow/stack consumers missing or ambiguous";
            // The stack branch is the one which feeds the independent stack
            // calculator. Start after its call so the vertical path is excluded.
            const auto stack_call = c.calls(*drag, wrapper.begin).front();
            const auto stack_stores = widget_stores(c, *drag, false, stack_call + 4);
            if (!stack_stores) return false;
            std::optional<F> follow;
            std::optional<WidgetStores> follow_stores;
            for (const auto f: c.callees(*drag)) {
                const auto stores = widget_stores(c, f, false);
                if (!stores || !same_widget(c, *stack_stores, *stores) ||
                    !offset_source(c, *stores, 1))
                    continue;
                if (follow) return false;
                follow = f;
                follow_stores = stores;
            }
            if (matrix && !c.calls(*drag, matrix->begin).empty()) {
                if (follow) return false;
                follow = matrix;
            }
            if (!follow || !one_call(c, *drag, *follow, p.follow_return)) return false;
            p.state_slot = state_slot(c, *drag);
            if (!frame_slot(c, *drag, p.state_slot) ||
                !memory(c.word(p.follow_return - 12), 0xf8400000, 29, 1) ||
                displacement(c.word(p.follow_return - 12)) != p.state_slot)
                return false;
            p.follow_state_in_parent = follow_stores.has_value();
            const auto raw = unique(c, {drag->begin, drag->begin + 48}, [&](auto pc) {
                return memory(c.word(pc), 0xfc000000, 29, 0);
            });
            if (!raw || !frame_slot(c, *drag, p.drag_raw_slot = displacement(c.word(*raw))))
                return false;

            reason = "Dart widget transform fields differ";
            std::vector<int32_t> fields;
            for (auto pc = stack.begin; pc < stack.end; pc += 4)
                if ((c.word(pc) & 0xffe00fe0) == 0xfc000020)
                    fields.push_back(displacement(c.word(pc)));
            if (fields.size() != 3 || fields[1] != fields[0] + 8 || fields[2] != fields[1] + 8 ||
                !std::all_of(fields.begin(), fields.end(), field))
                return false;
            p.scale_field = fields[0];
            p.y_field = fields[1];
            p.alpha_field = fields[2];
            const auto stack_source = offset_source(c, *stack_stores, 0);
            if (!stack_source || !field(p.swipe_field = displacement(c.word(*stack_source))) ||
                displacement(c.word(*stack_source + 12)) != p.y_field)
                return false;
            auto state_reload = *stack_source - 4;
            if (memory(c.word(state_reload), 0xf8000000, 29, 1) &&
                frame_slot(c, *drag, displacement(c.word(state_reload))))
                state_reload -= 4;
            if (!memory(c.word(state_reload), 0xf8400000, 29, 0) ||
                displacement(c.word(state_reload)) != p.state_slot)
                return false;
            // Scale reaches the widget from the same SwipeTransform spill.
            const auto follows_scale = [&](const WidgetStores &s, uint64_t from) {
                const auto scale_slot = displacement(c.word(s.scale - 4));
                const auto swipe_slot = displacement(c.word(from + 8));
                return unique(c, {s.y + 4, s.alpha - 8}, [&](auto pc) {
                    const auto load = c.word(pc + 4);
                    return memory(c.word(pc), 0xf8400000, 29, rn(load)) &&
                           displacement(c.word(pc)) == swipe_slot &&
                           memory(load, 0xfc400000, rn(load), rd(load)) &&
                           displacement(load) == p.scale_field &&
                           ((memory(c.word(pc + 8), 0xfc000000, 29, rd(load)) &&
                             displacement(c.word(pc + 8)) == scale_slot) ||
                            (memory(c.word(pc + 12), 0xfc000000, 29, rd(load)) &&
                             displacement(c.word(pc + 12)) == scale_slot));
                }).has_value();
            };
            if (!follows_scale(*stack_stores, *stack_source)) return false;
            if (follow_stores) {
                const auto source = *offset_source(c, *follow_stores, 1);
                if (displacement(c.word(source)) != p.swipe_field ||
                    displacement(c.word(source + 12)) != p.y_field ||
                    !follows_scale(*follow_stores, source) ||
                    !widget_alpha(c, *follow_stores, source, p.alpha_field))
                    return false;
            }

            reason = "Dart widget dismissal consumers missing or ambiguous";
            std::optional<F> dismiss;
            std::optional<WidgetStores> stack_exit;
            for (const auto f: children) {
                const auto stores = widget_stores(c, f, true);
                if (!stores || !same_widget(c, *stores, *stack_stores)) continue;
                if (dismiss) return false;
                dismiss = f;
                stack_exit = stores;
            }
            if (!dismiss || !one_call(c, root, *dismiss, p.dismiss_return) ||
                state_slot(c, *dismiss) != p.state_slot)
                return false;
            const auto enum_read = unique(c, *dismiss, [&](auto pc) {
                return memory(c.word(pc), 0xf8400000, 0, 1) && c.word(pc + 4) == 0xf100083f;
            });
            if (!enum_read || !field(p.enum_index = displacement(c.word(*enum_read)))) return false;
            std::optional<F> exit;
            std::optional<uint64_t> ey, es, ea;
            for (const auto f: c.callees(*dismiss)) {
                const auto ends = c.calls(*dismiss, f.begin);
                if (ends.size() != 2 || state_slot(c, f) != p.state_slot) continue;
                const auto swipe = unique(c, f, [&](auto pc) {
                    return memory(c.word(pc), 0xb8400000, 4, 1) &&
                           displacement(c.word(pc)) == p.swipe_field &&
                           c.word(pc + 4) == 0x8b1c8021 &&
                           memory(c.word(pc + 8), 0xfc400000, 1, 3) &&
                           displacement(c.word(pc + 8)) == p.scale_field &&
                           memory(c.word(pc + 12), 0xfc400000, 1, 4) &&
                           displacement(c.word(pc + 12)) == p.alpha_field &&
                           memory(c.word(pc + 16), 0xfc400000, 1, 5) &&
                           displacement(c.word(pc + 16)) == p.y_field;
                });
                const auto y = unique(c, f, [&](auto pc) {
                    return memory(c.word(pc), 0xf8400000, 29, 1) &&
                           c.word(pc + 4) == 0x4ea31c61 && c.word(pc + 8) == 0x6e201c00 &&
                           direct_target(c, pc + 12);
                });
                const auto scale = unique(c, f, [&](auto pc) {
                    return memory(c.word(pc), 0xfc000000, 3, 0) &&
                           displacement(c.word(pc)) == p.scale_field &&
                           memory(c.word(pc + 4), 0xf8400000, 29, 1) &&
                           c.word(pc + 8) == 0xaa0303e2 && direct_target(c, pc + 12);
                });
                const auto alpha = unique(c, f, [&](auto pc) {
                    return memory(c.word(pc), 0xfc000000, 1, 2) &&
                           displacement(c.word(pc)) == p.scale_field &&
                           direct_target(c, pc + 12);
                });
                if (!swipe || !y || !scale || !alpha) continue;
                const auto height = c.word(*swipe + 24), payload = c.word(*swipe + 44);
                const auto progress = unique(c, {*swipe + 48, *alpha}, [&](auto pc) {
                    return c.word(pc) == 0x1e603861 && c.word(pc + 4) == 0x1e631826 &&
                           memory(c.word(pc + 8), 0xfc000000, 29, 6);
                });
                if (!memory(height, 0xb8400000, 4, 1) ||
                    c.word(*swipe + 28) != 0x8b1c8021 ||
                    !memory(payload, 0xfc400000, 1, 6) ||
                    !field(displacement(height)) || !field(displacement(payload)) ||
                    !progress || !memory(c.word(*y - 24), 0xfc400000, 29, 1) ||
                    displacement(c.word(*y - 24)) != displacement(c.word(*progress + 8)))
                    continue;
                if (exit) return false;
                exit = f;
                ey = y;
                es = scale;
                ea = alpha;
                p.height_field = displacement(height);
                p.double_field = displacement(payload);
                for (size_t i = 0; i < ends.size(); ++i) p.exit_returns[i] = ends[i] + 4;
            }
            if (!exit) return false;

            reason = "Dart dismissal producer fields missing or ambiguous";
            const auto producer = c.unique(std::span(recent_shapes::producer).first(26), 15,
                                           0xff00001f);
            if (!producer) return false;
            p.widget_field = displacement(c.word(producer->begin + 12 * 4));
            p.type_field = displacement(c.word(producer->begin + 16 * 4));
            if (!field(p.widget_field) || !field(p.type_field)) return false;
            FollowSites sites{};
            if (follow_stores) {
                sites = {follow_stores->y, follow_stores->scale, follow_stores->alpha};
                p.follow_y_register = rd(c.word(sites.y));
                p.follow_scale_register = rd(c.word(sites.scale));
                p.follow_alpha_register = rd(c.word(sites.alpha));
            } else {
                reason = "Dart matrix follow fields or exit calls differ";
                const auto matched = matrix_follow(c, *follow, p, *ey, *es, *ea);
                if (!matched) return false;
                sites = *matched;
            }
            p.stack_y_register = rd(c.word(stack_stores->y));
            p.stack_scale_register = rd(c.word(stack_stores->scale));
            p.stack_exit_scale_register = rd(c.word(stack_exit->scale));
            const auto site = [&](uint64_t pc, RecentAction action) {
                return RecentSite{pc, c.word(pc), action};
            };
            using Action = RecentAction;
            p.sites = {site(sites.y, Action::FollowY),
                       site(sites.scale, Action::FollowScale),
                       site(sites.alpha, Action::FollowAlpha),
                       site(stack_stores->y, Action::StackY),
                       site(stack_stores->scale, Action::StackScale),
                       site(*ey, Action::ExitY), site(*es, Action::ExitScale),
                       site(*ea, Action::ExitAlpha),
                       site(stack_exit->scale, Action::StackExitScale)};
            p.functions = {normal, stack, wrapper, *drag, *follow, *dismiss, *exit, root,
                           *producer};
            for (const auto addr: {stack_stores->offset_class, stack_stores->widget_class})
                p.functions.push_back({addr, addr + 12});
            reason = "Dart release scale/velocity fallback missing or ambiguous";
            if (!release_threshold(image, c, p)) return false;
            reason = "Dart widget/type fields disagree across dismissal and release";
            if (!verify_layout(c, *producer, p)) return false;
            out = std::move(p);
            reason = nullptr;
            return true;
        }
    }

    bool resolve_recent_card(const ElfSnapshot &image, RecentCardPlan &out, const char *&reason) {
        out = {};
        reason = "Dart code-generator graph missing or ambiguous";
        AotCode c(image);
        const auto normal = c.unique(recent_shapes::normal), stack = c.unique(recent_shapes::stack),
                wrapper = c.unique(recent_shapes::wrapper), drag = c.unique(recent_shapes::drag),
                follow = c.unique(recent_shapes::follow), dismiss = c.unique(
                recent_shapes::dismiss),
                exit = c.unique(recent_shapes::exit), root = c.unique(recent_shapes::root),
                producer = c.unique(recent_shapes::producer);
        if (!normal || !stack || !wrapper || !root) return false;
        if (!drag || !follow || !dismiss || !exit || !producer)
            return resolve_widget_rendering(image, c, *normal, *stack, *wrapper, *root,
                                            follow, out, reason);
        RecentCardPlan p;
        p.functions = {*normal, *stack, *wrapper, *drag, *follow, *dismiss, *exit, *root,
                       *producer};
        reason = "Dart calculator/render ownership differs";
        uint64_t unused = 0;
        if (c.calls(*drag, normal->begin).size() != 2 ||
            !one_call(c, *drag, *wrapper, unused) || !one_call(c, *wrapper, *stack, unused) ||
            !one_call(c, *drag, *follow, p.follow_return) ||
            !one_call(c, *root, *drag, p.drag_return) ||
            !one_call(c, *root, *dismiss, p.dismiss_return))
            return false;
        const auto exits = c.calls(*dismiss, exit->begin);
        if (exits.size() != 2) return false;
        std::transform(exits.begin(), exits.end(), p.exit_returns.begin(),
                       [](auto pc) { return pc + 4; });
        reason = "Dart frame roots differ";
        p.state_slot = state_slot(c, *follow);
        if (!slot(p.state_slot) || p.state_slot != state_slot(c, *exit) ||
            p.state_slot != state_slot(c, *drag) || p.state_slot != state_slot(c, *dismiss))
            return false;
        auto raw = unique(c, {drag->begin, drag->begin + 48}, [&](auto pc) {
            return memory(c.word(pc), 0xfc000000, 29, 0);
        });
        if (!raw || !slot(p.drag_raw_slot = displacement(c.word(*raw)))) return false;

        // Decode the receiver layout from the leaf calculator, then prove its
        // consumers use that same layout. No field or pool offset is a constant.
        reason = "Dart transform field layout differs";
        std::vector<int32_t> stores;
        for (auto pc = stack->begin; pc < stack->end; pc += 4) {
            const auto w = c.word(pc);
            if ((w & 0xffe00fe0) == 0xfc000020) stores.push_back(displacement(w));
        }
        if (stores.size() != 3 || stores[1] != stores[0] + 8 || stores[2] != stores[1] + 8)
            return false;
        p.scale_field = stores[0];
        p.y_field = stores[1];
        p.alpha_field = stores[2];
        if (!field(p.scale_field) || !field(p.y_field) || !field(p.alpha_field)) return false;
        reason = "Dart swipe receiver differs";
        const auto receiver = unique(c, *follow, [&](auto pc) {
            return memory(c.word(pc), 0xfc400000, 1, 1) && displacement(c.word(pc)) == p.y_field &&
                   c.word(pc - 4) == 0x8b1c8021 && memory(c.word(pc - 8), 0xb8400000, 0, 1);
        });
        if (!receiver || !field(p.swipe_field = displacement(c.word(*receiver - 8)))) return false;
        reason = "Dart height/enum layout differs";
        const auto height = unique(c, *wrapper, [&](auto pc) {
            return memory(c.word(pc), 0xb8400000, 1, 2) && c.word(pc + 4) == 0x8b1c8042;
        });
        if (!height || !field(p.height_field = displacement(c.word(*height)))) return false;
        const auto double_payload = unique(c, *wrapper, [&](auto pc) {
            return memory(c.word(pc), 0xfc400000, 0, 1);
        });
        if (!double_payload || !field(p.double_field = displacement(c.word(*double_payload))))
            return false;
        const auto enum_read = unique(c, *dismiss, [&](auto pc) {
            return memory(c.word(pc), 0xf8400000, 0, 1) && c.word(pc + 4) == 0xf100083f;
        });
        if (!enum_read || !field(p.enum_index = displacement(c.word(*enum_read)))) return false;
        const auto widget = unique(c, {producer->begin, producer->begin + 128}, [&](auto pc) {
            return memory(c.word(pc), 0xb8400000, 0, 1) && c.word(pc + 4) == 0x8b1c8021 &&
                   c.word(pc + 8) == 0x6b16003f;
        });
        if (!widget || !field(p.widget_field = displacement(c.word(*widget)))) return false;
        const auto type = unique(c, {producer->begin, producer->begin + 128}, [&](auto pc) {
            return memory(c.word(pc), 0xb8400000, 1, 2) && c.word(pc + 4) == 0x8b1c8042;
        });
        if (!type || !field(p.type_field = displacement(c.word(*type)))) return false;
        reason = "Dart producer/consumer field relationship differs";
        // Repeated reads must agree, rather than accepting masked unrelated fields.
        unsigned swipe_reads = 0, scalar_reads = 0, normal_stores = 0, height_reads = 0;
        for (auto pc = exit->begin; pc < exit->end; pc += 4) {
            const auto w = c.word(pc);
            if (memory(w, 0xb8400000, 4, 1) && displacement(w) == p.swipe_field) ++swipe_reads;
            if (memory(w, 0xb8400000, 4, 1) && displacement(w) == p.height_field &&
                c.word(pc + 4) == 0x8b1c8021)
                ++height_reads;
            if ((memory(w, 0xfc400000, 1, 3) && displacement(w) == p.scale_field) ||
                (memory(w, 0xfc400000, 1, 4) && displacement(w) == p.alpha_field) ||
                (memory(w, 0xfc400000, 1, 5) && displacement(w) == p.y_field))
                ++scalar_reads;
        }
        for (auto pc = normal->begin; pc < normal->end; pc += 4) {
            const auto w = c.word(pc);
            // Ignore fresh boxed doubles: their payload has the same +7 offset.
            // Receiver aliases must come from the calculator's saved X1 root.
            const auto receiver_slot = state_slot(c, *normal);
            if ((memory(w, 0xfc000000, 0, 0) && displacement(w) == p.scale_field &&
                 memory(c.word(pc - 8), 0xf8400000, 29, 0) &&
                 displacement(c.word(pc - 8)) == receiver_slot) ||
                (memory(w, 0xfc000000, 0, 2) && displacement(w) == p.y_field) ||
                (memory(w, 0xfc000000, 1, 0) && displacement(w) == p.alpha_field &&
                 memory(c.word(pc - 4), 0xf8400000, 29, 1) &&
                 displacement(c.word(pc - 4)) == receiver_slot))
                ++normal_stores;
        }
        if (swipe_reads != 1 || scalar_reads != 3 || normal_stores != 3 || height_reads != 1)
            return false;

        reason = "Dart rendering consumer or matrix relationship differs";
        const auto fy = *receiver + 4;
        if (!memory(c.word(fy), 0xf8400000, 29, 1) || c.word(fy + 4) != 0x6e201c00 ||
            c.word(fy + 8) != 0x6e221c42 || !bl(c.word(fy + 12)))
            return false;
        const auto matrix_translate = call_target(c.word(fy + 12), fy + 12);
        const auto ey = unique(c, *exit, [&](auto pc) {
            return memory(c.word(pc), 0xf8400000, 29, 1) && c.word(pc + 4) == 0x4ea31c61 &&
                   c.word(pc + 8) == 0x6e201c00 && bl(c.word(pc + 12)) &&
                   call_target(c.word(pc + 12), pc + 12) == matrix_translate;
        });
        std::vector<uint64_t> boxes;
        for (auto pc = follow->begin; pc < follow->end; pc += 4)
            if ((memory(c.word(pc), 0xfc000000, 3, 0) || memory(c.word(pc), 0xfc000000, 1, 0)) &&
                displacement(c.word(pc)) == p.scale_field)
                boxes.push_back(pc);
        const auto es = unique(c, *exit, [&](auto pc) {
            return memory(c.word(pc), 0xfc000000, 3, 0) &&
                   displacement(c.word(pc)) == p.scale_field;
        });
        const auto ea = unique(c, *exit, [&](auto pc) {
            return memory(c.word(pc), 0xfc000000, 1, 2) &&
                   displacement(c.word(pc)) == p.scale_field;
        });
        if (!ey || !es || !ea || boxes.size() != 2) return false;
        // Both helpers feed the same matrix scale callee after boxing the scalar.
        if (!bl(c.word(boxes[0] + 12)) || !bl(c.word(*es + 12)) ||
            call_target(c.word(boxes[0] + 12), boxes[0] + 12) !=
            call_target(c.word(*es + 12), *es + 12))
            return false;
        const auto sy = unique(c, *drag, [&](auto pc) {
            return memory(c.word(pc), 0xfc000000, 0, 0) && displacement(c.word(pc)) == p.y_field &&
                   memory(c.word(pc - 8), 0xf8000000, 0, 31) &&
                   displacement(c.word(pc - 8)) == p.scale_field &&
                   memory(c.word(pc - 4), 0xfc400000, 29, 0);
        });
        const auto stack_scale = [&](F f) {
            return unique(c, f, [&](auto pc) {
                return memory(c.word(pc), 0xfc000000, 0, 0) &&
                       memory(c.word(pc - 4), 0xfc400000, 29, 0) &&
                       memory(c.word(pc + 4), 0xf8000000, 0, 31);
            });
        };
        const auto ss = stack_scale(*drag), ses = stack_scale(*dismiss);
        if (!sy || !ss || !ses || displacement(c.word(*ss)) != displacement(c.word(*ses)))
            return false;
        const std::array<uint64_t, 9> addresses{fy, boxes[0], boxes[1], *sy, *ss, *ey, *es, *ea,
                                                *ses};
        const std::array<RecentAction, 9> actions{RecentAction::FollowY, RecentAction::FollowScale,
                                                  RecentAction::FollowAlpha, RecentAction::StackY,
                                                  RecentAction::StackScale,
                                                  RecentAction::ExitY, RecentAction::ExitScale,
                                                  RecentAction::ExitAlpha,
                                                  RecentAction::StackExitScale};
        for (size_t i = 0; i < addresses.size(); ++i) {
            if (std::count(addresses.begin(), addresses.end(), addresses[i]) != 1) return false;
            p.sites[i] = {addresses[i], c.word(addresses[i]), actions[i]};
        }
        reason = "Dart release scale/velocity fallback missing or ambiguous";
        if (!release_threshold(image, c, p)) return false;
        reason = "Dart widget/type fields disagree across dismissal and release";
        if (!verify_layout(c, *producer, p)) return false;
        out = std::move(p);
        reason = nullptr;
        return true;
    }
}
