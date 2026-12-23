# R8 keep rules for KaziPulse release builds.
# ML Kit and LiteRT load native libraries and resolve some classes from JNI, so keep their
# public surface intact. Everything else (our Kotlin, Compose, AndroidX, WorkManager) is
# shrunk/obfuscated normally, using the consumer rules shipped inside each AAR.

-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_face_bundled.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.mlkit.**
