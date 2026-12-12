# Keep data-layer serialization models for R8
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.keephub.core.data.**$$serializer { *; }
-keepclassmembers class com.keephub.core.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.keephub.core.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
