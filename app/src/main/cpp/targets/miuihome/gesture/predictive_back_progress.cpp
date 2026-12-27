#include "predictive_back_progress.h"
#include "targets/miuihome/resolvers/predictive_back_resolver.h"
#include "core/instruction_hook.h"
#include "core/clock.h"
#include "back_patches.h"
#include "core/log.h"
#include <algorithm>
#include <atomic>
#include <bit>
#include <cmath>

namespace mihelper {
    namespace {
        PredictiveBackPlan plan;
        InstructionHook hook;
        std::atomic<uint64_t> deadline{0};
        std::atomic<uint32_t> threshold_bits{0};
        uint64_t control_epoch = 0, applied_revision = 0;

        void progress(NativeContext &context, void *) {
            const uint64_t lease = deadline.load(std::memory_order_acquire);
            if (!lease) return;
            const uint64_t now = monotonic_ns();
            if (!now || now >= lease) return;
            const auto threshold = std::bit_cast<float>(
                    threshold_bits.load(std::memory_order_acquire));
            if (deadline.load(std::memory_order_acquire) != lease || !std::isfinite(threshold) ||
                threshold <= 0 ||
                context.s(plan.denominator_register) != 100.0f ||
                !std::isfinite(context.s(plan.distance_register)))
                return;
            // Only this original FDIV's denominator changes. Its following clamp and
            // event/callback remain native; arrow/hold/haptic processing has its own path.
            context.set_s(plan.denominator_register, threshold);
        }
    }

    bool prepare_predictive_back(const Image &image, const char *&reason, bool &retryable, HomeError &failure) {
        resolve::ElfSnapshot snapshot;
        resolve::SnapshotReadDiagnostics diagnostics;
        reason = "predictive live ELF read failed";
        retryable = false;
        if (!resolve::snapshot_live(image, snapshot, &diagnostics)) {
            failure = HomeError::Snapshot;
            retryable = diagnostics.retryable;
            return false;
        }
        failure = HomeError::Resolve;
        if (!resolve_predictive_back(snapshot, plan, reason)) return false;
        for (const auto f: plan.checks)
            for (auto pc = f.begin; pc < f.end; pc += 4)
                if (!image.word(pc, snapshot.word(pc).value_or(0))) {
                    failure = HomeError::Validation;
                    reason = "predictive source changed after snapshot";
                    return false;
                }
        MH_LOG(ANDROID_LOG_INFO, "MiHelper.Native",
               "PredictiveBack resolved divide=+%lx distance=S%u divisor=S%u",
               static_cast<unsigned long>(plan.divide), plan.distance_register,
               plan.denominator_register);
        return true;
    }

    bool install_predictive_back(const Image &image, const NativeApiEntries *api) {
        disable_predictive_back();
        if (!hook.install(image, plan.divide, plan.word, progress, nullptr, api, true)) return false;
        predictive_patch.record(image.bias + plan.divide, plan.word);
        return true;
    }

    bool predictive_back_metrics(const Image &image, uint32_t &width, float &density) {
        return read_home_metrics(image, plan.metrics, width, density);
    }

    void update_predictive_back(bool enabled, uint32_t width, float density,
                                uint64_t epoch, uint64_t revision, uint64_t expires) {
        disable_predictive_back();
        if (epoch < control_epoch || (epoch == control_epoch && revision < applied_revision))
            return;
        control_epoch = epoch;
        applied_revision = revision;
        if (!enabled || !width || width > 65536 || !std::isfinite(density) || density <= 0 ||
            density > 16)
            return;
        const float threshold = std::min(float(width), density * 412.0f);
        threshold_bits.store(std::bit_cast<uint32_t>(threshold), std::memory_order_release);
        deadline.store(expires, std::memory_order_release);
    }

    void disable_predictive_back() { deadline.store(0, std::memory_order_release); }
}
