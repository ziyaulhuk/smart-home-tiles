# =============================================================
# Alexa Home — app-specific R8/ProGuard rules.
#
# The platform config (proguard-android-optimize.txt) and every
# library's consumer rules (Compose, Glance, WorkManager,
# DataStore, OkHttp, …) are applied automatically; everything
# below is specific to this app.
# =============================================================

# --- Home-screen widgets (Glance) -----------------------------
# The launcher instantiates widget receivers by class name from
# the manifest, and Glance binds GlanceAppWidget subclasses
# reflectively. Keep both intact.
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { *; }

# --- Logging ---------------------------------------------------
# Strip verbose log calls in release; keep errors for field
# diagnosis (they carry command/confirmation context).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}
