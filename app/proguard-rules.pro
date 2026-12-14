# The patched services.jar loads this class by name from the APK (DexClassLoader) and casts it
# to its own copy of PreventRunningHook, so neither may be renamed, merged or stripped.
-keep interface com.android.server.am.PreventRunningHook { *; }
-keep class me.piebridge.prevent.framework.PreventRunning implements com.android.server.am.PreventRunningHook {
    public <init>();
    public *;
}
