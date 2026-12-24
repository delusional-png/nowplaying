-keep class com.discord.socialsdk.** { *; }
-keep class com.delusional.nowplaying.discord.** { *; }
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
-dontwarn com.discord.socialsdk.**

# Keep all native JNI methods
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
