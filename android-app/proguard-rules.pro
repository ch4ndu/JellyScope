# kotlinx-serialization: keep generated serializers for our DTOs
-keepclassmembers class com.jellyscope.** {
    *** Companion;
}
-keepclasseswithmembers class com.jellyscope.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Media3 extension renderers and LibVLC discover native entry points by name.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class org.videolan.libvlc.** { *; }

# R8 can replace the Datagram argument with Kotlin Unit, making Android reject
# the UDP sender before Jellyfin discovery starts. Preserve just this method.
-keepclassmembers,allowobfuscation class io.ktor.network.sockets.DatagramSendChannel {
    boolean trySendImpl(io.ktor.network.sockets.Datagram);
}
