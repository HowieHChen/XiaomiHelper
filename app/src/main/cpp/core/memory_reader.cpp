#include "core/memory_reader.h"
#include <algorithm>
#include <cerrno>
#include <fcntl.h>
#include <unistd.h>
#include <sys/uio.h>

namespace mihelper {
    MemoryReader::~MemoryReader() {
        for (int fd: pipe_) if (fd >= 0) close(fd);
    }

    bool MemoryReader::open_pipe() {
        if (pipe_[0] >= 0) return true;
        if (pipe2(pipe_, O_CLOEXEC | O_NONBLOCK)) {
            error_ = errno;
            return false;
        }
        pipe_selected_ = true;
        return true;
    }

    bool MemoryReader::read_pipe(uintptr_t address, void *destination, size_t size) {
        if (!open_pipe()) return false;
        size_t done = 0;
        while (done < size) {
            // <= Linux PIPE_BUF and no outstanding bytes: no blocking/full-pipe
            // write, regardless of whether the kernel uses 4 KB or 16 KB pages.
            const size_t chunk = std::min(size - done, size_t(4096));
            ssize_t written;
            do { written = write(pipe_[1], reinterpret_cast<const void *>(address + done), chunk); }
            while (written < 0 && errno == EINTR);
            if (written != static_cast<ssize_t>(chunk)) {
                error_ = written < 0 ? errno : EFAULT;
                failed_address_ = address + done;
                // A partial faulting write may have queued bytes. Never let them
                // contaminate another read; recreate the private pipe next time.
                close(pipe_[0]);
                close(pipe_[1]);
                pipe_[0] = pipe_[1] = -1;
                return false;
            }
            size_t drained = 0;
            while (drained < chunk) {
                ssize_t n;
                do {
                    n = ::read(pipe_[0], static_cast<char *>(destination) + done + drained,
                               chunk - drained);
                } while (n < 0 && errno == EINTR);
                if (n <= 0) {
                    error_ = n < 0 ? errno : EIO;
                    failed_address_ = address + done + drained;
                    close(pipe_[0]);
                    close(pipe_[1]);
                    pipe_[0] = pipe_[1] = -1;
                    return false;
                }
                drained += size_t(n);
            }
            done += chunk;
        }
        return true;
    }

    bool MemoryReader::read(uintptr_t address, void *destination, size_t size) {
        error_ = 0;
        failed_address_ = 0;
        if (size > UINTPTR_MAX - address) {
            error_ = EOVERFLOW;
            failed_address_ = address;
            return false;
        }
        if (!size) return true;
        if (!vm_failed_) {
            size_t done = 0;
            unsigned interruptions = 0;
            while (done < size) {
                const size_t chunk = std::min(size - done, size_t(65536));
                iovec local{static_cast<char *>(destination) + done, chunk};
                iovec remote{reinterpret_cast<void *>(address + done), chunk};
                const ssize_t n = process_vm_readv(getpid(), &local, 1, &remote, 1, 0);
                if (n < 0 && errno == EINTR && ++interruptions <= 32) continue;
                if (n <= 0 || size_t(n) > chunk) {
                    vm_error_ = n < 0 ? errno : EIO;
                    vm_failed_ = true;
                    break;
                }
                done += size_t(n);
            }
            if (done == size) return true;
            // Restart the whole requested range through the pipe. A successful
            // prefix from one backend must not be spliced onto another backend.
            // No partial destination is usable when this function returns false.
        }
        return read_pipe(address, destination, size);
    }
}
