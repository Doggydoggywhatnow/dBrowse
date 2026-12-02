package app.dbrowse.shell

import kotlin.system.exitProcess

/**
 * Runs inside the privileged process that Shizuku starts (adb "shell" uid, or root).
 * Shizuku instantiates it by class name, so it needs a public no-arg constructor.
 * Only the app that owns this class can obtain its binder.
 */
class ShellService : IShellService.Stub() {
    private val ops = ShellOps(ProcessRunner())

    override fun destroy() {
        exitProcess(0)
    }

    override fun uninstallForUser(packageName: String, userId: Int, keepData: Boolean): String =
        ops.uninstallForUser(packageName, userId, keepData).encode()

    override fun installExisting(packageName: String, userId: Int): String =
        ops.installExisting(packageName, userId).encode()

    override fun listPackages(userId: Int, includeUninstalled: Boolean): String =
        ops.listPackages(userId, includeUninstalled).encode()

    override fun disableForUser(packageName: String, userId: Int): String =
        ops.disableForUser(packageName, userId).encode()

    override fun enableForUser(packageName: String, userId: Int): String =
        ops.enableForUser(packageName, userId).encode()

    override fun listDisabledPackages(userId: Int): String =
        ops.listDisabledPackages(userId).encode()
}
