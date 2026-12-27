package dev.lackluster.mihelper.hook.nativebridge

import android.annotation.SuppressLint
import android.content.Context
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.UserHandle
import com.highcapable.kavaref.KavaRef.Companion.resolve
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.rules.miuihome.RemoveReport
import dev.lackluster.mihelper.hook.rules.miuihome.ForceColorScheme
import dev.lackluster.mihelper.hook.rules.miuihome.RemoveHotSeatNumLimit
import dev.lackluster.mihelper.hook.rules.miuihome.anim.DisableIconAnim
import dev.lackluster.mihelper.hook.rules.miuihome.gesture.BackGestureHaptic
import dev.lackluster.mihelper.hook.rules.miuihome.gesture.LineGesture
import dev.lackluster.mihelper.hook.rules.miuihome.gesture.QuickSwitch
import dev.lackluster.mihelper.hook.rules.miuihome.gesture.PredictiveBackProgress
import dev.lackluster.mihelper.hook.rules.miuihome.recent.RecentCardAnim
import dev.lackluster.mihelper.hook.rules.miuihome.recent.ClearButton
import dev.lackluster.mihelper.hook.rules.miuihome.recent.HideFakeNavBar
import dev.lackluster.mihelper.hook.rules.miuihome.recent.ShowRealMemory
import dev.lackluster.mihelper.hook.utils.HostExecutor
import dev.lackluster.mihelper.hook.utils.CommonGesture
import dev.lackluster.mihelper.hook.utils.d
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.utils.RemotePreferences.observe
import dev.lackluster.mihelper.utils.MLog
import java.util.concurrent.atomic.AtomicReference

/** Private Home configuration and gesture transactions on WMS's existing window Binder. */
object NativeHomeBridge : BaseHooker() {
    override val supportsRuntimeToggle = true
    override val supportsHotReload = true
    private val control = NativeHomeControl()
    @SuppressLint("StaticFieldLeak")
    private lateinit var verifier: NativeHomeCallerVerifier
    private val lastReport = AtomicReference<NativeHomeProtocol.Request?>(null)
    @SuppressLint("StaticFieldLeak")
    @Volatile
    private var responder: NativeHomeStatusResponder? = null
    private val reportTask = Any()
    private val actionHandler by lazy { Handler(Looper.getMainLooper()) }
    private val createContextAsUser by lazy {
        Context::class.resolve().firstMethod {
            name = "createContextAsUser"
            parameters(UserHandle::class, Int::class)
        }.toTyped<Context>()
    }

    override fun onInit() {
        check(hookParam.isSystemServer) { "Native Home Binder endpoint requires system_server" }
        verifier = NativeHomeCallerVerifier(classLoader)
        registerDisposeCleanup { verifier.close(); control.close(); HostExecutor.cancel(reportTask) }
        "com.android.server.wm.WindowManagerService".toClass().resolve().firstMethod {
            name = "onTransact"
            parameters(Int::class, Parcel::class, Parcel::class, Int::class)
        }.hook(id = "$hookerId.window.onTransact") {
            val transaction = getArg(0) as? Int
            if (transaction != NativeHomeProtocol.TRANSACTION &&
                transaction != NativeHomeProtocol.HOME_GESTURE_TRANSACTION) return@hook result(proceed())
            val data = getArg(1) as? Parcel ?: return@hook result(false)
            val reply = getArg(2) as? Parcel ?: return@hook result(false)
            val flags = getArg(3) as? Int ?: return@hook result(false)
            if (flags and IBinder.FLAG_ONEWAY != 0) return@hook result(false)
            if (transaction == NativeHomeProtocol.HOME_GESTURE_TRANSACTION) {
                reply.writeInt(if (handleHomeGesture(data)) 1 else 0)
                return@hook result(true)
            }
            val receiver = responder
            val errors: ByteArray?
            val request = try {
                data.enforceInterface(NativeHomeProtocol.DESCRIPTOR)
                if (data.dataAvail() < NativeHomeProtocol.REQUEST_HEADER_BYTES) return@hook result(false)
                val header = NativeHomeProtocol.readRequest(data::readInt, data::readLong)
                errors = NativeHomeProtocol.readErrors(header.version, data.dataAvail(), data::createByteArray)
                if (data.dataAvail() != 0) return@hook result(false)
                header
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
            if (allowed && snapshot.available && receiver != null) {
                verifier.systemContext()?.let { receiver.report(it, Binder.getCallingPid(), errors) }
            }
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
        attach(LineGesture(control))
        attach(QuickSwitch(control))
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
        responder = NativeHomeStatusResponder()
        control.start()
    }

    override fun onStop() {
        responder?.close()
        responder = null
        control.stop()
    }

    override fun onDispose() {
        control.close()
    }

    private fun handleHomeGesture(data: Parcel): Boolean {
        val gesture: Int
        val action: Int
        try {
            data.enforceInterface(NativeHomeProtocol.DESCRIPTOR)
            if (data.dataAvail() != NativeHomeProtocol.HOME_GESTURE_BYTES ||
                data.readInt() != NativeHomeProtocol.MAGIC) return false
            gesture = data.readInt()
            action = data.readInt()
        } catch (_: RuntimeException) {
            return false
        }
        val configuration = control.snapshot()
        if (gesture !in 0..3 || action !in 1..12 || action == 11 ||
            configuration.gestureAction(gesture) != action) return false
        val uid = Binder.getCallingUid()
        if (!verifier.allows(uid, Binder.getCallingPid())) return false
        val context = verifier.systemContext() ?: return false
        val user = UserHandle.getUserHandleForUid(uid)
        return actionHandler.post {
            val current = control.snapshot()
            if (current.epoch == configuration.epoch && current.gestureAction(gesture) == action) {
                runCatching {
                    val userContext = createContextAsUser.invoke(context, user, 0)
                        ?: error("Missing context for Home gesture")
                    CommonGesture.doAction(userContext, action)
                }.onFailure { MLog.e(it, "NativeHomeBridge") }
            }
        }
    }
}
