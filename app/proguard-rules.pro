# Tor usa estas clases desde código nativo.
-keepattributes Exceptions
-keep class org.torproject.jni.** { *; }
-keep class net.freehaven.tor.control.** { *; }
