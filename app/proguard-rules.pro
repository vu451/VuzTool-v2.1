# ProGuard / R8 hardening rules for Kim Vũ v1.0.0
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Preserve Moshi, Retrofit, OkHttp & Kotlin Serialization / Data Models
-keep class com.example.data.model.** { *; }
-keep class com.example.data.local.** { *; }
-keep class com.example.data.remote.** { *; }
-keep class com.example.core.** { *; }
-keep class com.example.security.** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json *;
    @com.squareup.moshi.JsonClass *;
}

# Preserve Room DAOs & Entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Preserve Tink & Cryptography
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**

# Preserve Shizuku Binder IPC
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# Keep Firebase, Firebase AI Logic, App Check & Credentials
-keep class com.google.firebase.** { *; }
-keepclassmembers class com.google.firebase.** { *; }
-keep class com.google.firebase.ai.** { *; }
-keep class com.google.firebase.appcheck.** { *; }
-dontwarn com.google.firebase.**
-dontwarn kotlinx.coroutines.**
-dontwarn okhttp3.**
-dontwarn retrofit2.**
