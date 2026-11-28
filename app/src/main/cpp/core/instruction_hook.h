#pragma once

#include "core/image.h"
#include "core/native_context.h"
#include "entry/native_api.h"
#include <atomic>

namespace mihelper {
// Install on the control worker. Callback/data/handle live for the process.
// Runtime toggles gate callbacks without unmapping live trampolines. Features
// admit their ELF profile; each site additionally verifies its own opcode.
    class InstructionHook {
    public:
        InstructionHook() = default;

        InstructionHook(const InstructionHook &) = delete;

        InstructionHook &operator=(const InstructionHook &) = delete;

        bool install(const Image &image, uintptr_t offset, uint32_t expected,
                     InstructionCallback callback, void *data, const NativeApiEntries *api,
                     bool require_single_instruction = false);

        bool installed() const { return stub_ != nullptr; }

        void set_enabled(bool enabled) { enabled_.store(enabled, std::memory_order_release); }

    private:
        static void dispatch(shadowhook_cpu_context_t *context, void *data);

        void *stub_ = nullptr;
        uintptr_t address_ = 0;
        InstructionCallback callback_ = nullptr;
        void *data_ = nullptr;
        bool single_instruction_ = false;
        std::atomic_bool enabled_{false};
    };
}
