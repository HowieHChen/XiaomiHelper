package dev.lackluster.mihelper.hook.nativebridge

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.lackluster.mihelper.BuildConfig
import dev.lackluster.mihelper.data.NativeHomeDiagnostics as Wire
import dev.lackluster.mihelper.utils.MLog

/** One instance per bridge activation. Registration and broadcasts stay off the WMS Binder thread. */
internal class NativeHomeStatusResponder : BroadcastReceiver() {
    // Hook initialization can precede system context availability.
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val reports = NativeHomeReports()
    private var registered: Context? = null
    @Volatile
    private var closed = false

    fun report(context: Context, pid: Int, errors: ByteArray?) {
        val first = reports.replace(pid, errors, SystemClock.elapsedRealtime())
        if (first && errors != null) handler.post {
            if (closed || registered != null) return@post
            runCatching {
                context.registerReceiver(this, IntentFilter(Wire.QUERY), Context.RECEIVER_EXPORTED)
                registered = context
            }.onFailure {
                reports.clear()
                MLog.e(it, "NativeHomeStatus")
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (closed || intent.action != Wire.QUERY || sentFromPackage != BuildConfig.APPLICATION_ID) return
        runCatching {
            val nonce = intent.getLongExtra(Wire.NONCE, 0L)
            if (nonce == 0L) return
            val reply = Intent(Wire.REPLY).setPackage(BuildConfig.APPLICATION_ID)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra(Wire.NONCE, nonce)
            reports.current(SystemClock.elapsedRealtime())?.let { reply.putExtra(Wire.ERRORS, it) }
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
            context.sendBroadcast(reply, null, options.toBundle())
        }.onFailure { MLog.e(it, "NativeHomeStatus") }
    }

    fun close() {
        closed = true
        reports.clear()
        if (Looper.getMainLooper() == null) return
        handler.post {
            registered?.let { context ->
                runCatching { context.unregisterReceiver(this) }.onFailure { MLog.e(it, "NativeHomeStatus") }
            }
            registered = null
        }
    }
}

/** Takes ownership of fresh Parcel arrays. Always replace, even on identical heartbeats or PID changes. */
internal class NativeHomeReports {
    private data class Report(val pid: Int, val errors: ByteArray, val at: Long) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as Report

            if (pid != other.pid) return false
            if (at != other.at) return false
            if (!errors.contentEquals(other.errors)) return false

            return true
        }

        override fun hashCode(): Int {
            var result = pid
            result = 31 * result + at.hashCode()
            result = 31 * result + errors.contentHashCode()
            return result
        }
    }

    private val latest = java.util.concurrent.atomic.AtomicReference<Report?>()

    fun replace(pid: Int, errors: ByteArray?, now: Long): Boolean =
        latest.getAndSet(errors?.let { Report(pid, it, now) }) == null

    fun current(now: Long): ByteArray? = latest.get()
        ?.takeIf { now - it.at in 0L until NativeHomeProtocol.LEASE_MS.toLong() }?.errors

    fun clear() = latest.set(null)
}
