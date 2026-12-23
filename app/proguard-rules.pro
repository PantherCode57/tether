# Tor usa estas clases desde código nativo.
-keepattributes Exceptions
-keep class org.torproject.jni.** { *; }
-keep class net.freehaven.tor.control.** { *; }

# Las llamadas (WebRTC) también se usan desde código nativo.
-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }
-keep class J.** { *; }
-dontwarn org.webrtc.**
-dontwarn org.jni_zero.**
