#include "bridge/binder_client.h"
#include <android/binder_ibinder.h>
#include <android/binder_parcel.h>
#include <android/binder_status.h>
#include <cstring>
#include <dlfcn.h>

namespace mihelper {
    namespace {
        constexpr char kDescriptor[] = "android.view.IWindowManager";

        void *on_create(void *) { return nullptr; }

        void on_destroy(void *) {}

        binder_status_t on_transact(AIBinder *, transaction_code_t, const AParcel *, AParcel *) {
            return STATUS_UNKNOWN_TRANSACTION;
        }

        AIBinder *open_window(int32_t &error) {
            // Some NDKs omit binder_manager.h; HYOS exports this nonblocking lookup.
            using CheckService = AIBinder *(*)(const char *);
            const auto check_service = reinterpret_cast<CheckService>(
                    dlsym(RTLD_DEFAULT, "AServiceManager_checkService"));
            if (!check_service) {
                error = kControlLookupUnavailable;
                return nullptr;
            }
            AIBinder *window = check_service("window");
            if (!window) {
                error = kControlWindowUnavailable;
                return nullptr;
            }
            const AIBinder_Class *existing = AIBinder_getClass(window);
            if (existing) {
                const char *descriptor = AIBinder_Class_getDescriptor(existing);
                if (descriptor && std::strcmp(descriptor, kDescriptor) == 0) return window;
            } else {
                static const AIBinder_Class *type = AIBinder_Class_define(
                        kDescriptor, on_create, on_destroy, on_transact);
                if (type && AIBinder_associateClass(window, type)) return window;
            }
            AIBinder_decStrong(window);
            error = kControlDescriptorMismatch;
            return nullptr;
        }
    }

    bool query_home_control(uint32_t modes, uint32_t status, uint64_t revision,
                            std::span<const uint8_t> errors, ControlReply &reply,
                            int32_t &error) {
        reply = {};
        error = 0;
        AIBinder *window = open_window(error);
        if (!window) return false;
        binder_status_t result = STATUS_BAD_VALUE;
        bool valid = false;
        for (int32_t version = kControlVersion; version >= 2; --version) {
            result = STATUS_BAD_VALUE;
            AParcel *input = nullptr;
            AParcel *output = nullptr;
            reply = {};
            if (AIBinder_prepareTransaction(window, &input) == STATUS_OK && input &&
                AParcel_writeInt32(input, kControlMagic) == STATUS_OK &&
                AParcel_writeInt32(input, version) == STATUS_OK &&
                AParcel_writeInt32(input, static_cast<int32_t>(modes)) == STATUS_OK &&
                AParcel_writeInt32(input, static_cast<int32_t>(status)) == STATUS_OK &&
                AParcel_writeInt64(input, static_cast<int64_t>(revision)) == STATUS_OK &&
                (version < 15 || (errors.size() <= 256 &&
                    AParcel_writeByteArray(input, reinterpret_cast<const int8_t *>(errors.data()),
                                           static_cast<int32_t>(errors.size())) == STATUS_OK)))
                result = AIBinder_transact(window, kControlTransaction, &input, &output, 0);
            if (input) AParcel_delete(input);
            constexpr int32_t reply_sizes[] =
                    {40, 44, 56, 68, 72, 76, 80, 84, 88, 92, 96, 100, 108, 108, kControlReplyBytes};
            static_assert(sizeof(reply_sizes) / sizeof(*reply_sizes) == kControlVersion - 1);
            valid = result == STATUS_OK && output &&
                    AParcel_getDataSize(output) == reply_sizes[version - 2] &&
                    AParcel_readInt32(output, &reply.magic) == STATUS_OK &&
                    AParcel_readInt32(output, &reply.version) == STATUS_OK && reply.version == version &&
                    AParcel_readInt32(output, &reply.available) == STATUS_OK &&
                    AParcel_readInt64(output, &reply.epoch) == STATUS_OK &&
                    AParcel_readInt64(output, &reply.revision) == STATUS_OK &&
                    AParcel_readInt32(output, &reply.mode) == STATUS_OK &&
                    AParcel_readInt32(output, &reply.lease_ms) == STATUS_OK &&
                    AParcel_readInt32(output, &reply.modes) == STATUS_OK &&
                    (version == 2 || AParcel_readInt32(output, &reply.debug_logging) == STATUS_OK) &&
                    (version < 4 || (AParcel_readInt32(output, &reply.recent_animation) == STATUS_OK &&
                                     AParcel_readInt64(output, &reply.recent_revision) == STATUS_OK)) &&
                    (version < 5 || (AParcel_readInt32(output, &reply.predictive_progress) == STATUS_OK &&
                                     AParcel_readInt64(output, &reply.predictive_revision) == STATUS_OK)) &&
                    (version < 6 || AParcel_readInt32(output, &reply.icon_anim_options) == STATUS_OK) &&
                    (version < 7 || AParcel_readInt32(output, &reply.remove_report) == STATUS_OK) &&
                    (version < 8 || AParcel_readInt32(output, &reply.clear_button_mode) == STATUS_OK) &&
                    (version < 9 || AParcel_readInt32(output, &reply.hide_fake_nav_bar) == STATUS_OK) &&
                    (version < 10 || AParcel_readInt32(output, &reply.remove_hotseat_limit) == STATUS_OK) &&
                    (version < 11 || AParcel_readInt32(output, &reply.color_scheme) == STATUS_OK) &&
                    (version < 12 || AParcel_readInt32(output, &reply.show_real_memory) == STATUS_OK) &&
                    (version < 13 || AParcel_readInt32(output, &reply.restore_minus_setting) == STATUS_OK) &&
                    (version < 14 || (AParcel_readInt32(output, &reply.line_double_tap) == STATUS_OK &&
                                      AParcel_readInt32(output, &reply.line_long_press) == STATUS_OK)) &&
                    (version < 16 || (AParcel_readInt32(output, &reply.quick_left) == STATUS_OK &&
                                      AParcel_readInt32(output, &reply.quick_right) == STATUS_OK)) &&
                    AParcel_getDataPosition(output) == AParcel_getDataSize(output);
            if (output) AParcel_delete(output);
            // Never downgrade a denied or malformed reply.
            if (result != STATUS_UNKNOWN_TRANSACTION) break;
        }
        AIBinder_decStrong(window);
        if (!valid)
            error = result != STATUS_OK ? result : kControlInvalidReply;
        return valid;
    }

    bool dispatch_home_gesture(unsigned gesture, unsigned action) {
        int32_t error = 0;
        AIBinder *window = open_window(error);
        if (!window) return false;

        AParcel *input = nullptr;
        AParcel *output = nullptr;
        int32_t accepted = 0;
        const bool valid = AIBinder_prepareTransaction(window, &input) == STATUS_OK && input &&
                AParcel_writeInt32(input, kControlMagic) == STATUS_OK &&
                AParcel_writeInt32(input, static_cast<int32_t>(gesture)) == STATUS_OK &&
                AParcel_writeInt32(input, static_cast<int32_t>(action)) == STATUS_OK &&
                AIBinder_transact(window, kHomeGestureTransaction, &input, &output, 0) == STATUS_OK &&
                output && AParcel_getDataSize(output) == sizeof(accepted) &&
                AParcel_readInt32(output, &accepted) == STATUS_OK && accepted == 1;
        if (input) AParcel_delete(input);
        if (output) AParcel_delete(output);
        AIBinder_decStrong(window);
        return valid;
    }
}
