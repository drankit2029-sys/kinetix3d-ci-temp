# Consumer R8 rules for :engine-media (Rust libkinetix_audio.so JNI + MediaCodec)
-keep class com.kinetix3d.media.KinetixAudioNative {
    public static final com.kinetix3d.media.KinetixAudioNative INSTANCE;
    native <methods>;
    *;
}
-keepclasseswithmembernames,includedescriptorclasses class com.kinetix3d.media.** {
    native <methods>;
}
