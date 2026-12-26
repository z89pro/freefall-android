# Keep kotlinx.serialization generated serializers for Freefall protocol DTOs.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.freefall.android.protocol.**$$serializer { *; }
-keepclassmembers class dev.freefall.android.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class dev.freefall.android.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}
