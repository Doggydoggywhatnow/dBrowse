package app.dbrowse

import app.dbrowse.shell.CommandResult
import app.dbrowse.shell.CommandRunner
import app.dbrowse.shell.PackageNames
import app.dbrowse.shell.ShellOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {
    @Test fun webViewProviderIsProtected() {
        assertEquals(
            ProtectionReason.WEBVIEW_PROVIDER,
            Policy.protection("app.vanadium.webview", "app.dbrowse", "app.vanadium.webview"),
        )
    }

    @Test fun vanadiumBrowserIsNotProtectedWhenWebViewIsSeparate() {
        assertNull(Policy.protection("app.vanadium.browser", "app.dbrowse", "app.vanadium.webview"))
    }

    @Test fun selfAndCriticalAreProtected() {
        assertEquals(ProtectionReason.SELF, Policy.protection("app.dbrowse", "app.dbrowse", null))
        assertEquals(ProtectionReason.CRITICAL, Policy.protection("com.android.systemui", "app.dbrowse", null))
    }

    @Test fun methodDependsOnSystemFlag() {
        assertEquals(RemoveMethod.SHIZUKU, Policy.methodFor(true))
        assertEquals(RemoveMethod.SYSTEM_DIALOG, Policy.methodFor(false))
    }

    @Test fun userIdFromUid() {
        assertEquals(0, Policy.userIdFromUid(10_234))
        assertEquals(10, Policy.userIdFromUid(1_010_234))
    }

    @Test fun adbCommandsRejectInvalidNames() {
        assertEquals(
            "adb shell pm uninstall --user 0 app.vanadium.browser",
            Policy.adbUninstallCommand("app.vanadium.browser", 0),
        )
        assertNull(Policy.adbUninstallCommand("a.b; rm -rf /", 0))
        assertNull(Policy.adbRestoreCommand("x", 0))
    }

    @Test fun packageNameValidation() {
        assertTrue(PackageNames.isValid("org.mozilla.firefox_beta"))
        assertFalse(PackageNames.isValid("evil package"))
        assertFalse(PackageNames.isValid("a.b$(id)"))
        assertFalse(PackageNames.isValid("--user"))
        assertFalse(PackageNames.isValid(""))
    }

    @Test fun listParserIgnoresNoise() {
        val parsed = PackageListParser.parse("package:app.vanadium.browser\nWarning: foo\n  package:com.android.chrome  \npackage:bad name")
        assertEquals(setOf("app.vanadium.browser", "com.android.chrome"), parsed)
    }

    @Test fun commandResultRoundTrips() {
        val encoded = CommandResult(0, "Success").encode()
        assertEquals(CommandResult(0, "Success"), CommandResult.decode(encoded))
        assertEquals(-1, CommandResult.decode("garbage").exitCode)
        assertEquals(-1, CommandResult.decode(null).exitCode)
    }

    @Test fun shellOpsBuildsFixedArgumentVectors() {
        val seen = mutableListOf<List<String>>()
        val ops = ShellOps(CommandRunner { seen += it; CommandResult(0, "Success") })
        ops.uninstallForUser("app.vanadium.browser", 0)
        ops.installExisting("app.vanadium.browser", 10)
        ops.listPackages(0, true)
        ops.uninstallForUser("app.vanadium.browser", 0, keepData = true)
        ops.disableForUser("app.vanadium.browser", 0)
        ops.enableForUser("app.vanadium.browser", 0)
        ops.listDisabledPackages(0)
        assertEquals(listOf("/system/bin/pm", "uninstall", "--user", "0", "app.vanadium.browser"), seen[0])
        assertEquals(listOf("/system/bin/pm", "install-existing", "--user", "10", "app.vanadium.browser"), seen[1])
        assertEquals(listOf("/system/bin/pm", "list", "packages", "--user", "0", "-u"), seen[2])
        assertEquals(listOf("/system/bin/pm", "uninstall", "-k", "--user", "0", "app.vanadium.browser"), seen[3])
        assertEquals(listOf("/system/bin/pm", "disable-user", "--user", "0", "app.vanadium.browser"), seen[4])
        assertEquals(listOf("/system/bin/pm", "enable", "--user", "0", "app.vanadium.browser"), seen[5])
        assertEquals(listOf("/system/bin/pm", "list", "packages", "-d", "--user", "0"), seen[6])
    }

    @Test fun shellOpsRefusesBadInput() {
        var ran = false
        val ops = ShellOps(CommandRunner { ran = true; CommandResult(0, "") })
        assertFalse(ops.uninstallForUser("android", 0).isSuccess)
        assertFalse(ops.uninstallForUser("app.dbrowse", 0).isSuccess)
        assertFalse(ops.uninstallForUser("moe.shizuku.privileged.api", 0).isSuccess)
        assertFalse(ops.uninstallForUser("x; reboot", 0).isSuccess)
        assertFalse(ops.uninstallForUser("app.vanadium.browser", -1).isSuccess)
        assertFalse(ops.listPackages(-1, false).isSuccess)
        assertFalse(ops.disableForUser("com.android.systemui", 0).isSuccess)
        assertFalse(ops.enableForUser("x; reboot", 0).isSuccess)
        assertFalse(ops.listDisabledPackages(-1).isSuccess)
        assertFalse(ran)
    }
}
