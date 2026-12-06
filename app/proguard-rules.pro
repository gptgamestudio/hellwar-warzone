# Production R8 / ProGuard rules for Helicopter War (com.hellwar.game)

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Kotlin metadata and runtime reflection used by Firebase / Credential Manager / Coroutines
-keep class kotlin.Metadata { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <methods>;
    @androidx.annotation.Keep <fields>;
}

# Preserve Firebase Firestore & Cloud Authority data models serialized via SDK
-keep class com.example.game.model.** { *; }
-keep class com.example.game.network.** { *; }
-keep class com.example.game.ads.** { *; }
-keep class com.example.game.engine.** { *; }

# Google Play Services Ads & User Messaging Platform (UMP)
-keep class com.google.android.gms.ads.** { *; }
-keep class com.google.android.ump.** { *; }
-dontwarn com.google.android.gms.ads.**

# AndroidX Credentials & Google Sign-In
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**

# Coroutines fast-service-loader stability
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**
