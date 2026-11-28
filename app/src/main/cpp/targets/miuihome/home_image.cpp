#include "targets/miuihome/home_image.h"
#include <cstring>
#include <link.h>

namespace mihelper {
    static bool find_home_image(Image &out, const char *tail) {
        struct Search {
            Image *image;
            unsigned matches;
            const char *tail;
        } search{&out, 0, tail};
        dl_iterate_phdr([](dl_phdr_info *info, size_t, void *opaque) {
            auto &s = *static_cast<Search *>(opaque);
            const char *name = info->dlpi_name;
            if (!name) return 0;
            const size_t len = std::strlen(name);
            const size_t tail_len = std::strlen(s.tail);
            if (len < tail_len || std::strcmp(name + len - tail_len, s.tail) != 0)
                return 0;
            ++s.matches;
            s.image->bias = info->dlpi_addr;
            s.image->headers = info->dlpi_phdr;
            s.image->header_count = info->dlpi_phnum;
            if (len >= sizeof(s.image->path)) {
                s.matches += 2;
                return 0;
            }
            std::memcpy(s.image->path, name, len + 1);
            return 0;
        }, &search);
        return search.matches == 1;
    }

    bool find_launcher_image(Image &out) { return find_home_image(out, "/libapp_launcher.so"); }

    bool find_dart_image(Image &out) { return find_home_image(out, "/libapp.so"); }
}
