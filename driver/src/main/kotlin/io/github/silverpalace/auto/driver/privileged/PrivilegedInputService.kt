package io.github.silverpalace.auto.driver.privileged

import android.content.Context
import android.hardware.input.InputManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import kotlin.system.exitProcess

/**
 * Shizuku `UserService` running under UID 2000 (shell) or UID 0 (root).
 * Uses reflection strictly inside this privileged process (no hidden-API bypass library needed)
 * and resolves [InputManager] via `Context.getSystemService` for Android 17 compatibility.
 */
class PrivilegedInputService : Binder {
    private val serviceContext: Context?

    constructor() : super() {
        this.serviceContext = resolveSystemContext()
    }

    @Suppress("unused")
    constructor(context: Context) : super() {
        this.serviceContext = context
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            TX_PING -> {
                data.enforceInterface(INTERFACE_DESCRIPTOR)
                reply?.writeNoException()
                reply?.writeInt(android.os.Process.myUid())
                return true
            }
            TX_TAP -> {
                data.enforceInterface(INTERFACE_DESCRIPTOR)
                val x = data.readFloat()
                val y = data.readFloat()
                val holdMs = data.readLong().coerceIn(20L, 1_000L)
                val displayId = data.readInt()
                val ok = runCatching { injectTap(x, y, holdMs, displayId) }.getOrDefault(false)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_GRANT_SECURE_SETTINGS -> {
                data.enforceInterface(INTERFACE_DESCRIPTOR)
                val pkg = data.readString().orEmpty()
                val ok = runCatching { grantSecureSettings(pkg) }.getOrDefault(false)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_DESTROY -> {
                exitProcess(0)
            }
        }
        return super.onTransact(code, data, reply, flags)
    }

    private fun injectTap(x: Float, y: Float, holdMs: Long, displayId: Int): Boolean {
        val ctx = serviceContext ?: resolveSystemContext() ?: return false
        val im = ctx.getSystemService(InputManager::class.java) ?: return false
        val inject = InputManager::class.java.getMethod(
            "injectInputEvent",
            InputEvent::class.java,
            Int::class.javaPrimitiveType,
        )
        val setDisplayId = runCatching {
            InputEvent::class.java.getDeclaredMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.getOrNull()

        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
            if (displayId != 0) setDisplayId?.invoke(this, displayId)
        }
        try {
            val dOk = inject.invoke(im, down, INJECT_MODE_WAIT_FOR_FINISH) as? Boolean ?: false
            if (!dOk) return false
        } finally {
            down.recycle()
        }
        SystemClock.sleep(holdMs)
        val upTime = SystemClock.uptimeMillis()
        val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
            if (displayId != 0) setDisplayId?.invoke(this, displayId)
        }
        return try {
            inject.invoke(im, up, INJECT_MODE_WAIT_FOR_FINISH) as? Boolean ?: false
        } finally {
            up.recycle()
        }
    }

    private fun grantSecureSettings(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        val userId = android.os.Process.myUid() / 100_000
        val smClass = Class.forName("android.os.ServiceManager")
        val getService = smClass.getMethod("getService", String::class.java)
        val (serviceName, stubClassName) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "permissionmgr" to "android.permission.IPermissionManager\$Stub"
        } else {
            "package" to "android.content.pm.IPackageManager\$Stub"
        }
        val binder = getService.invoke(null, serviceName) as? IBinder ?: return false
        val stub = Class.forName(stubClassName)
        val iface = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder) ?: return false
        val methods = iface.javaClass.methods.filter { it.name == "grantRuntimePermission" }
        val permission = "android.permission.WRITE_SECURE_SETTINGS"

        // Android 15+ uses a 4-arg overload accepting persistentDeviceId ("default:0") or int deviceId.
        val m4Str = methods.firstOrNull { m ->
            m.parameterTypes.size == 4 && m.parameterTypes[2] == String::class.java
        }
        if (m4Str != null) {
            m4Str.invoke(iface, pkg, permission, "default:0", userId)
            return true
        }
        val m4Int = methods.firstOrNull { m ->
            m.parameterTypes.size == 4 && m.parameterTypes[2] == Int::class.javaPrimitiveType
        }
        if (m4Int != null) {
            m4Int.invoke(iface, pkg, permission, 0, userId)
            return true
        }
        val m3 = methods.firstOrNull { it.parameterTypes.size == 3 } ?: return false
        m3.invoke(iface, pkg, permission, userId)
        return true
    }

    private fun resolveSystemContext(): Context? = runCatching {
        val atClass = Class.forName("android.app.ActivityThread")
        val systemMain = atClass.getMethod("systemMain").invoke(null)
        val sysCtx = atClass.getMethod("getSystemContext").invoke(systemMain) as? Context ?: return null
        if (android.os.Process.myUid() == android.os.Process.SHELL_UID) {
            runCatching {
                sysCtx.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY)
            }.getOrDefault(sysCtx)
        } else {
            sysCtx
        }
    }.getOrNull()

    companion object {
        const val INTERFACE_DESCRIPTOR = "io.github.silverpalace.auto.driver.privileged.IPrivilegedInput"
        const val TX_TAP = FIRST_CALL_TRANSACTION + 1
        const val TX_GRANT_SECURE_SETTINGS = FIRST_CALL_TRANSACTION + 2
        const val TX_PING = FIRST_CALL_TRANSACTION + 3
        const val TX_DESTROY = 16777115
        private const val INJECT_MODE_WAIT_FOR_FINISH = 2
    }
}
