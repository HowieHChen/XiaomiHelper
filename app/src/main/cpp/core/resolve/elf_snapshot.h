#pragma once

#include "core/image.h"
#include <optional>
#include <span>
#include <string_view>
#include <vector>

namespace mihelper::resolve {
    struct Function {
        uint64_t begin, end;
    };

    // Read-only view of a range already checked against executable PT_LOAD.
    // Callers keep each 4-byte read inside the range by construction.
    class ExecutableWords {
    public:
        uint32_t word(uint64_t address) const {
            uint32_t value;
            __builtin_memcpy(&value, bytes_ + (address - begin_), sizeof(value));
            return value;
        }

    private:
        friend struct ElfSnapshot;
        ExecutableWords(const unsigned char *bytes, uint64_t begin) : bytes_(bytes), begin_(begin) {}
        const unsigned char *bytes_;
        uint64_t begin_;
    };

// Immutable virtual-address snapshot. All reads are bounded by PT_LOAD filesz,
// not merely by the allocated vector (holes and BSS are not source code).
    struct ElfSnapshot {
        std::vector<unsigned char> bytes;
        std::vector<Elf64_Phdr> headers;
        uint64_t load_bias = 0;

        bool contains(uint64_t address, size_t size, uint32_t flags = PF_R) const;

        template<class T>
        bool read(uint64_t address, T &out, uint32_t flags = PF_R) const {
            if (!contains(address, sizeof(T), flags)) return false;
            __builtin_memcpy(&out, bytes.data() + address, sizeof(T));
            return true;
        }

        std::optional<uint32_t> word(uint64_t address) const;

        bool matches_live_code(const Image &image, std::span<const Function> ranges) const;

        std::optional<ExecutableWords> executable_words(Function range) const {
            if (range.begin % 4 || range.end <= range.begin ||
                !contains(range.begin, range.end - range.begin, PF_R | PF_X))
                return {};
            return ExecutableWords(bytes.data() + range.begin, range.begin);
        }

        std::optional<uint64_t> unique_literal(std::string_view text) const;

        std::optional<uint64_t> import_slot(std::string_view name) const;

        bool functions(std::vector<Function> &out) const;
    };

// Development/test file input does not execute the target.
    bool snapshot_file(std::span<const unsigned char> file, ElfSnapshot &out);

    struct SnapshotReadDiagnostics {
        const char *stage = "snapshot image bounds";
        int error = 0, vm_error = 0;
        uintptr_t address = 0;
        bool used_pipe = false, retryable = false;
    };

// Worker only. Fault-reporting process_vm_readv/kernel-pipe reader; no direct target
// dereferences, signal handlers or target execution. Diagnostics are optional.
    bool snapshot_live(const Image &image, ElfSnapshot &out,
                       SnapshotReadDiagnostics *diagnostics = nullptr);
}
