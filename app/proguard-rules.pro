# Keep JNI native bridge methods and callbacks
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe {
    native <methods>;
}
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs {
    native <methods>;
}
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativePtyBridge {
    native <methods>;
}
-keep class io.github.eltancex.ftsfilemanager.nativebridge.NativeMidiSynth {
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

# Keep SMBJ (SMB2/3), MBassador @Handler event bus, and ASN.1 / security providers
-keepattributes *Annotation*
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keepclassmembers class * {
    @net.engio.mbassy.listener.Handler <methods>;
}
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn org.slf4j.**

# Keep mwiede/jsch reflective KEX, Cipher, MAC, Signature, KeyPair, UserAuth, and Channel classes
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn com.jcraft.jzlib.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**
-dontwarn com.sun.jna.**
-dontwarn org.bouncycastle.**

# Keep Apache Commons Net FTP/FTPS dynamic entry parsers
-keep class org.apache.commons.net.ftp.parser.** { *; }
-dontwarn org.apache.commons.net.**

# Keep Zip4j, Apache Commons Compress, and Tukaani XZ archive engines
-keep class net.lingala.zip4j.** { *; }
-keep class org.apache.commons.compress.archivers.sevenz.** { *; }
-keep class org.tukaani.xz.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**
-dontwarn org.apache.commons.lang3.**
-dontwarn org.tukaani.xz.**
-dontwarn net.lingala.zip4j.**

# Keep AndroidX Media3 ExoPlayer pure core (no media3-ui) dynamic extractors & decoders
-dontwarn androidx.media3.**
-keep class androidx.media3.exoplayer.video.** { *; }
-keep class androidx.media3.exoplayer.audio.** { *; }
-keep class androidx.media3.extractor.** { *; }

# MIT Brotli decoder (WOFF2 font transcoding)
-dontwarn org.brotli.dec.**
