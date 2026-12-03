# ProGuard / R8 hardening rules for Vuz Tool v2.1.0
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Preserve Moshi, Retrofit, OkHttp & Kotlin Serialization / Data Models
-keep class com.example.data.model.** { *; }
-keep class com.example.data.local.** { *; }
-keep class com.example.data.remote.** { *; }
-keep class com.example.security.CryptoVault$** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json *;
    @com.squareup.moshi.JsonClass *;
}

# Preserve Room DAOs & Entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Preserve Shizuku Binder IPC
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# Keep Firebase / Credentials
-keepclassmembers class com.google.firebase.** { *; }
-dontwarn okhttp3.**
-dontwarn retrofit2.**
