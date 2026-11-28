#include "elf_snapshot.h"
#include <algorithm>
#include <cstring>
#include "core/memory_reader.h"

namespace mihelper::resolve {
    namespace {
        constexpr uint64_t kLimit = 128ULL * 1024 * 1024;

        bool elf_header(const Elf64_Ehdr &h) {
            return !std::memcmp(h.e_ident, ELFMAG, SELFMAG) && h.e_ident[EI_CLASS] == ELFCLASS64 &&
                   h.e_ident[EI_DATA] == ELFDATA2LSB && h.e_machine == EM_AARCH64 &&
                   h.e_type == ET_DYN &&
                   h.e_phentsize == sizeof(Elf64_Phdr) && h.e_phnum && h.e_phnum <= 64;
        }

        bool allocate(ElfSnapshot &s) {
            uint64_t end = 0;
            for (const auto &p: s.headers) {
                if (p.p_type != PT_LOAD) continue;
                if (p.p_filesz > p.p_memsz || p.p_vaddr > kLimit ||
                    p.p_memsz > kLimit - p.p_vaddr ||
                    !(p.p_flags & PF_R))
                    return false;
                for (const auto &q: s.headers) {
                    if (&p == &q || q.p_type != PT_LOAD) continue;
                    if (p.p_vaddr < q.p_vaddr && p.p_vaddr + p.p_filesz > q.p_vaddr) return false;
                    if (p.p_vaddr == q.p_vaddr) return false;
                }
                end = std::max<uint64_t>(end, p.p_vaddr + p.p_memsz);
            }
            if (!end || end > kLimit) return false;
            s.bytes.assign(static_cast<size_t>(end), 0);
            return true;
        }

        bool add_signed(uint64_t base, int64_t delta, uint64_t &out) {
            if (delta < 0) {
                const uint64_t distance = uint64_t(-(delta + 1)) + 1;
                if (distance > base) return false;
                out = base - distance;
            } else {
                if (uint64_t(delta) > UINT64_MAX - base) return false;
                out = base + uint64_t(delta);
            }
            return true;
        }

        struct Cursor {
            const ElfSnapshot &image;
            uint64_t at, end;

            template<class T>
            bool get(T &value) {
                if (at > end || sizeof(T) > end - at || !image.read(at, value)) return false;
                at += sizeof(T);
                return true;
            }

            bool leb(uint64_t &out, bool sign = false) {
                out = 0;
                unsigned shift = 0;
                uint8_t byte = 0;
                for (unsigned i = 0; i < 10; ++i) {
                    if (!get(byte) ||
                        (shift == 63 && (byte & 0x7e) != (sign && (byte & 1) ? 0x7e : 0)))
                        return false;
                    out |= uint64_t(byte & 0x7f) << shift;
                    shift += 7;
                    if (!(byte & 0x80)) {
                        if (sign && shift < 64 && (byte & 0x40)) out |= UINT64_MAX << shift;
                        return true;
                    }
                }
                return false;
            }

            bool encoded(uint8_t encoding, uint64_t data_base, uint64_t &out) {
                const uint64_t field = at;
                uint64_t value = 0;
                int64_t signed_value = 0;
                bool is_signed = false;
                if (encoding == 0xff || (encoding & 0x80)) return false;
                switch (encoding & 15) {
                    case 0:
                        if (!get(value)) return false;
                        break;
                    case 1:
                        if (!leb(value)) return false;
                        break;
                    case 2: {
                        uint16_t v;
                        if (!get(v)) return false;
                        value = v;
                        break;
                    }
                    case 3: {
                        uint32_t v;
                        if (!get(v)) return false;
                        value = v;
                        break;
                    }
                    case 4:
                        if (!get(value)) return false;
                        break;
                    case 9:
                        if (!leb(value, true)) return false;
                        signed_value = int64_t(value);
                        is_signed = true;
                        break;
                    case 10: {
                        int16_t v;
                        if (!get(v)) return false;
                        signed_value = v;
                        is_signed = true;
                        break;
                    }
                    case 11: {
                        int32_t v;
                        if (!get(v)) return false;
                        signed_value = v;
                        is_signed = true;
                        break;
                    }
                    case 12:
                        if (!get(signed_value)) return false;
                        is_signed = true;
                        break;
                    default:
                        return false;
                }
                uint64_t base = 0;
                switch (encoding & 0x70) {
                    case 0:
                        break;
                    case 0x10:
                        base = field;
                        break;
                    case 0x30:
                        base = data_base;
                        break;
                    default:
                        return false;
                }
                if (is_signed) return add_signed(base, signed_value, out);
                if (value > UINT64_MAX - base) return false;
                out = base + value;
                return true;
            }
        };

