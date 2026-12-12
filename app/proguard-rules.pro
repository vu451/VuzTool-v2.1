# ProGuard / R8 hardening rules for Kim Vũ (VuzTool v3.0.0)
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Preserve Kotlin metadata & Moshi, Retrofit, OkHttp / Data Models
-keep class kotlin.Metadata { *; }
-keep class com.example.data.model.** { *; }
-keep class com.example.data.local.** { *; }
-keep class com.example.data.remote.** { *; }
-keep class com.example.core.** { *; }
-keep class com.example.security.** { *; }
-keep class com.example.tools.** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json *;
    @com.squareup.moshi.JsonClass *;
}

# Preserve Room DAOs & Entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Preserve Glance Widgets & WorkManager Workers (reflection instantiation)
-keep class com.example.widget.** { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidget
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Preserve Tink & BouncyCastle (Ed25519 / X25519)
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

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
