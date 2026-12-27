#include "line_gesture.h"
#include "../home_runtime.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/line_gesture_resolver.h"

namespace mihelper {
    namespace {
        constexpr uint64_t ns_per_ms = 1000000;
        constexpr unsigned action_bits = 4;
        constexpr unsigned policy_bits = 2 * action_bits;
        constexpr unsigned disabled = 11;
        constexpr uint64_t long_press_pair_ms = 250;

        std::atomic<uint64_t> policy{0};
        std::atomic<uint64_t> last_long_press{0};
        LineGesturePlan plan{};
        InstructionHook hook;
        uintptr_t image_bias;

        struct Frame {
            uintptr_t caller;
            uintptr_t link;
        };

        bool read_frame(uintptr_t pointer, uintptr_t sp, Frame &frame) {
            // The resolver checks Dart's X15/X29 frame prologues. Read only
            // saved words from the current stack.
            if (!sp || (pointer & 7) || pointer < sp || pointer - sp >= 4096)
                return false;
            std::memcpy(&frame, reinterpret_cast<const void *>(pointer), sizeof(frame));
            return true;
        }

        template<class T>
        T dart_word(uintptr_t address) {
            T value;
            std::memcpy(&value, reinterpret_cast<const void *>(address), sizeof(value));
            return value;
        }

        bool bridge_long_press(const NativeContext &context, uintptr_t fp, uintptr_t sp) {
            const auto slot = fp + plan.action_trigger_slot;
            if (slot < sp || slot >= fp || !context.x(27)) return false;
            const auto trigger = dart_word<uintptr_t>(slot);
            const auto canonical = dart_word<uintptr_t>(context.x(27) + plan.long_press_pool_slot);
            const auto heap = uint32_t(context.x(28));
            if ((trigger & 7) != 1 || (canonical & 7) != 1 ||
                trigger >> 32 != heap || canonical >> 32 != heap)
                return false;

            // The Rust bridge decodes its own Dart String. Compare against the
            // isolate's canonical long-press string without retaining heap refs.
            static constexpr std::string_view expected = "NavLongPress";
            constexpr uint32_t smi_length = expected.size() * 2;
            const auto matches_text = [](uintptr_t ptr) {
                return dart_word<uint32_t>(ptr + 7) == smi_length &&
                       std::memcmp(reinterpret_cast<const void *>(ptr + 15),
                                   expected.data(), expected.size()) == 0;
            };
            const auto class_id = [](uintptr_t ptr) {
                return (dart_word<uint64_t>(ptr - 1) >> 12) & 0xfffff;
            };
            return class_id(trigger) == class_id(canonical) && matches_text(canonical) &&
                   (trigger == canonical || matches_text(trigger));
        }

        bool dispatch_action(unsigned kind, unsigned selected, bool bridge, uint64_t now,
                             uint64_t expires) {
            if (!selected) return false;
            if (selected == disabled) return true;
            if (kind == 0 || !plan.bridge_return) return queue_home_gesture(kind, selected, expires);

            // The two recognizers can report the same hold at different
            // thresholds. Pair only opposite routes and the same preference.
            constexpr unsigned route_bit = 1;
            constexpr unsigned timing_shift = action_bits + route_bit;
            const auto now_ms = now / ns_per_ms;
            const auto previous = last_long_press.load(std::memory_order_relaxed);
            const auto previous_ms = previous >> timing_shift;
            if ((previous & 1) != unsigned(bridge) &&
                ((previous >> route_bit) & 15) == selected && now_ms >= previous_ms &&
                now_ms - previous_ms <= long_press_pair_ms)
                return true;
            if (!queue_home_gesture(kind, selected, expires)) return false;
            last_long_press.store((now_ms << timing_shift) | (selected << route_bit) | bridge,
                                  std::memory_order_relaxed);
            return true;
        }

        void replace_action(NativeContext &context, void *) {
            const auto current = policy.load(std::memory_order_acquire);
            const auto now = monotonic_ns();
            if (!current || !now || now / ns_per_ms >= current >> policy_bits) return;

            const auto unlocked = context.x(22) + 0x30;
            if (context.x(plan.gate_register) != unlocked) return;
            const auto sp = context.x(15);
            const auto fp = context.x(29);
            Frame action{};
            if (!read_frame(fp, sp, action)) return;
            const bool bridge = plan.bridge_return && action.link == image_bias + plan.bridge_return;
            unsigned kind = 1;
            if (bridge) {
                if (!((current >> action_bits) & 15) || !bridge_long_press(context, fp, sp)) return;
            } else {
                Frame activate{};
                if ((action.link != image_bias + plan.action_returns[0] &&
                     action.link != image_bias + plan.action_returns[1]) ||
                    action.caller <= fp || !read_frame(action.caller, sp, activate))
                    return;
                if (activate.link == image_bias + plan.gesture_returns[0]) kind = 0;
                else if (activate.link != image_bias + plan.gesture_returns[1]) return;
            }
            const auto selected = unsigned(current >> (kind * action_bits)) & 15;
            if (dispatch_action(kind, selected, bridge, now, (current >> policy_bits) * ns_per_ms)) {
                // Reuse the stock async early return for this invocation.
                context.set_x(plan.gate_register, context.x(22) + 0x20);
            }
        }
    }

    bool prepare_line_gesture(const resolve::ElfSnapshot &snapshot) {
        return resolve_line_gesture(snapshot, plan);
    }

    bool install_line_gesture(const Image &image, const resolve::ElfSnapshot &snapshot,
                              const NativeApiEntries *api) {
        if (!snapshot.matches_live_code(image, plan.evidence)) return false;
        image_bias = image.bias;
        const auto word = snapshot.word(plan.stock_gate);
        if (!word || !hook.install(image, plan.stock_gate, *word, replace_action, nullptr, api, true))
            return false;
        return true;
    }

    void update_line_gesture(unsigned double_tap, unsigned long_press, uint64_t expires) {
        const auto actions = double_tap | (long_press << action_bits);
        if (((policy.load(std::memory_order_relaxed) >> action_bits) & 15) != long_press)
            last_long_press.store(0, std::memory_order_relaxed);
        policy.store(actions ? ((expires / ns_per_ms) << policy_bits) | actions : 0,
                     std::memory_order_release);
    }
}
