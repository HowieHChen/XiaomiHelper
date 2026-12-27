#include "quick_switch.h"
#include "back_patches.h"
#include "core/instruction_hook.h"
#include <cmath>

namespace mihelper {
    namespace {
#include "quick_switch_icons.h"
        static_assert(std::size(icons) == 13);

        InstructionHook draw_hook, dimensions_hook, inset_hook, extent_hooks[4];
        std::atomic_bool geometry_ready{false};
        constexpr float icon_scale = 0.75f;
        constexpr float square_dp = 36.f;

        struct ExtentRegisters {
            unsigned width, height;
            float limit = 1024.f; // Cached extents use half the animation target size.
        };
        ExtentRegisters target{15, 14, 2048.f};
        ExtentRegisters extents[] = {{9, 10}, {1, 2}, {2, 0}, {10, 12}};

        void square_extents(NativeContext &ctx, void *data) {
            if (!geometry_ready.load(std::memory_order_acquire) || !quick_switch_icon_action())
                return;
            const auto regs = *static_cast<ExtentRegisters *>(data);
            const auto size = ctx.s(regs.width) * (square_dp / 24.f);
            if (!(size > 0 && size < regs.limit))
                return;
            ctx.set_s(regs.width, size);
            ctx.set_s(regs.height, size);
        }

        void square_inset(NativeContext &ctx, void *) {
            if (geometry_ready.load(std::memory_order_acquire) && quick_switch_icon_action())
                ctx.set_s(0, ctx.s(0) * (square_dp / 24.f));
        }

        void square_background(NativeContext &ctx) {
            if (!quick_switch_icon_action())
                return;
            const float cx = (ctx.s(0) + ctx.s(2)) * 0.5f;
            const float cy = (ctx.s(1) + ctx.s(3)) * 0.5f;
            const float half = (ctx.s(2) - ctx.s(0)) * (square_dp / 48.f);
            if (!(half > 0 && half < 1024))
                return;
            ctx.set_s(0, cx - half);
            ctx.set_s(1, cy - half);
            ctx.set_s(2, cx + half);
            ctx.set_s(3, cy + half);
        }

        struct Renderer {
            uintptr_t bias;
            QuickSwitchPlan plan;

            template <typename Function> Function fn(QuickSwitchPlan::PathOp op) const {
                return reinterpret_cast<Function>(bias + plan.paths[op]);
            }
        } renderer;

        bool draw(const NativeContext &ctx, unsigned reg, unsigned action) {
            // The loop reads three top coordinates from this stack array.
            // The first and last bounds already include the current animation.
            const auto tops = ctx.x(reg);
            if (!ctx.sp() || tops < ctx.sp() || tops - ctx.sp() > 4096 || (tops & 3) || !ctx.x(0) ||
                !ctx.x(1))
                return false;
            float y[3];
            std::memcpy(y, reinterpret_cast<const void *>(tops), sizeof(y));
            const float width = ctx.s(2) - ctx.s(0);
            const float height = y[2] - y[0] + width;
            if (!(width > 0 && y[0] == ctx.s(1) && y[0] < y[1] && y[1] < y[2] && height < 2048 &&
                  std::isfinite(ctx.s(0))))
                return false;
            const float size = height * icon_scale;
            const float scale = size / 28.f;
            const float left = ctx.s(0) + (width - size) / 2;
            const float top = y[0] + (height - size) / 2;
            using P = QuickSwitchPlan;
            using Point = void (*)(void *, float, float);
            using Cubic = void (*)(void *, float, float, float, float, float, float);
            using Unary = void (*)(void *);
            auto *path = renderer.fn<void *(*)()>(P::New)();
            if (!path)
                return false;
            for (const auto &cmd : icons[action]) {
                const auto x = [&](unsigned i) { return left + scale * cmd.points[i]; };
                const auto yy = [&](unsigned i) { return top + scale * cmd.points[i]; };
                switch (cmd.op) {
                case 'M':
                    renderer.fn<Point>(P::Move)(path, x(0), yy(1));
                    break;
                case 'L':
                    renderer.fn<Point>(P::Line)(path, x(0), yy(1));
                    break;
                case 'C':
                    renderer.fn<Cubic>(P::Cubic)(path, x(0), yy(1), x(2), yy(3), x(4), yy(5));
                    break;
                case 'Z':
                    renderer.fn<Unary>(P::Close)(path);
                    break;
                }
            }
            renderer.fn<void (*)(uintptr_t, void *, uintptr_t)>(P::Draw)(ctx.x(0), path, ctx.x(1));
            renderer.fn<Unary>(P::Drop)(path);
            return true;
        }

        __attribute__((noinline)) void skip_dot() {
        }

        void replace_dots(NativeContext &ctx, void *) {
            const auto lr = ctx.lr() - renderer.bias;
            const auto &p = renderer.plan;
            if (lr == p.background_return)
                return square_background(ctx);
            if (lr != p.returns[0] && lr != p.returns[1])
                return;
            if (ctx.x(19) != 4)
                return;
            const auto action = quick_switch_icon_action();
            if (!action || action >= std::size(icons) || !draw(ctx, p.tops[lr == p.returns[1]], action))
                return;
            // Both verified loops advance X19 before BL and compare it with
            // 12 immediately afterwards. Finish this loop in the same frame.
            ctx.set_x(19, 12);
            ctx.set_x(17, reinterpret_cast<uintptr_t>(skip_dot));
        }
    } // namespace

    bool install_quick_switch_icon(const Image &image, const NativeApiEntries *api,
                                   const QuickSwitchPlan &plan) {
        if (!dimensions_hook.install(image, plan.dimensions, 0x1e202168, square_extents, &target,
                                     api, true))
            return false;
        dimensions_patch.record(image.bias + plan.dimensions, 0x1e202168);
        if (!inset_hook.install(image, plan.inset, 0x1e204008, square_inset, nullptr, api, true))
            return false;
        inset_patch.record(image.bias + plan.inset, 0x1e204008);
        for (unsigned i = 0; i < plan.extents.size(); ++i) {
            const auto opcode = i == 2 ? 0x1e2a3800u : 0xaa1303e0u;
            if (!extent_hooks[i].install(image, plan.extents[i], opcode, square_extents, &extents[i],
                                         api, true))
                return false;
        }
        // Install the shared canvas interceptor last so failed geometry hooks
        // leave the stock renderer alone, including unrelated round rects.
        renderer = {image.bias, plan};
        if (!draw_hook.install(image, plan.draw_branch, 0xd61f0220, replace_dots, nullptr, api, true))
            return false;
        geometry_ready.store(true, std::memory_order_release);
        return true;
    }
} // namespace mihelper