        bool fde_bounds(const ElfSnapshot &image, uint64_t fde, Function &out) {
            uint32_t length = 0, cie_delta = 0;
            if (!image.read(fde, length) || length < 12 || length > 65536 ||
                !image.contains(fde, uint64_t(length) + 4) || !image.read(fde + 4, cie_delta) ||
                cie_delta > fde + 4 || !cie_delta)
                return false;
            const uint64_t cie = fde + 4 - cie_delta;
            uint32_t cie_length = 0, id = 1;
            if (!image.read(cie, cie_length) || cie_length < 8 || cie_length > 4096 ||
                !image.contains(cie, uint64_t(cie_length) + 4) || !image.read(cie + 4, id) || id)
                return false;
            Cursor c{image, cie + 8, cie + 4 + cie_length};
            uint8_t version = 0;
            if (!c.get(version) || (version != 1 && version != 3 && version != 4)) return false;
            char augmentation[16]{};
            bool terminated = false;
            for (auto &character: augmentation) {
                if (!c.get(character)) return false;
                if (!character) {
                    terminated = true;
                    break;
                }
            }
            if (!terminated || (augmentation[0] && augmentation[0] != 'z')) return false;
            if (version == 4) {
                uint8_t size = 0, segment = 1;
                if (!c.get(size) || !c.get(segment) || size != 8 || segment) return false;
            }
            uint64_t value = 0;
            if (!c.leb(value) || !value || !c.leb(value, true)) return false;
            if (version == 1) {
                uint8_t reg;
                if (!c.get(reg) || reg != 30) return false;
            } else if (!c.leb(value) || value != 30) return false;
            uint8_t pointer_encoding = 0;
            if (augmentation[0] == 'z') {
                uint64_t size = 0;
                if (!c.leb(size) || size > c.end - c.at) return false;
                c.end = c.at + size;
                for (size_t i = 1; augmentation[i]; ++i) {
                    if (augmentation[i] == 'R') { if (!c.get(pointer_encoding)) return false; }
                    else if (augmentation[i] == 'L') {
                        uint8_t ignored;
                        if (!c.get(ignored)) return false;
                    } else if (augmentation[i] == 'P') {
                        uint8_t encoding;
                        if (!c.get(encoding) || !c.encoded(encoding & 0x7f, 0, value)) return false;
                    } else if (augmentation[i] != 'S') return false;
                }
            }
            Cursor f{image, fde + 8, fde + 4 + length};
            uint64_t start = 0, size = 0;
            if (!f.encoded(pointer_encoding, 0, start) ||
                !f.encoded(pointer_encoding & 15, 0, size) ||
                !size || !image.contains(start, size, PF_R | PF_X))
                return false;
            out = {start, start + size};
            return true;
        }
    }

    bool ElfSnapshot::contains(uint64_t address, size_t size, uint32_t flags) const {
        if (address > bytes.size() || size > bytes.size() - address) return false;
        for (const auto &p: headers)
            if (p.p_type == PT_LOAD && (p.p_flags & flags) == flags && address >= p.p_vaddr &&
                address - p.p_vaddr <= p.p_filesz && size <= p.p_filesz - (address - p.p_vaddr))
                return true;
        return false;
    }

    std::optional<uint32_t> ElfSnapshot::word(uint64_t address) const {
        uint32_t value;
        return address % 4 == 0 && read(address, value, PF_R | PF_X) ? std::optional(value)
                                                                     : std::nullopt;
    }

