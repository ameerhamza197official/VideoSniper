# ── VideoSniper ProGuard Rules ────────────────────────────────────────────────

# Keep all app source classes (accessibility service, broadcast receivers, etc.)
-keep class com.videosniper.downloader.** { *; }

# ── OkHttp ────────────────────────────────────────────────────────────────────
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }

# ── Gson ──────────────────────────────────────────────────────────────────────
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
# Keep data classes used by Gson serialization
-keepclassmembers class com.videosniper.downloader.DownloadLogEntry { *; }

# ── Kotlin Coroutines ─────────────────────────────────────────────────────────
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**

# ── AndroidX ──────────────────────────────────────────────────────────────────
-keep class androidx.** { *; }
-keep interface androidx.** { *; }

# ── Material Components ───────────────────────────────────────────────────────
-keep class com.google.android.material.** { *; }

# ── Kotlin metadata ───────────────────────────────────────────────────────────
-keepattributes *Annotation*, Signature, Exception
-keepattributes EnclosingMethod
-keepattributes InnerClasses
