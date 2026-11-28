#pragma once

#include <cstddef>
#include <cstdint>

namespace mihelper {
// Fault-reporting reads of this process only. Prefer process_vm_readv; remember
// syscall failure and fall back to a private pipe for this reader lifetime.
// The fallback uses bounded, nonblocking pipe writes for kernel copy_from_user
// validation, then drains the bytes into the caller's destination. No signal
// handler, ptrace, SELinux policy change, or proc memory file is needed.
    class MemoryReader {
    public:
        MemoryReader() = default;

        ~MemoryReader();

        MemoryReader(const MemoryReader &) = delete;

        MemoryReader &operator=(const MemoryReader &) = delete;

        bool read(uintptr_t address, void *destination, size_t size);

        [[nodiscard]] int error() const { return error_; }

        [[nodiscard]] int vm_error() const { return vm_error_; }

        [[nodiscard]] uintptr_t failed_address() const { return failed_address_; }

        [[nodiscard]] bool uses_pipe() const { return pipe_selected_; }

    private:
        bool open_pipe();

        bool read_pipe(uintptr_t address, void *destination, size_t size);

        bool vm_failed_ = false;
        int pipe_[2] = {-1, -1};
        int error_ = 0, vm_error_ = 0;
        uintptr_t failed_address_ = 0;
        bool pipe_selected_ = false;
    };
}
