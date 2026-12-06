# Kinetix3D Studio release keep rules (Phase 6D R8).
#
# Covers the JNI surfaces (Filament, gltfio, KinetixAudioNative), kotlinx
# serialization (generated $serializer + Companion.serializer() plus the
# custom persistent collections serializers), Compose runtime/UI reflection,
# and Media3/MediaCodec entry points.

# ---- Filament / gltfio JNI ----
-keep class com.google.android.filament.** { *; }
-keep class com.google.android.filament.utils.** { *; }
-keep class com.google.android.filament.gltfio.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class com.google.android.filament.** {
    native <methods>;
}

# ---- Kinetix audio native (Rust cpal/AAudio bridge) ----
-keep class com.kinetix3d.media.KinetixAudioNative { *; }
-keepclasseswithmembernames,includedescriptorclasses class com.kinetix3d.media.KinetixAudioNative {
    native <methods>;
}

# ---- kotlinx.serialization ----
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.kinetix3d.**$$serializer { *; }
-keepclassmembers class com.kinetix3d.** {
    *** Companion;
}
-keepclasseswithmembers class com.kinetix3d.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Persistent collection serializers referenced from @Serializable annotations.
-keep class com.kinetix3d.model.PersistentMapSerializer { *; }
-keep class com.kinetix3d.model.PersistentListSerializer { *; }
-keep class com.kinetix3d.model.PersistentSetSerializer { *; }

# ---- Compose runtime / UI ----
-keep class androidx.compose.runtime.** { *; }
-keep class androidx.compose.ui.platform.** { *; }
-dontwarn androidx.compose.**
# Compose lambdas are invoked reflectively by the runtime slot table.
-keepclassmembers class androidx.compose.runtime.** {
    <methods>;
}

# ---- Media3 / MediaCodec ----
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class android.media.MediaCodec { *; }
-keep class android.media.MediaExtractor { *; }
-keep class android.media.MediaMuxer { *; }
-keep class android.media.MediaMetadataRetriever { *; }
-keepclassmembers class * {
    @android.media.MediaCodec$* <methods>;
}

# ---- App entry points reached from the OS ----
-keep class com.kinetix3d.studio.MainActivity { *; }
-keep class com.kinetix3d.studio.ExportForegroundService { *; }
-keep class com.kinetix3d.studio.KinetixApplication { *; }
-keep class com.kinetix3d.studio.ProxyPreemptionController { *; }
