-keep class com.anas.ai.automation.JarvisAccessibilityService { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Voice Pipeline ProGuard/R8 Rules (migrated from VOICE_PIPELINE_MIGRATION)
-keep class com.anas.ai.voice.models.** { *; }
-keepattributes Signature
-keepattributes *Annotation*

# Keep Vosk and JNA native libraries & models (optional offline speaker biometrics)
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class net.java.dev.jna.** { *; }
-dontwarn java.awt.**
