# Keep kotlinx.serialization classes
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep InnerTubeX v0.14.0 & QuackJS (JS cipher engine) classes for R8/ProGuard
-keep class com.metrolist.innertubex.** { *; }
-dontwarn com.metrolist.innertubex.**
-keep class meow.nyx.quackjs.** { *; }
-dontwarn meow.nyx.quackjs.**

# Keep Ktor & OkHttp engine internals
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**
-keep class okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# Keep Media3 / ExoPlayer classes
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Keep native methods if QuackJS or Media3 uses JNI
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep app data models and XML/JSON parsers used by lyrics/source serialization
-keep class com.bitchord.app.model.** { *; }
-dontwarn org.xmlpull.v1.**
-dontwarn javax.annotation.**
-dontwarn java.lang.management.**

