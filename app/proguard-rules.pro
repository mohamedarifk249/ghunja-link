-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
# The live-video engine calls these from native code by name.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
