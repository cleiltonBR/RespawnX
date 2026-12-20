# R8 for both build types: shrinking and optimizing the Kotlin and Compose
# code (unshrunk, the debug APK carried 28 MB of dex; interpreted, it made the
# library stutter on fast scrolls).

# JNI: native methods are found by their class's and their own names
# (Java_com_rfandango_haku_1x_NativeCoreActivity_nativeSetPad, ...); the
# classes that hold them stay whole, unmerged and unrenamed.
-keepclasseswithmembers,includedescriptorclasses class * {
    native <methods>;
}

# The folder game's bridge is called only from native code, by name and
# signature (GetMethodID in native/app/app_main.c). Without this keep, R8
# sees no Java caller and removes openDocument even in the debug build
# (which is minified too, just not obfuscated), so every folder game fails
# to open default.xbe.
-keep class com.rfandango.haku_x.FolderDiscBridge {
    public int openDocument(java.lang.String);
}

# SDL's C code calls its Java side by name (static methods, fields, the
# activity's overridable methods).
-keep class org.libsdl.app.** { *; }
-keep class * extends org.libsdl.app.SDLActivity { *; }

-keep class org.libtorrent4j.swig.libtorrent_jni { *; }

# ONNX Runtime's Java side is called from its native library by name
# (JNI registration, telemetry, tensor buffers). Shrinking/renaming it
# breaks session creation at runtime, the same trap as FolderDiscBridge.
-keep class ai.onnxruntime.** { *; }
