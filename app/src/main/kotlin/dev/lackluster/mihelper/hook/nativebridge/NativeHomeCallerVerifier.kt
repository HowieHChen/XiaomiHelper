package dev.lackluster.mihelper.hook.nativebridge

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import com.highcapable.kavaref.extension.toClass
import dev.lackluster.mihelper.data.Scope
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.MLog
import java.io.File

/** No PackageManager/proc I/O on a WMS Binder thread. Only successful checks are cached. */
internal class NativeHomeCallerVerifier(private val loader: ClassLoader) {
    private val clzThread by lazy {
        "android.app.ActivityThread".toClass(loader, false)
    }
    private val metCurrentActivityThread by lazy {
        clzThread.resolve().firstMethod {
            name = "currentActivityThread"
            modifiers(Modifiers.STATIC)
        }.toTyped<Any>()
    }
    private val metGetSystemContext by lazy {
        clzThread.resolve().firstMethod {
            name = "getSystemContext"
        }.toTyped<Context>()
    }

    private val lock = Any()
    private val task = Any()
    @Volatile private var closed = false
    @Volatile private var context: Context? = null
    private var lastDiagnostic: String? = null

    private val gate = NativeHomeCallerGate { uid, pid, complete ->
        HostExecutor.execute(task, backgroundTask = {
            var accepted = false
            try { if (!closed) accepted = checkCaller(uid, pid) }
            finally { complete(accepted) }
        }, runOnMain = false)
    }

    fun allows(uid: Int, pid: Int): Boolean = gate.allows(uid, pid)

    fun systemContext(): Context? = if (closed) null else context

    fun close() {
        context = null
        closed = true
        gate.close()
        HostExecutor.cancel(task)
    }

    private fun checkCaller(uid: Int, pid: Int): Boolean {
        try {
            val ctx = context ?: run {
                metCurrentActivityThread.invoke(null)?.let {
                    metGetSystemContext.invoke(it)
                }?.also {
                    context = it
                }
            } ?: return false
            val pm = ctx.packageManager
            val packages = pm.getPackagesForUid(uid)
            val info = pm.getApplicationInfo(Scope.MIUI_HOME,
                PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            val accepted = packages?.contains(Scope.MIUI_HOME) == true &&
                    info.flags and ApplicationInfo.FLAG_HAS_CODE == 0 &&
                    info.metaData?.getBoolean("hyperos_package") == true &&
                    File("/proc/$pid/cmdline").inputStream().use { input ->
                        val bytes = ByteArray(128)
                        val size = input.read(bytes)
                        size > 0 && bytes.copyOf(size).takeWhile { it != 0.toByte() }.toByteArray()
                            .toString(Charsets.UTF_8) == Scope.MIUI_HOME
                    } && File("/proc/$pid/exe").canonicalFile.name == "hyos_spawner"
            diagnostic(if (accepted) "Native Home Binder caller verified uid=$uid pid=$pid"
            else "Native Home Binder caller rejected uid=$uid pid=$pid")
            return accepted
        } catch (failure: Exception) {
            diagnostic("Native Home Binder caller not ready: ${failure.javaClass.simpleName}: ${failure.message}")
            return false
        }
    }

    private fun diagnostic(message: String) {
        synchronized(lock) {
            if (closed || lastDiagnostic == message) return
            lastDiagnostic = message
        }
        MLog.d { message }
    }
}
