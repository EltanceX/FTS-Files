# Keep JNI native bridge methods and callbacks
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe {
    native <methods>;
}
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs {
    native <methods>;
}

# Keep AIDL IPC interfaces and privileged Root / Shizuku services
-keep class io.github.eltancex.ftsfilemanager.ipc.** { *; }
-keep class io.github.eltancex.ftsfilemanager.privileged.RootFsService { *; }
-keep class io.github.eltancex.ftsfilemanager.privileged.ShizukuFsService { *; }
-keep class io.github.eltancex.ftsfilemanager.privileged.PrivilegedFsBinder { *; }

# Keep libsu RootService IPC and Shizuku UserService reflection entrypoints
-keep class com.topjohnwu.superuser.** { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn com.topjohnwu.superuser.**

# Keep foreground service and document provider components
-keep class io.github.eltancex.ftsfilemanager.jobs.FileJobForegroundService { *; }
-keep class io.github.eltancex.ftsfilemanager.open.SelectedDocumentsProvider { *; }
