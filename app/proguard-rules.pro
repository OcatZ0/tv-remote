# Security providers and the adb library are looked up by name at runtime, so R8 must keep them.
-keep class io.github.muntashirakon.adb.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class android.sun.security.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn android.sun.security.**
-dontwarn javax.naming.**
