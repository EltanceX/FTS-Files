# Keep JNI native bridge methods
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe {
    native <methods>;
}
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs {
    native <methods>;
}
# Keep privileged IPC services invoked reflectively by libsu / Shizuku
-keep class io.github.eltancex.ftsfilemanager.privileged.RootFsService { *; }
-keep class io.github.eltancex.ftsfilemanager.privileged.ShizukuFsService { *; }
