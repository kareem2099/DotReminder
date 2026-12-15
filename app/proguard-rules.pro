# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /home/kareem/Android/Sdk/tools/proguard/proguard-android-optimize.txt

-dontwarn sun.misc.Perf

# Room / WorkManager (R8 full mode strips reflection-instantiated _Impl no-arg constructors)
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.InputMerger {
    public <init>();
}
-keep class * implements androidx.startup.Initializer {
    public <init>();
}

# Preserve Firestore / Gson model field names
-keep class com.FreeRave.remindme.model.** { *; }
-keep class com.FreeRave.remindme.data.SavedPlace { *; }
-keep class com.FreeRave.remindme.screens.ai.** { *; }
