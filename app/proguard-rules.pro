# The Shizuku user service is instantiated by class name inside the privileged
# shell process, and its AIDL stub is resolved by transaction code. Keep both
# untouched so R8 can never rename or strip them.
-keep class app.dbrowse.shell.** { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

# Strip all android.util.Log calls from release builds (nothing is logged).
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
}
