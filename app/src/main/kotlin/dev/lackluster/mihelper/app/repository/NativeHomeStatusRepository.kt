package dev.lackluster.mihelper.app.repository

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Process
import dev.lackluster.mihelper.data.NativeHomeDiagnostics as Wire
import dev.lackluster.mihelper.data.Scope
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class NativeHomeStatusRepository(private val context: Context) {
    suspend fun launcherVersion(): String = withContext(Dispatchers.IO) {
        try {
            val info = context.packageManager.getPackageInfo(Scope.MIUI_HOME, PackageManager.PackageInfoFlags.of(0))
            "${info.versionName ?: "?"} (${info.longVersionCode})"
        } catch (_: PackageManager.NameNotFoundException) {
            "?"
        } catch (_: SecurityException) {
            "?"
        }
    }

    /** Null means no fresh report. An empty map means no known failures, including untested features. */
    suspend fun query(): Map<Wire.Feature, Int>? {
        val nonce = Random.nextLong().let { if (it == 0L) 1L else it }
        val response = CompletableDeferred<ByteArray?>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Wire.REPLY || sentFromUid != Process.SYSTEM_UID ||
                    intent.getLongExtra(Wire.NONCE, 0L) != nonce) return
                response.complete(intent.getByteArrayExtra(Wire.ERRORS))
            }
        }
        try {
            context.registerReceiver(receiver, IntentFilter(Wire.REPLY), Context.RECEIVER_NOT_EXPORTED)
            try {
                val query = Intent(Wire.QUERY).setPackage("android")
                    .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                    .putExtra(Wire.NONCE, nonce)
                val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
                context.sendBroadcast(query, null, options.toBundle())
                return withTimeoutOrNull(2500L.milliseconds) { response.await() }
                    ?.takeIf { it.size in 1..Wire.MAX_FEATURES }?.let(Wire::decode)
            } finally {
                context.unregisterReceiver(receiver)
            }
        } catch (_: SecurityException) {
            return null
        }
    }
}
