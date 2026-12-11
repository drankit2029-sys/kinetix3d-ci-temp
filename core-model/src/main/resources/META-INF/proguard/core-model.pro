# Consumer R8 rules for :core-model (JVM module — single source of truth, auto-consumed by R8)
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, RuntimeVisibleAnnotations
-keep,includedescriptorclasses class com.kinetix3d.model.**$$serializer { *; }
-keep class com.kinetix3d.model.CodecMatrixSerializer { *; }
-keep class com.kinetix3d.model.PersistentMapSerializer { *; }
-keep class com.kinetix3d.model.PersistentListSerializer { *; }
-keep enum com.kinetix3d.model.VideoMime { *; }
-keepclassmembers enum com.kinetix3d.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep @interface com.kinetix3d.model.KinetixPlugin { *; }
-keep @com.kinetix3d.model.KinetixPlugin class * { *; }
-keep class com.kinetix3d.model.KinetixPluginRegistry { *; }
