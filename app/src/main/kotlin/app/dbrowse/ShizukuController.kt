package app.dbrowse

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import app.dbrowse.shell.IShellService
import app.dbrowse.shell.ShellService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

sealed interface ShizukuStatus {
    data object NotInstalled : ShizukuStatus
    data object NotRunning : ShizukuStatus
    data object Unsupported : ShizukuStatus
    data class NeedsPermission(val deniedPermanently: Boolean) : ShizukuStatus
    data object Connecting : ShizukuStatus
    data class Ready(val runningAsRoot: Boolean) : ShizukuStatus
}

/** Tracks Shizuku's state and owns the connection to the privileged [IShellService]. */
class ShizukuController(private val context: Context) {
    private val _status = MutableStateFlow<ShizukuStatus>(ShizukuStatus.NotRunning)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    @Volatile
    var service: IShellService? = null
        private set

    private var bound = false

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShellService::class.java.name),
    )
        .processNameSuffix("shell")
        .tag("dbrowse-shell")
        .version(SERVICE_VERSION)
        .daemon(false)
        .debuggable(false)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) return
            service = IShellService.Stub.asInterface(binder)
            _status.value = ShizukuStatus.Ready(runningAsRoot = runCatching { Shizuku.getUid() == 0 }.getOrDefault(false))
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            bound = false
            refresh()
        }
    }

    private val onBinderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val onBinderDead = Shizuku.OnBinderDeadListener {
        service = null
        bound = false
        refresh()
    }
    private val onPermissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(onBinderReceived)
        Shizuku.addBinderDeadListener(onBinderDead)
        Shizuku.addRequestPermissionResultListener(onPermissionResult)
        refresh()
    }

    fun stop() {
        Shizuku.removeBinderReceivedListener(onBinderReceived)
        Shizuku.removeBinderDeadListener(onBinderDead)
        Shizuku.removeRequestPermissionResultListener(onPermissionResult)
        if (bound) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, connection, false) }
            bound = false
        }
        service = null
    }

    fun refresh() {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            service = null
            bound = false
            _status.value = if (isShizukuInstalled()) ShizukuStatus.NotRunning else ShizukuStatus.NotInstalled
            return
        }
        if (runCatching { Shizuku.isPreV11() || Shizuku.getVersion() < MIN_SHIZUKU_VERSION }.getOrDefault(true)) {
            _status.value = ShizukuStatus.Unsupported
            return
        }
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!granted) {
            val denied = runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
            _status.value = ShizukuStatus.NeedsPermission(deniedPermanently = denied)
            return
        }
        if (service != null) {
            _status.value = ShizukuStatus.Ready(runningAsRoot = runCatching { Shizuku.getUid() == 0 }.getOrDefault(false))
            return
        }
        if (!bound) {
            _status.value = ShizukuStatus.Connecting
            bound = runCatching { Shizuku.bindUserService(userServiceArgs, connection) }.isSuccess
        }
    }

    /** uid Shizuku's server runs as: 2000 = adb shell, 0 = root. Null when unavailable. */
    fun serverUid(): Int? = runCatching { Shizuku.getUid() }.getOrNull()

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }
    }

    private fun isShizukuInstalled(): Boolean =
        runCatching { context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0) }.isSuccess

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

        // Bump whenever IShellService changes so Shizuku replaces a stale running service.
        private const val SERVICE_VERSION = 2
        private const val REQUEST_CODE = 0xdb
        private const val MIN_SHIZUKU_VERSION = 11
    }
}
