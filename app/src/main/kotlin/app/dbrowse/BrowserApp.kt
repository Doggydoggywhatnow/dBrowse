package app.dbrowse

data class BrowserApp(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val isSystemApp: Boolean,
    val isDefault: Boolean,
    val protection: ProtectionReason?,
) {
    val removeMethod: RemoveMethod get() = Policy.methodFor(isSystemApp)
    val isProtected: Boolean get() = protection != null
}
