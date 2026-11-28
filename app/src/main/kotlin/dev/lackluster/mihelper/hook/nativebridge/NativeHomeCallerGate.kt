package dev.lackluster.mihelper.hook.nativebridge

/** Bounded positive identity cache. The supplied verifier must dispatch asynchronously. */
internal class NativeHomeCallerGate(
    private val clock: () -> Long = System::nanoTime,
    private val submit: (Int, Int, (Boolean) -> Unit) -> Unit,
) {
    private data class Verified(val uid: Int, val pid: Int, val at: Long)
    private val lock = Any()
    private var verified: Verified? = null
    private var pending = false
    private var closed = false
    private var nextAttempt = Long.MIN_VALUE

    fun allows(uid: Int, pid: Int): Boolean = synchronized(lock) {
        if (closed || uid < 0 || pid <= 0) return@synchronized false
        val now = clock()
        val cached = verified
        val same = cached != null && cached.uid == uid && cached.pid == pid
        val age = if (cached != null) now - cached.at else Long.MAX_VALUE
        // A launcher restart changes PID. Keep serving the verified identity
        // while independently checking a candidate from the same UID.
        if (cached != null && cached.uid != uid && age in 0 until 3_000_000_000L)
            return@synchronized false
        if ((!same || age >= 1_000_000_000L) && !pending && now >= nextAttempt) {
            pending = true
            nextAttempt = now + 500_000_000L
            try {
                submit(uid, pid) { accepted ->
                    synchronized(lock) {
                        pending = false
                        if (!closed) {
                            if (accepted) verified = Verified(uid, pid, clock())
                            else if (verified?.let { it.uid == uid && it.pid == pid } == true) verified = null
                        }
                    }
                }
            } catch (failure: RuntimeException) {
                pending = false
                throw failure
            }
        }
        same && age in 0 until 3_000_000_000L
    }

    fun close() = synchronized(lock) { closed = true; verified = null }
}
