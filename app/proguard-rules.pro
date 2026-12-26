# ONNX Runtime JNI callbacks & exceptions
-keep class ai.onnxruntime.** { *; }

# Shizuku / Sui & privileged UserService binder entrypoints
-keep class io.github.silverpalace.auto.driver.privileged.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class rikka.sui.** { *; }

# kotlinx.serialization runtime serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class io.github.silverpalace.auto.core.model.**$$serializer { *; }
-keepclassmembers class io.github.silverpalace.auto.core.model.** { *** Companion; }
-keepclasseswithmembers class io.github.silverpalace.auto.core.model.** { kotlinx.serialization.KSerializer serializer(...); }
-keep enum io.github.silverpalace.auto.core.model.** { *; }
-keep class io.github.silverpalace.auto.core.model.CardSerializer { *; }
