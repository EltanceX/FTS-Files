# Keep JNI native bridge methods
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe {
    native <methods>;
}
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs {
    native <methods>;
}
