#include "remove_hotseat_limit.h"
#include "core/clock.h"
#include "core/instruction_hook.h"
#include "targets/miuihome/resolvers/hotseat_limit_resolver.h"
#include <cmath>

namespace mihelper {
    namespace {
        constexpr uint64_t capacity = 99;
        HotseatLimitPlan plan{};
        std::array<InstructionHook, 2> capacity_hooks;
        InstructionHook overflow_hook, drag_position_mode, drag_position_gap, drag_seat_gap;
        std::array<uintptr_t, 2> position_returns{};
        std::atomic<uint64_t> lease{0};
        std::atomic<uint64_t> stock_capacity{0};

        bool enabled() {
            const auto expires = lease.load(std::memory_order_acquire);
            if (!expires) return false;
            const auto now = monotonic_ns();
            return now && now < expires;
        }

        bool dart_frame(uintptr_t fp, uintptr_t sp, size_t bytes_below) {
            return sp && !(fp & 7) && fp >= sp && fp - sp >= bytes_below && fp - sp <= 4096;
        }

        uint64_t read_word(uintptr_t address) {
            uint64_t result;
            std::memcpy(&result, reinterpret_cast<const void *>(address), sizeof(result));
            return result;
        }

        void admission_or_position_count(NativeContext &context, void *) {
            const auto stock = context.x(0);
            if (!stock || stock >= capacity || !enabled()) return;
            stock_capacity.store(stock, std::memory_order_relaxed);
            const auto fp = context.x(29), sp = context.x(15);
            if (!dart_frame(fp, sp, 0)) return;
            const auto ret = read_word(fp + 8); // X30 has been used by the getter's own BL.
            if (ret == position_returns[0] || ret == position_returns[1]) {
                const auto outer = read_word(fp);
                if (!dart_frame(outer, fp, 16 - plan.position_count_slot)) return;
                const auto count = read_word(outer + plan.position_count_slot);
                // Both the branch threshold and the divisor receive the count.
                // The host then performs its normal equal-width calculation.
                if (count > stock && count <= capacity) context.set_x(0, count);
                return;
            }
            context.set_x(0, capacity);
        }

        void raise_fixed_capacity(NativeContext &context, void *) {
            const auto stock = context.x(0);
            if (stock > 0 && stock < capacity && enabled()) context.set_x(0, capacity);
        }

        bool distribute_drag(const NativeContext &ctx, unsigned reg) {
            if (!enabled()) return false;
            const auto controller = ctx.x(reg), heap = ctx.x(28) << 32;
            if ((controller & 7) != 1 || controller < heap ||
                controller - heap > UINT32_MAX - uint32_t(plan.screen_width) - sizeof(double))
                return false;
            const auto count = read_word(controller + plan.item_count);
            if (count <= stock_capacity.load(std::memory_order_relaxed) || count > capacity)
                return false;
            double width;
            std::memcpy(&width, reinterpret_cast<const void *>(controller + plan.screen_width),
                        sizeof(width));
            return std::isfinite(width) && width > 0;
        }

        void use_distributed_drag_position(NativeContext &ctx, void *) {
            if (distribute_drag(ctx, 2)) ctx.set_x(3, 3);
        }

        void use_distributed_position_gap(NativeContext &ctx, void *) {
            // Keep the gap from the host's width/count calculation so the
            // drag pitch agrees with calculatePositionX for an overfull row.
            if (distribute_drag(ctx, 2)) ctx.set_d(0, ctx.d(1));
        }

        void use_distributed_seat_gap(NativeContext &ctx, void *) {
            if (distribute_drag(ctx, 1)) ctx.set_d(0, ctx.d(1));
        }

        void keep_fixed_items(NativeContext &context, void *) {
            const auto count = context.x(3);
            // Within the enlarged limit, use the original early return. X3 is
            // dead there, and the actual list and its length are untouched.
            if (count > plan.stock_overflow_limit && count <= capacity && enabled())
                context.set_x(3, plan.stock_overflow_limit);
        }
    }

    bool prepare_hotseat_limit(const resolve::ElfSnapshot &snapshot) {
        return resolve_hotseat_limit(snapshot, plan);
    }

    bool install_hotseat_limit(const Image &image, const resolve::ElfSnapshot &snapshot,
                               const NativeApiEntries *api) {
        if (!snapshot.matches_live_code(image, plan.evidence)) return false;
        for (size_t i = 0; i < position_returns.size(); ++i) {
            if (plan.position_returns[i] > UINTPTR_MAX - image.bias) return false;
            position_returns[i] = image.bias + plan.position_returns[i];
        }
        stock_capacity.store(plan.stock_capacity, std::memory_order_relaxed);
        const auto install = [&](InstructionHook &hook, uint64_t site, InstructionCallback callback) {
            const auto word = snapshot.word(site);
            return word && hook.install(image, site, *word, callback, nullptr, api, true);
        };
        if (!install(drag_position_mode, plan.drag_position_mode, use_distributed_drag_position) ||
            !install(drag_position_gap, plan.drag_position_gap, use_distributed_position_gap) ||
            !install(drag_seat_gap, plan.drag_seat_gap, use_distributed_seat_gap))
            return false;
        for (size_t i = 0; i < capacity_hooks.size(); ++i) {
            if (!install(capacity_hooks[i], plan.capacity_sites[i],
                         i == 0 ? admission_or_position_count : raise_fixed_capacity))
                return false;
        }
        return install(overflow_hook, plan.overflow_site, keep_fixed_items);
    }

    void update_hotseat_limit(uint64_t expires) {
        lease.store(expires, std::memory_order_release);
    }
}
