package app.dbrowse

import app.dbrowse.shell.PackageNames

enum class ProtectionReason { SELF, WEBVIEW_PROVIDER, CRITICAL }

enum class RemoveMethod {
    /** System app: removed for the current user through Shizuku (`pm uninstall --user N`). */
    SHIZUKU,

    /** Ordinary user-installed app: Android's own uninstall dialog. */
    SYSTEM_DIALOG,
}

/** Pure rules: what may be removed, how, and the equivalent adb commands. */
object Policy {
    private const val PER_USER_RANGE = 100_000

    fun userIdFromUid(uid: Int): Int = uid / PER_USER_RANGE

    fun protection(packageName: String, selfPackage: String, webViewPackage: String?): ProtectionReason? = when {
        packageName == selfPackage -> ProtectionReason.SELF
        // Removing the active WebView provider breaks every app that renders web content.
        packageName == webViewPackage -> ProtectionReason.WEBVIEW_PROVIDER
        packageName in PackageNames.CRITICAL -> ProtectionReason.CRITICAL
        else -> null
    }

    fun methodFor(isSystemApp: Boolean): RemoveMethod =
        if (isSystemApp) RemoveMethod.SHIZUKU else RemoveMethod.SYSTEM_DIALOG

    /** Command a user can run from a computer when Shizuku is unavailable; null for an invalid name. */
    fun adbUninstallCommand(packageName: String, userId: Int): String? =
        if (PackageNames.isValid(packageName) && userId >= 0) {
            "adb shell pm uninstall --user $userId $packageName"
        } else null

    fun adbEnableCommand(packageName: String, userId: Int): String? =
        if (PackageNames.isValid(packageName) && userId >= 0) {
            "adb shell pm enable --user $userId $packageName"
        } else null

    fun adbRestoreCommand(packageName: String, userId: Int): String? =
        if (PackageNames.isValid(packageName) && userId >= 0) {
            "adb shell pm install-existing --user $userId $packageName"
        } else null
}

/** Parses `pm list packages` output (lines of `package:<name>`). */
object PackageListParser {
    fun parse(output: String): Set<String> =
        output.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").substringBefore(' ').trim() }
            .filter { PackageNames.isValid(it) }
            .toSet()
}

/** Well-known browsers, used only to recognise a removed browser on the Restore tab. */
object KnownBrowsers {
    val PACKAGES: Set<String> = setOf(
        "app.vanadium.browser",
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.chromium.chrome",
        "com.android.browser",
        "com.brave.browser",
        "com.duckduckgo.mobile.android",
        "com.kiwibrowser.browser",
        "com.microsoft.emmx",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.sec.android.app.sbrowser",
        "com.vivaldi.browser",
        "org.lineageos.jelly",
        "org.mozilla.fenix",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.focus",
        "org.mozilla.klar",
        "org.torproject.torbrowser",
        "us.spotco.fennec_dos",
        "com.mi.globalbrowser",
        "com.google.android.apps.chrome",
    )
}