    std::optional<uint64_t> ElfSnapshot::unique_literal(std::string_view text) const {
        if (text.empty()) return {};
        std::optional<uint64_t> found;
        for (const auto &p: headers) {
            if (p.p_type != PT_LOAD || !(p.p_flags & PF_R) || (p.p_flags & PF_X)) continue;
            if (!contains(p.p_vaddr, p.p_filesz)) return {};
            if (text.size() > p.p_filesz) continue;
            const auto *begin = bytes.data() + p.p_vaddr;
            const auto *end = begin + (p.p_filesz - text.size() + 1);
            for (auto at = begin; at < end;) {
                const auto *candidate = static_cast<const unsigned char *>(
                    std::memchr(at, static_cast<unsigned char>(text.front()), end - at));
                if (!candidate) break;
                at = candidate + 1;
                if (std::memcmp(candidate, text.data(), text.size())) continue;
                if (found) return {};
                found = p.p_vaddr + uint64_t(candidate - begin);
            }
        }
        return found;
    }

    std::optional<uint64_t> ElfSnapshot::import_slot(std::string_view name) const {
        uint64_t sym = 0, str = 0, str_size = 0, rela = 0, rela_size = 0, sym_size = 0, type = 0;
        unsigned dynamics = 0;
        auto normalize = [&](uint64_t pointer) {
            return contains(pointer, 1) ? pointer : pointer >= load_bias ? pointer - load_bias
                                                                         : UINT64_MAX;
        };
        for (const auto &p: headers) {
            if (p.p_type != PT_DYNAMIC) continue;
            if (++dynamics != 1 || p.p_filesz > 65536 || p.p_filesz % sizeof(Elf64_Dyn)) return {};
            bool terminated = false;
            for (uint64_t i = 0; i < p.p_filesz; i += sizeof(Elf64_Dyn)) {
                Elf64_Dyn d{};
                if (!read(p.p_vaddr + i, d)) return {};
                if (d.d_tag == DT_NULL) {
                    terminated = true;
                    break;
                }
                switch (d.d_tag) {
                    case DT_SYMTAB:
                        sym = normalize(d.d_un.d_ptr);
                        break;
                    case DT_STRTAB:
                        str = normalize(d.d_un.d_ptr);
                        break;
                    case DT_STRSZ:
                        str_size = d.d_un.d_val;
                        break;
                    case DT_SYMENT:
                        sym_size = d.d_un.d_val;
                        break;
                    case DT_JMPREL:
                        rela = normalize(d.d_un.d_ptr);
                        break;
                    case DT_PLTRELSZ:
                        rela_size = d.d_un.d_val;
                        break;
                    case DT_PLTREL:
                        type = d.d_un.d_val;
                        break;
                    default:
                        break;
                }
            }
            if (!terminated) return {};
        }
        if (dynamics != 1 || !sym || !str || !rela || sym_size != sizeof(Elf64_Sym) ||
            type != DT_RELA ||
            !str_size || !contains(str, str_size) || !rela_size || rela_size > 1024 * 1024 ||
            rela_size % sizeof(Elf64_Rela) || !contains(rela, rela_size))
            return {};
        std::optional<uint64_t> result;
        for (uint64_t i = 0; i < rela_size; i += sizeof(Elf64_Rela)) {
            Elf64_Rela r{};
            if (!read(rela + i, r)) return {};
            if (ELF64_R_TYPE(r.r_info) != R_AARCH64_JUMP_SLOT) continue;
            const uint64_t index = ELF64_R_SYM(r.r_info);
            if (index > (UINT64_MAX - sym) / sizeof(Elf64_Sym)) return {};
            Elf64_Sym s{};
            if (!read(sym + index * sizeof(s), s) || s.st_name >= str_size) return {};
            const char *text = reinterpret_cast<const char *>(bytes.data() + str + s.st_name);
            const auto *end = static_cast<const char *>(std::memchr(text, 0, str_size - s.st_name));
            if (!end) return {};
            if (std::string_view(text, end - text) != name) continue;
            if (result || r.r_offset % 8 || !contains(r.r_offset, 8)) return {};
            result = r.r_offset;
        }
        return result;
    }

