# Preserve serialization entry points for the shared session values.
-keepclassmembers class com.jellyscope.** {
    *** Companion;
}
-keepclasseswithmembers class com.jellyscope.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Native entry points used by the TV player.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class org.videolan.libvlc.** { *; }
