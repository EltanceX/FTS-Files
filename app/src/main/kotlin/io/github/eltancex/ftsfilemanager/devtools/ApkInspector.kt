package io.github.eltancex.ftsfilemanager.devtools

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

data class ApkDeepInfo(
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val nativeAbis: List<String>,
    val dexCount: Int,
    val permissions: List<String>,
    val signingSha256: String?,
)

object ApkInspector {
    private const val MAX_PRIVILEGED_INSPECT_BYTES = 256L * 1024L * 1024L

    fun inspectViaOps(
        context: Context,
        apkPath: String,
        sizeBytes: Long?,
        backend: AccessBackend,
        ops: PosixOpsAdapter,
    ): ApkDeepInfo? {
        if (backend == AccessBackend.ORDINARY && File(apkPath).canRead()) {
            return inspect(context, apkPath)
        }
        if (sizeBytes != null && sizeBytes > MAX_PRIVILEGED_INSPECT_BYTES) return null
        val tmpDir = File(context.cacheDir, "apk_inspect_tmp").apply { mkdirs() }
        val tmpFile = File.createTempFile("inspect_", ".apk", tmpDir)
        return try {
            ops.openInputStream(apkPath).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        copied += n
                        if (copied > MAX_PRIVILEGED_INSPECT_BYTES) return null
                        output.write(buf, 0, n)
                    }
                }
            }
            inspect(context, tmpFile.absolutePath)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    fun queryInstalledVersionLabel(context: Context, packageName: String): String? = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "v${info.versionName ?: "—"} ($code)"
    }.getOrNull()

    fun inspect(context: Context, apkPath: String): ApkDeepInfo? {
        val file = File(apkPath)
        if (!file.isFile || !file.canRead()) return null
        val pm = context.packageManager

        val flags = PackageManager.GET_PERMISSIONS or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }

        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, flags)
            }
        }.getOrNull() ?: return null

        val appInfo = info.applicationInfo?.apply {
            sourceDir = apkPath
            publicSourceDir = apkPath
        }
        val appLabel = runCatching { appInfo?.loadLabel(pm)?.toString() }.getOrNull().orEmpty().ifBlank { info.packageName }
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

        val abis = LinkedHashSet<String>()
        var dexCount = 0
        runCatching {
            ZipFile(file).use { zf ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/") && name.endsWith(".so")) {
                        val abi = name.removePrefix("lib/").substringBefore('/', "")
                        if (abi.isNotEmpty()) abis += abi
                    } else if (name.startsWith("classes") && name.endsWith(".dex") && '/' !in name) {
                        dexCount++
                    }
                }
            }
        }

        val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
                ?: info.signingInfo?.signingCertificateHistory?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        }
        val sha256 = certBytes?.let { bytes ->
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            digest.joinToString(":") { b -> "%02X".format(b.toInt() and 0xFF) }
        }

        return ApkDeepInfo(
            packageName = info.packageName,
            appLabel = appLabel,
            versionName = info.versionName ?: "—",
            versionCode = versionCode,
            minSdk = appInfo?.minSdkVersion ?: -1,
            targetSdk = appInfo?.targetSdkVersion ?: -1,
            nativeAbis = abis.sorted(),
            dexCount = dexCount,
            permissions = info.requestedPermissions?.toList()?.sorted().orEmpty(),
            signingSha256 = sha256,
        )
    }
}
