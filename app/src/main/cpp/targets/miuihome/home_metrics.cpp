#include "home_metrics.h"
#include "core/memory_reader.h"
#include <cmath>

namespace mihelper {
    bool read_home_metrics(const Image &image, const HomeMetricsPlan &plan, uint32_t &width,
                           float &density) {
        width = 0;
        density = 0;
        MemoryReader reader;
        uint32_t state = UINT32_MAX;
        uintptr_t runtime = 0;
        if (!image.contains(image.bias + plan.ready_guard, sizeof(state)) ||
            !image.contains(image.bias + plan.runtime_slot, sizeof(runtime)) ||
            !reader.read(image.bias + plan.ready_guard, &state, sizeof(state)) || state != 0 ||
            !reader.read(image.bias + plan.runtime_slot, &runtime, sizeof(runtime)) || !runtime)
            return false;
        std::array<uintptr_t, HomeMetricsPlan::Count> functions{};
        for (size_t i = 0; i < functions.size(); ++i)
            if (!image.contains(image.bias + plan.slots[i], sizeof(uintptr_t)) ||
                !reader.read(image.bias + plan.slots[i], &functions[i], sizeof(uintptr_t)) ||
                !functions[i])
                return false;
        using Get = void *(*)(void *);
        using Drop = void (*)(void *);
        const auto context = reinterpret_cast<Get>(functions[HomeMetricsPlan::Context])(
                reinterpret_cast<void *>(runtime));
        if (!context) return false;
        const auto configuration = reinterpret_cast<Get>(functions[HomeMetricsPlan::Configuration])(
                context);
        if (!configuration) return false;
        const auto metrics = reinterpret_cast<Get>(functions[HomeMetricsPlan::Metrics])(
                configuration);
        if (metrics) {
            const auto w = reinterpret_cast<int32_t (*)(void *)>(functions[HomeMetricsPlan::Width])(
                    metrics);
            const auto d = reinterpret_cast<float (*)(void *)>(functions[HomeMetricsPlan::Density])(
                    metrics);
            if (w > 0 && w <= 65536 && std::isfinite(d) && d > 0 && d <= 16) {
                width = uint32_t(w);
                density = d;
            }
            reinterpret_cast<Drop>(functions[HomeMetricsPlan::DropMetrics])(metrics);
        }
        reinterpret_cast<Drop>(functions[HomeMetricsPlan::DropConfiguration])(configuration);
        return width != 0;
    }
}
