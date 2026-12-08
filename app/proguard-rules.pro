# Keep JNI native bridge and native method signatures
-keep class com.mizz.player.nativeengine.** { *; }
-keepclassmembers class com.mizz.player.nativeengine.** {
    native <methods>;
}

# Keep kotlinx.serialization models, companions, and generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.mizz.player.**$$serializer { *; }
-keepclassmembers class com.mizz.player.** {
    *** Companion;
}
-keepclasseswithmembers class com.mizz.player.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.mizz.player.audio.explore.** { *; }
-keep class com.mizz.player.audio.model.** { *; }
-keep class com.mizz.player.library.model.** { *; }
-keep class com.mizz.player.library.db.** { *; }
-keep class com.mizz.player.dsp.model.** { *; }

# Keep fallback pure-Java MP3 encoder packages actually used (excludes unused desktop javax.sound wrapper)
-keep class de.sciss.jump3r.mp3.** { *; }
-keep class de.sciss.jump3r.mpg.** { *; }
-dontwarn javax.sound.sampled.**

# Keep source file and line numbers for readable crash traces
-keepattributes SourceFile,LineNumberTable
