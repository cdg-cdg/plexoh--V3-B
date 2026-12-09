# Plexoh ProGuard / R8 rules
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**

# NewPipeExtractor & Rhino / JSoup / Protobuf
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.jsoup.**

# youtubedl-android & FFmpeg
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.ffmpeg.** { *; }
-dontwarn com.yausername.**

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Room & Hilt / Coroutines
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
