package dev.lackluster.mihelper.hook.nativebridge

import dev.lackluster.mihelper.data.NativeHomeDiagnostics

/** Typed Parcel fields; keep in sync with cpp/bridge/control_protocol.h. No Java exception header. */
internal object NativeHomeProtocol {
    const val DESCRIPTOR = "android.view.IWindowManager"
    const val TRANSACTION = 0x004d484e
    const val HOME_GESTURE_TRANSACTION = TRANSACTION + 1
    const val MAGIC = 0x4d484e32
    const val VERSION = 16
    const val LEGACY_VERSION = 2
    const val REQUEST_HEADER_BYTES = 24
    const val REPLY_BYTES = 116
    const val HOME_GESTURE_BYTES = 12
    const val LEASE_MS = 3000
    const val MODES = 7 // 0 stock, 1 enhanced (native effect 0), 2 disabled
    const val ICON_ZOOM = 1
    const val ICON_DARKEN = 2
    const val FOLDER_ZOOM = 4
    const val FOLDER_DARKEN = 8
    const val ICON_ANIM_OPTIONS = ICON_ZOOM or ICON_DARKEN or FOLDER_ZOOM or FOLDER_DARKEN

    data class Request(val modes: Int, val status: Int, val revision: Long, val version: Int = VERSION)
    data class Config(val epoch: Long, val revision: Long, val mode: Int, val available: Boolean,
        val debugLogging: Boolean = false, val recentAnimation: Boolean = false, val recentRevision: Long = 1,
        val predictiveProgress: Boolean = false, val predictiveRevision: Long = 1,
        val iconAnimOptions: Int = 0, val removeReport: Boolean = false, val clearButtonMode: Int = 0,
        val hideFakeNavBar: Boolean = false, val removeHotseatLimit: Boolean = false,
        val colorScheme: Int = 0, val showRealMemory: Boolean = false,
        val lineDoubleTap: Int = 0, val lineLongPress: Int = 0,
        val quickLeft: Int = 0, val quickRight: Int = 0) {
        fun gestureAction(gesture: Int) = when (gesture) {
            0 -> lineDoubleTap
            1 -> lineLongPress
            2 -> quickLeft
            3 -> quickRight
            else -> 0
        }

        fun unavailable() = copy(mode = 0, available = false, debugLogging = false, recentAnimation = false,
            predictiveProgress = false, iconAnimOptions = 0, removeReport = false, clearButtonMode = 0,
            hideFakeNavBar = false, removeHotseatLimit = false, colorScheme = 0, showRealMemory = false,
            lineDoubleTap = 0, lineLongPress = 0, quickLeft = 0, quickRight = 0)
    }

    // Two bits per preference. Values are auto, light foreground and dark foreground.
    fun validColorScheme(options: Int) =
        options in 0..15 && options and 3 != 3 && options shr 2 != 3

    fun readRequest(readInt: () -> Int, readLong: () -> Long): Request {
        require(readInt() == MAGIC) { "Invalid native Binder magic" }
        val version = readInt()
        require(version in LEGACY_VERSION..VERSION) { "Invalid native Binder protocol" }
        return Request(readInt(), readInt(), readLong(), version).also {
            require(it.modes and 7.inv() == 0 && it.modes and 1 != 0 &&
                it.status in 0..6 && it.revision >= 0) { "Invalid native state" }
        }
    }

    // AParcel_writeByteArray writes an int32 length and bytes padded to a 4-byte boundary.
    // Check the bounded tail before decoding and reject both truncation and trailing data.
    fun readErrors(version: Int, remaining: Int, readArray: () -> ByteArray?): ByteArray? {
        if (version < 15) {
            require(remaining == 0)
            return null
        }
        require(remaining in 8..(4 + NativeHomeDiagnostics.MAX_FEATURES))
        val errors = requireNotNull(readArray())
        require(errors.size in 1..NativeHomeDiagnostics.MAX_FEATURES)
        require(remaining == 4 + ((errors.size + 3) and -4))
        return errors
    }

    fun writeConfig(writeInt: (Int) -> Unit, writeLong: (Long) -> Unit, config: Config, version: Int = VERSION) {
        require(version in LEGACY_VERSION..VERSION)
        require(config.epoch > 0 && config.revision > 0 && config.mode in 0..2)
        require(config.recentRevision > 0)
        require(config.predictiveRevision > 0)
        require(config.iconAnimOptions and ICON_ANIM_OPTIONS.inv() == 0)
        require(config.clearButtonMode in 0..2)
        require(validColorScheme(config.colorScheme))
        require(config.lineDoubleTap in 0..12 && config.lineLongPress in 0..12)
        require(config.quickLeft in 0..12 && config.quickRight in 0..12)
        require(config.available || (config.mode == 0 && !config.recentAnimation &&
            !config.predictiveProgress && config.iconAnimOptions == 0 && !config.removeReport &&
            config.clearButtonMode == 0 && !config.hideFakeNavBar && !config.removeHotseatLimit &&
            config.colorScheme == 0 && !config.showRealMemory &&
            config.lineDoubleTap == 0 && config.lineLongPress == 0 && config.quickLeft == 0 && config.quickRight == 0))
        writeInt(MAGIC)
        writeInt(version)
        writeInt(if (config.available) 1 else 0)
        writeLong(config.epoch)
        writeLong(config.revision)
        writeInt(config.mode)
        writeInt(if (config.available) LEASE_MS else 0)
        writeInt(MODES)
        if (version >= 3) writeInt(if (config.available && config.debugLogging) 1 else 0)
        if (version >= 4) {
            writeInt(if (config.available && config.recentAnimation) 1 else 0)
            writeLong(config.recentRevision)
        }
        if (version >= 5) {
            writeInt(if (config.available && config.predictiveProgress) 1 else 0)
            writeLong(config.predictiveRevision)
        }
        if (version >= 6) writeInt(config.iconAnimOptions)
        if (version >= 7) writeInt(if (config.removeReport) 1 else 0)
        if (version >= 8) writeInt(config.clearButtonMode)
        if (version >= 9) writeInt(if (config.hideFakeNavBar) 1 else 0)
        if (version >= 10) writeInt(if (config.removeHotseatLimit) 1 else 0)
        if (version >= 11) writeInt(config.colorScheme)
        if (version >= 12) writeInt(if (config.showRealMemory) 1 else 0)
        if (version >= 13) writeInt(0) // Keep MinusSettings disabled for older native clients.
        if (version >= 14) {
            writeInt(config.lineDoubleTap)
            writeInt(config.lineLongPress)
        }
        if (version >= 16) {
            writeInt(config.quickLeft)
            writeInt(config.quickRight)
        }
    }
}
