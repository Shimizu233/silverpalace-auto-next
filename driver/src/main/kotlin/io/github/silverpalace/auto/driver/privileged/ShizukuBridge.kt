package io.github.silverpalace.auto.driver.privileged

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import io.github.silverpalace.auto.driver.a11y.AccessibilityAutoHealer
import rikka.shizuku.Shizuku
import rikka.sui.Sui
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class ShizukuState(
    val installed: Boolean,
    val isSui: Boolean,
    val running: Boolean,
    val granted: Boolean,
)

/**
 * Shizuku / Sui (`13.1.5`) binding wrapper with the `unbind(false)` -> `unbind(true)` cache fix.
 */
class ShizukuBridge(private val context: Context) {
    @Volatile
    private var remote: IBinder? = null

    private var connection: ServiceConnection? = null
    private var permissionListener: Shizuku.OnRequestPermissionResultListener? = null

    @Suppress("DEPRECATION")
    private val serviceVersion: Int by lazy {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionCode }.getOrDefault(1)
    }

    private fun userServiceArgs(): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(ComponentName(context, PrivilegedInputService::class.java))
            .tag("sp.input")
            .processNameSuffix("input")
            .version(serviceVersion)
            .daemon(false)

    fun state(): ShizukuState {
        val installed = runCatching {
            context.packageManager.getApplicationInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
        val isSui = runCatching { Sui.isSui() }.getOrDefault(false)
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return ShizukuState(installed || isSui, isSui, running, granted)
    }

    fun requestPermission(requestCode: Int = REQUEST_CODE): Boolean {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) return false
        return runCatching { Shizuku.requestPermission(requestCode); true }.getOrDefault(false)
    }

    fun ensureConnected(timeoutMs: Long = 5_000L): Boolean {
        if (remote?.isBinderAlive == true) return true
        val st = state()
        if (!st.running || !st.granted) return false
        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                remote = service
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
            }
        }
        connection = conn
        runCatching { Shizuku.bindUserService(userServiceArgs(), conn) }.onFailure { return false }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return remote?.isBinderAlive == true
    }

    fun registerPermissionListener(onResult: () -> Unit) {
        unregisterPermissionListener()
        val listener = Shizuku.OnRequestPermissionResultListener { _, _ -> onResult() }
        permissionListener = listener
        runCatching { Shizuku.addRequestPermissionResultListener(listener) }
    }

    fun unregisterPermissionListener() {
        val listener = permissionListener ?: return
        permissionListener = null
        runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
    }

    fun disconnect() {
        unregisterPermissionListener()
        val conn = connection ?: return
        connection = null
        remote = null
        val args = userServiceArgs()
        // Workaround for Shizuku 13.1.5 local callback cache retention.
        runCatching { Shizuku.unbindUserService(args, conn, false) }
        runCatching { Shizuku.unbindUserService(args, conn, true) }
    }

    fun tap(x: Int, y: Int, holdMs: Long = 60L, displayId: Int = 0): Boolean {
        val binder = remote?.takeIf { it.isBinderAlive } ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedInputService.INTERFACE_DESCRIPTOR)
            data.writeFloat(x.toFloat())
            data.writeFloat(y.toFloat())
            data.writeLong(holdMs)
            data.writeInt(displayId)
            binder.transact(PrivilegedInputService.TX_TAP, data, reply, 0)
            reply.readException()
            reply.readInt() == 1
        } catch (_: Exception) {
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** Grants `WRITE_SECURE_SETTINGS` through Shizuku and reads back the actual permission state. */
    fun grantSecureSettings(): Boolean {
        if (!ensureConnected()) return false
        val binder = remote ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(PrivilegedInputService.INTERFACE_DESCRIPTOR)
            data.writeString(context.packageName)
            binder.transact(PrivilegedInputService.TX_GRANT_SECURE_SETTINGS, data, reply, 0)
            reply.readException()
        } catch (_: Exception) {
            return false
        } finally {
            data.recycle()
            reply.recycle()
        }
        return AccessibilityAutoHealer.hasWriteSecureSettings(context)
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val REQUEST_CODE = 5101
    }
}
