package app.dbrowse.shell

/** Validation and protection rules shared by the app and the privileged helper. */
object PackageNames {
    private val VALID = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    /** True for a syntactically valid Android application id. Rejects anything shell-meaningful. */
    fun isValid(name: String): Boolean = name.length in 3..255 && VALID.matches(name)

    /**
     * Packages that must never be removed, no matter who asks. None of these are browsers;
     * this is a second line of defence behind the UI policy.
     */
    val CRITICAL: Set<String> = setOf(
        "android",
        "app.dbrowse",
        "moe.shizuku.privileged.api",
        "com.android.shell",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.providers.settings",
        "com.android.inputmethod.latin",
    )
}
