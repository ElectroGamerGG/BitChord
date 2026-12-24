# Preserve foreground playback service and media button receiver entry points.
-keep class com.bitchord.lite.service.MusicService { *; }
-keep class androidx.media.session.MediaButtonReceiver { *; }
-keepattributes *Annotation*,EnclosingMethod,InnerClasses
-dontwarn kotlin.jvm.internal.**
