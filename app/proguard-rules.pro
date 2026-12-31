# Keep kotlinx.serialization serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.antigravity.widget.data.**$$serializer { *; }
-keepclassmembers class com.antigravity.widget.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.antigravity.widget.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
