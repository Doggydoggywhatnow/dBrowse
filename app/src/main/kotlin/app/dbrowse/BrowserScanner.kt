package app.dbrowse

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.webkit.WebView

/**
 * Finds installed browsers by asking Android which apps handle http(s) links. Package
 * visibility comes from the narrow <queries> entry in the manifest, so the app never needs
 * QUERY_ALL_PACKAGES and cannot see (or report) any other installed app.
 */
class BrowserScanner(
    private val pm: PackageManager,
    private val selfPackage: String,
) {
    fun scan(): List<BrowserApp> {
        val webViewPackage = runCatching { WebView.getCurrentWebViewPackage()?.packageName }.getOrNull()
        val defaultPackage = defaultBrowserPackage()

        val resolved = LinkedHashMap<String, ResolveInfo>()
        for (scheme in listOf("https", "http")) {
            for (info in query(viewIntent(scheme))) {
                if (!isRealBrowserFilter(info)) continue
                resolved.putIfAbsent(info.activityInfo.packageName, info)
            }
        }

        return resolved.values.mapNotNull { info ->
            val pkg = info.activityInfo.packageName
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
            BrowserApp(
                packageName = pkg,
                label = pm.getApplicationLabel(appInfo).toString(),
                versionName = runCatching { pm.getPackageInfo(pkg, 0).versionName }.getOrNull(),
                isSystemApp = appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                isDefault = pkg == defaultPackage,
                protection = Policy.protection(pkg, selfPackage, webViewPackage),
            )
        }.sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
    }

    private fun viewIntent(scheme: String) =
        Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)

    /** A real browser's filter has no host restriction; app-specific link handlers do. */
    private fun isRealBrowserFilter(info: ResolveInfo): Boolean =
        info.filter?.let { it.countDataAuthorities() == 0 } ?: true

    private fun defaultBrowserPackage(): String? {
        val resolved = pm.resolveActivity(viewIntent("https"), PackageManager.MATCH_DEFAULT_ONLY)
        val pkg = resolved?.activityInfo?.packageName
        // "android" is the chooser: no default browser is set.
        return pkg?.takeIf { it != "android" }
    }

    @Suppress("DEPRECATION")
    private fun query(intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        } else {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
}
