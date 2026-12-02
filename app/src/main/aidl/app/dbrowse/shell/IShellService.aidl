package app.dbrowse.shell;

/**
 * Narrow interface to the privileged helper that Shizuku runs as the adb "shell" user.
 *
 * Deliberately NOT a generic "run command" API: every method maps to exactly one fixed
 * `pm` invocation, and the helper validates package names before using them.
 *
 * All results are encoded as "<exit code>\n<combined stdout/stderr>".
 */
interface IShellService {
    // Destroy method reserved by Shizuku.
    void destroy() = 16777114;

    // pm uninstall [-k] --user <userId> <packageName>   (-k = keep data, only when keepData is true)
    String uninstallForUser(String packageName, int userId, boolean keepData) = 1;

    // pm install-existing --user <userId> <packageName>
    String installExisting(String packageName, int userId) = 2;

    // pm list packages --user <userId> [-u]
    String listPackages(int userId, boolean includeUninstalled) = 3;
}
