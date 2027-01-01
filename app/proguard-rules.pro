-keep class dev.hakim.glassvolume.xposed.** { *; }
-keep class dev.hakim.glassvolume.MainActivity {
    public boolean isModuleActive();
}
-keep class dev.hakim.glassvolume.config.** { *; }
-keep class dev.hakim.glassvolume.ui.** { *; }
-dontwarn de.robv.android.xposed.**
