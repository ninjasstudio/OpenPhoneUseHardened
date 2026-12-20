-dontobfuscate
-dontoptimize
-keep class com.phoneuse.hardened.MainActivity { *; }
-keep class com.phoneuse.hardened.Screen { *; }
-keep class com.phoneuse.hardened.Routine { *; }
-keep class com.phoneuse.hardened.PhoneUse { *; }
-keep class com.phoneuse.hardened.Native { *; }
-dontwarn org.jetbrains.annotations.**
-keep class com.phoneuse.hardened.LiveService { *; }
# JNI callbacks are resolved by class and method name from the pinned native AAR.
-keep class org.webrtc.** { *; }
-dontwarn androidx.annotation.**
# WebRTC's JNI_OnLoad resolves JniZero by name before a peer can be created.
-keep class org.jni_zero.** { *; }
# The Android SDK archive omits the optional custom class-loader bridge.
-dontwarn org.jni_zero.JniZeroJni
