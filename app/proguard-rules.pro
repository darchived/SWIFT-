# SWIFT R8 / ProGuard Obfuscation & Anti-Decompile Rules
-repackageclasses 'o'
-allowaccessmodification
-optimizationpasses 5
-overloadaggressively
-renamesourcefileattribute SourceFile
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod

# Strip debug/info/verbose logging calls in release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# Keep Room entities, DAOs, and Database implementations
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-dontwarn androidx.room.**

# Keep Security Crypto / Tink primitives
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**

# Keep Firebase, Firestore, Auth, App Check & AI Logic models
-keepclassmembers class com.example.data.model.** { *; }
-keepattributes *Annotation*,Signature
-dontwarn com.google.firebase.**
-dontwarn okhttp3.**
-dontwarn okio.**
