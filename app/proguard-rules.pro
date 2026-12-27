# kotlinx.serialization: keep generated serializers for the saved settings and presets.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class com.theremin.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.theremin.**$$serializer { *; }
