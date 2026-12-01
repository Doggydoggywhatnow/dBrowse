package app.dbrowse

import android.content.Context
import app.dbrowse.shell.PackageNames

/**
 * The only data dBrowse persists: package names of browsers it removed, so they can be
 * restored. Stored in app-private storage and excluded from every backup/transfer.
 */
class RemovedStore(context: Context) {
    private val prefs = context.getSharedPreferences("removed", Context.MODE_PRIVATE)

    fun all(): Set<String> =
        (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).filter(PackageNames::isValid).toSet()

    fun add(packageName: String) = write(all() + packageName)

    fun remove(packageName: String) = write(all() - packageName)

    fun retainOnly(keep: Set<String>) = write(all().intersect(keep))

    private fun write(value: Set<String>) {
        prefs.edit().putStringSet(KEY, value).apply()
    }

    private companion object {
        const val KEY = "packages"
    }
}
