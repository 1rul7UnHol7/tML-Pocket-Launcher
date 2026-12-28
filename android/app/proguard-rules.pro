# Keep JNI entry points, native callbacks, and runtime reflection targets.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Tighten release DEX size while preserving package locality for better DEFLATE compression and crash-log readability (Log.i/w/e retained).
-allowaccessmodification
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# SDL Java/JNI bindings and native-to-Java callback on GameHostActivity
-keep class org.libsdl.app.** { *; }
-keepclassmembers class app.com.tmlpocket.feature.game.GameHostActivity {
    public int messageboxShowMessageBox(int, java.lang.String, java.lang.String, int[], int[], java.lang.String[], int[]);
}

# .NET 10 / 11 Android TLS proxy trust manager (resolved via JNI by CoreCLR crypto library)
-keep class net.dot.android.crypto.** { *; }

# App JNI bridges & native progress callback
-keep class app.com.tmlpocket.core.platform.AndroidBridge { *; }
-keep class app.com.tmlpocket.core.platform.NativeCoreClr { *; }
-keep class app.com.tmlpocket.feature.game.DiscordPresence { *; }
-keep class app.com.tmlpocket.feature.game.InlineControlName { *; }
-keep class app.com.tmlpocket.feature.installation.MobileTerrariaConverter { *; }
-keep class app.com.tmlpocket.feature.launcher.ui.RustUiBridge { *; }
-keep interface app.com.tmlpocket.feature.installation.platform.MobileTerrariaPackage$Progress { *; }
-keep class * implements app.com.tmlpocket.feature.installation.platform.MobileTerrariaPackage$Progress {
    boolean update(java.lang.String, int, int);
}

# Optional Discord Social SDK & ReLinker reflection
-keep class com.discord.socialsdk.** { *; }
-dontwarn com.discord.socialsdk.**
-dontwarn com.getkeepsafe.relinker.**

# Optional codecs referenced dynamically by Apache Commons Compress
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn javax.naming.**

# Native Wayland callbacks use their original binary names.
-keep class com.droiddeck.launcher.wayland.WaylandCompositor { *; }
