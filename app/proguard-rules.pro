# Keep Kotlinx Serialization models & generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.savsir.skylayer.data.weather.**$$serializer { *; }
-keepclassmembers class com.savsir.skylayer.data.weather.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.savsir.skylayer.domain.model.**$$serializer { *; }
-keepclassmembers class com.savsir.skylayer.domain.model.** {
    *** Companion;
}

# Keep no-arg constructors on Firebase/ML Kit ComponentRegistrars (needed under R8 full mode)
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}
