package dev.lackluster.mihelper.hook.nativebridge

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.miuihome.RemoveReport
import dev.lackluster.mihelper.hook.rules.miuihome.ForceColorScheme
import dev.lackluster.mihelper.hook.rules.miuihome.RemoveHotSeatNumLimit
import dev.lackluster.mihelper.hook.rules.miuihome.anim.DisableIconAnim
import dev.lackluster.mihelper.hook.rules.miuihome.gesture.BackGestureHaptic
import dev.lackluster.mihelper.hook.rules.miuihome.gesture.PredictiveBackProgress
import dev.lackluster.mihelper.hook.rules.miuihome.recent.RecentCardAnim
import dev.lackluster.mihelper.hook.rules.miuihome.recent.ClearButton
import dev.lackluster.mihelper.hook.rules.miuihome.recent.HideFakeNavBar
import dev.lackluster.mihelper.hook.rules.miuihome.recent.ShowRealMemory
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import java.util.concurrent.atomic.AtomicReference

/** Private read-only transaction on WMS's existing window Binder; system_server only. */
object NativeHomeBridge : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private val control = NativeHomeControl()
    private lateinit var verifier: NativeHomeCallerVerifier
    private val lastReport = AtomicReference<NativeHomeProtocol.Request?>(null)
    private val reportTask = Any()

    override fun onInit() {
        check(hookParam.isSystemServer) { "Native Home Binder endpoint requires system_server" }
        verifier = NativeHomeCallerVerifier(classLoader)
        registerDisposeCleanup { verifier.close(); control.close(); HostExecutor.cancel(reportTask) }
        "com.android.server.wm.WindowManagerService".toClass().resolve().firstMethod {
            name = "onTransact"
            parameters(Int::class, Parcel::class, Parcel::class, Int::class)
        }.hook(id = "$hookerId.window.onTransact") {
            if (getArg(0) as? Int != NativeHomeProtocol.TRANSACTION) return@hook result(proceed())
            val data = getArg(1) as? Parcel ?: return@hook result(false)
            val reply = getArg(2) as? Parcel ?: return@hook result(false)
            val flags = getArg(3) as? Int ?: return@hook result(false)
            if (flags and IBinder.FLAG_ONEWAY != 0) return@hook result(false)
            val request = try {
                data.enforceInterface(NativeHomeProtocol.DESCRIPTOR)
                if (data.dataAvail() != NativeHomeProtocol.REQUEST_BYTES) return@hook result(false)
                NativeHomeProtocol.readRequest(data::readInt, data::readLong)
            } catch (_: RuntimeException) {
                return@hook result(false)
            }
            val allowed = verifier.allows(Binder.getCallingUid(), Binder.getCallingPid())
            val snapshot = control.snapshot().let { if (allowed) it else it.unavailable() }
            NativeHomeProtocol.writeConfig(
                reply::writeInt,
                reply::writeLong,
                snapshot,
                request.version
            )
            if (allowed && lastReport.getAndSet(request) != request) {
                HostExecutor.execute(reportTask, backgroundTask = {
                    if (isActive) d { "Native Home Binder status=${request.status}, modes=${request.modes}, appliedRevision=${request.revision}" }
                    Unit
                }, runOnMain = false)
            }
            result(true)
        }
        registerDisposeCleanup(Preferences.Module.DEBUG.observe { enabled ->
            synchronized(session.lock) {
                if (isActive) control.setDebugLogging(enabled)
            }
        })
        attach(BackGestureHaptic(control))
        attach(RecentCardAnim(control))
        attach(ClearButton(control))
        attach(HideFakeNavBar(control))
        attach(RemoveHotSeatNumLimit(control))
        attach(ForceColorScheme(control))
        attach(ShowRealMemory(control))
        attach(PredictiveBackProgress(control))
        attach(DisableIconAnim(control))
        attach(RemoveReport(control))
    }

    override fun onStart() {
        control.start()
    }

    override fun onStop() {
        control.stop()
    }

    override fun onDispose() {
        control.close()
    }
}
