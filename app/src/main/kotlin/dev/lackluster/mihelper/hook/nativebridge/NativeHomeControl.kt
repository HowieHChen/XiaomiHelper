package dev.lackluster.mihelper.hook.nativebridge

import java.util.concurrent.atomic.AtomicReference

/** system_server owns desired state; the Binder thread only reads an immutable snapshot. */
class NativeHomeControl internal constructor(private val clock: () -> Long = System::nanoTime) {
    private data class State(val config: NativeHomeProtocol.Config, val disposed: Boolean = false)
    private val state = AtomicReference(State(NativeHomeProtocol.Config(clock().coerceAtLeast(1), 1, 0, false)))

    fun setHapticMode(mode: Int) {
        require(mode in 0..2)
        state.updateAndGet { old ->
            if (old.disposed || old.config.mode == mode) old
            else old.copy(config = old.config.copy(revision = old.config.revision + 1, mode = mode))
        }
    }

    fun setRecentAnimation(enabled: Boolean) {
        state.updateAndGet { old ->
            if (old.disposed || old.config.recentAnimation == enabled) old
            else old.copy(config = old.config.copy(recentAnimation = enabled,
                recentRevision = old.config.recentRevision + 1))
        }
    }

    fun setPredictiveProgress(enabled: Boolean) {
        state.updateAndGet { old ->
            if (old.disposed || old.config.predictiveProgress == enabled) old
            else old.copy(config = old.config.copy(predictiveProgress = enabled,
                predictiveRevision = old.config.predictiveRevision + 1))
        }
    }

    internal fun setIconAnimOptions(options: Int) {
        require(options and NativeHomeProtocol.ICON_ANIM_OPTIONS.inv() == 0)
        state.updateAndGet { old ->
            if (old.disposed || old.config.iconAnimOptions == options) old
            else old.copy(config = old.config.copy(iconAnimOptions = options))
        }
    }

    internal fun setRemoveReport(enabled: Boolean) {
        state.updateAndGet { old ->
            if (old.disposed || old.config.removeReport == enabled) old
            else old.copy(config = old.config.copy(removeReport = enabled))
        }
    }

    internal fun setClearButtonMode(mode: Int) {
        require(mode in 0..2)
        state.updateAndGet { old ->
            if (old.disposed || old.config.clearButtonMode == mode) old
            else old.copy(config = old.config.copy(clearButtonMode = mode))
        }
    }

    internal fun setHideFakeNavBar(enabled: Boolean) {
        state.updateAndGet { old ->
            if (old.disposed || old.config.hideFakeNavBar == enabled) old
            else old.copy(config = old.config.copy(hideFakeNavBar = enabled))
        }
    }

    internal fun setRemoveHotseatLimit(enabled: Boolean) {
        state.updateAndGet { old ->
            if (old.disposed || old.config.removeHotseatLimit == enabled) old
            else old.copy(config = old.config.copy(removeHotseatLimit = enabled))
        }
    }

    internal fun setColorScheme(options: Int) {
        require(NativeHomeProtocol.validColorScheme(options))
        state.updateAndGet { old ->
            if (old.disposed || old.config.colorScheme == options) old
            else old.copy(config = old.config.copy(colorScheme = options))
        }
    }

    internal fun setShowRealMemory(enabled: Boolean) {
        state.updateAndGet { old ->
            if (old.disposed || old.config.showRealMemory == enabled) old
            else old.copy(config = old.config.copy(showRealMemory = enabled))
        }
    }

    internal fun setQuickSwitch(left: Int, right: Int) {
        require(left in 0..12 && right in 0..12)
        state.updateAndGet { old ->
            if (old.disposed || (old.config.quickLeft == left && old.config.quickRight == right)) old
            else old.copy(config = old.config.copy(quickLeft = left, quickRight = right))
        }
    }

    internal fun setLineGestures(doubleTap: Int, longPress: Int) {
        require(doubleTap in 0..12 && longPress in 0..12)
        state.updateAndGet { old ->
            if (old.disposed ||
                (old.config.lineDoubleTap == doubleTap && old.config.lineLongPress == longPress)) old
            else old.copy(config = old.config.copy(lineDoubleTap = doubleTap, lineLongPress = longPress))
        }
    }

    // Logging is independent of the haptic revision: toggling it must not retire
    // an in-flight gesture or its one-shot blocker.
    fun setDebugLogging(enabled: Boolean) {
        state.updateAndGet { old ->
            if (old.disposed || old.config.debugLogging == enabled) old
            else old.copy(config = old.config.copy(debugLogging = enabled))
        }
    }

    fun start() {
        state.updateAndGet { old ->
            if (old.disposed || old.config.available) old
            else old.copy(config = old.config.copy(
                epoch = maxOf(clock(), old.config.epoch + 1),
                revision = old.config.revision + 1, available = true))
        }
    }

    fun stop() {
        state.updateAndGet { old ->
            if (old.disposed || !old.config.available) old
            else old.copy(config = old.config.copy(revision = old.config.revision + 1, mode = 0,
                recentAnimation = false, recentRevision = old.config.recentRevision + 1, available = false,
                predictiveProgress = false, predictiveRevision = old.config.predictiveRevision + 1,
                iconAnimOptions = 0, removeReport = false, clearButtonMode = 0, hideFakeNavBar = false,
                removeHotseatLimit = false, colorScheme = 0, showRealMemory = false,
                lineDoubleTap = 0, lineLongPress = 0, quickLeft = 0, quickRight = 0))
        }
    }

    fun close() {
        state.updateAndGet { old ->
            if (old.disposed) old else State(old.config.copy(
                revision = old.config.revision + 1, mode = 0, recentAnimation = false,
                recentRevision = old.config.recentRevision + 1, available = false,
                predictiveProgress = false, predictiveRevision = old.config.predictiveRevision + 1,
                iconAnimOptions = 0, removeReport = false, clearButtonMode = 0, hideFakeNavBar = false,
                removeHotseatLimit = false, colorScheme = 0, showRealMemory = false,
                lineDoubleTap = 0, lineLongPress = 0, quickLeft = 0, quickRight = 0),
                disposed = true)
        }
    }

    internal fun snapshot(): NativeHomeProtocol.Config = state.get().config.let {
        if (it.available) it else it.unavailable()
    }
}
