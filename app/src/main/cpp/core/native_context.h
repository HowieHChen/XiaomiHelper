#pragma once

#include <cstdint>
#include <cstring>
#include <shadowhook.h>

namespace mihelper {
// ARM64 view. W writes zero-extend. SP/PC are read-only: intercept cannot
// redirect execution by changing PC. Other registers follow the pinned ABI.
    class NativeContext {
    public:
        explicit NativeContext(shadowhook_cpu_context_t &context) : context_(context) {}

        [[nodiscard]] uint64_t x(unsigned index) const { return context_.regs[index]; }

        [[nodiscard]] uint32_t w(unsigned index) const { return static_cast<uint32_t>(x(index)); }

        void set_x(unsigned index, uint64_t value) { context_.regs[index] = value; }

        void set_w(unsigned index, uint32_t value) { set_x(index, value); }

        [[nodiscard]] uintptr_t lr() const { return x(30); }

        [[nodiscard]] uintptr_t pc() const { return context_.pc; }

        [[nodiscard]] uintptr_t sp() const { return context_.sp; }

        [[nodiscard]] double d(unsigned index) const {
            double value;
            std::memcpy(&value, &context_.vregs[index], sizeof(value));
            return value;
        }

        // Change only the requested low lane of the saved SIMD context.
        void set_d(unsigned index, double value) {
            std::memcpy(&context_.vregs[index], &value, sizeof(value));
        }

        [[nodiscard]] float s(unsigned index) const {
            float value;
            std::memcpy(&value, &context_.vregs[index], sizeof(value));
            return value;
        }

        void set_s(unsigned index, float value) {
            std::memcpy(&context_.vregs[index], &value, sizeof(value));
        }

    private:
        shadowhook_cpu_context_t &context_;
    };

    using InstructionCallback = void (*)(NativeContext &, void *);

}