    bool ElfSnapshot::functions(std::vector<Function> &out) const {
        out.clear();
        unsigned found = 0;
        for (const auto &p: headers) {
            if (p.p_type != PT_GNU_EH_FRAME) continue;
            if (++found != 1 || p.p_filesz < 12 || !contains(p.p_vaddr, p.p_filesz)) return false;
            Cursor c{*this, p.p_vaddr, p.p_vaddr + p.p_filesz};
            uint8_t version, pointer, count_encoding, table;
            uint64_t frame, count;
            if (!c.get(version) || version != 1 || !c.get(pointer) || !c.get(count_encoding) ||
                !c.get(table) ||
                !c.encoded(pointer, p.p_vaddr, frame) || !contains(frame, 4) ||
                !c.encoded(count_encoding, p.p_vaddr, count) || !count || count > 200000)
                return false;
            out.reserve(count);
            uint64_t previous = 0;
            for (uint64_t i = 0; i < count; ++i) {
                uint64_t begin, fde;
                Function function{};
                if (!c.encoded(table, p.p_vaddr, begin) || !c.encoded(table, p.p_vaddr, fde) ||
                    (i && begin <= previous) || !fde_bounds(*this, fde, function) ||
                    function.begin != begin ||
                    (!out.empty() && out.back().end > function.begin))
                    return false;
                out.push_back(function);
                previous = begin;
            }
        }
        return found == 1 && !out.empty();
    }

    bool snapshot_file(std::span<const unsigned char> file, ElfSnapshot &out) {
        out = {};
        Elf64_Ehdr h{};
        if (file.size() < sizeof(h)) return false;
        std::memcpy(&h, file.data(), sizeof(h));
        const size_t size = h.e_phnum * sizeof(Elf64_Phdr);
        if (!elf_header(h) || h.e_phoff > file.size() || size > file.size() - h.e_phoff)
            return false;
        out.headers.resize(h.e_phnum);
        std::memcpy(out.headers.data(), file.data() + h.e_phoff, size);
        if (!allocate(out)) return false;
        for (const auto &p: out.headers) {
            if (p.p_type != PT_LOAD) continue;
            if (p.p_offset > file.size() || p.p_filesz > file.size() - p.p_offset) return false;
            std::memcpy(out.bytes.data() + p.p_vaddr, file.data() + p.p_offset, p.p_filesz);
        }
        return true;
    }

    bool ElfSnapshot::matches_live_code(const Image &image, std::span<const Function> ranges) const {
        if (load_bias != image.bias) return false;
        for (const auto &range: ranges) {
            const auto code = executable_words(range);
            if (!code || range.end % 4) return false;
            for (auto pc = range.begin; pc < range.end; pc += 4)
                if (!image.word(pc, code->word(pc))) return false;
        }
        return true;
    }

    bool snapshot_live(const Image &image, ElfSnapshot &out, SnapshotReadDiagnostics *diagnostics) {
        out = {};
        SnapshotReadDiagnostics details;
        if (diagnostics) *diagnostics = details;
        if (!image.header_count || image.header_count > 64 ||
            !image.contains(image.bias, sizeof(Elf64_Ehdr)))
            return false;
        MemoryReader reader;
        auto finish = [&](bool ok) {
            details.error = reader.error();
            details.vm_error = reader.vm_error();
            details.address = reader.failed_address();
            details.used_pipe = reader.uses_pipe();
            if (diagnostics) *diagnostics = details;
            return ok;
        };
        auto read = [&](uintptr_t address, void *data, size_t size, const char *stage) {
            details.stage = stage;
            if (reader.read(address, data, size)) return true;
            details.retryable = true;
            return false;
        };
        Elf64_Ehdr h{};
        if (!read(image.bias, &h, sizeof(h), "snapshot ELF header read")) return finish(false);
        details.stage = "snapshot ELF header contract";
        if (!elf_header(h) || h.e_phnum != image.header_count) return finish(false);
        out.headers.resize(image.header_count);
        if (!read(reinterpret_cast<uintptr_t>(image.headers), out.headers.data(),
                  out.headers.size() * sizeof(Elf64_Phdr), "snapshot program headers read"))
            return finish(false);
        details.stage = "snapshot program layout";
        if (!allocate(out)) return finish(false);
        for (const auto &p: out.headers) {
            if (p.p_type != PT_LOAD) continue;
            details.stage = "snapshot PT_LOAD bounds";
            if (p.p_vaddr > UINTPTR_MAX - image.bias ||
                !image.contains(image.bias + p.p_vaddr, p.p_filesz))
                return finish(false);
            if (!read(image.bias + p.p_vaddr, out.bytes.data() + p.p_vaddr, p.p_filesz,
                      "snapshot PT_LOAD read"))
                return finish(false);
        }
        out.load_bias = image.bias;
        details.stage = "snapshot complete";
        return finish(true);
    }
}
