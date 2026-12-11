package io.github.eltancex.ftsfilemanager.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.Process
import io.github.eltancex.ftsfilemanager.BuildConfig
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SavedDiagnosticReport(
    val file: File,
    val usedDownloadDir: Boolean,
)

/**
 * Collects runtime environment metadata, privileged connection diagnostics, and self-PID logcat tail
 * completely offline on demand, then formats, saves, or shares a sanitized plain-text report.
 */
object DiagnosticsExporter {
    private const val MAX_LOGCAT_CHARS = 24 * 1024

    fun collectRuntimeReport(
        context: Context,
        capabilities: CapabilitySnapshot,
        privilegedManager: PrivilegedBackendManager?,
        focusError: DiagnosticErrorSnapshot? = null,
        logStore: DiagnosticsLogStore = DiagnosticsLogStore.shared,
    ): String {
        val now = System.currentTimeMillis()
        val device = DiagnosticDeviceSection(
            appVersion = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            buildType = BuildConfig.BUILD_TYPE,
            packageName = BuildConfig.APPLICATION_ID,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            model = Build.MODEL.orEmpty(),
            device = Build.DEVICE.orEmpty(),
            androidRelease = capabilities.release,
            sdkInt = capabilities.sdkInt,
            securityPatch = Build.VERSION.SECURITY_PATCH.orEmpty(),
            primaryAbi = capabilities.primaryAbi,
            supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
            is64BitProcess = Process.is64Bit(),
            allFilesAccessGranted = capabilities.allFilesAccessGranted,
            nativeProbeSummary = capabilities.nativeProbeSummary,
            nativeCoreLoaded = NativePosixFs.isNativeLoaded,
            nativeCoreLoadError = NativePosixFs.nativeLoadError,
            nativeLibraryDir = runCatching { context.applicationInfo.nativeLibraryDir }.getOrNull(),
        )

        val privSection = privilegedManager?.let { mgr ->
            val st = mgr.state.value
            DiagnosticPrivilegedSection(
                rootPhase = st.root.phase.name,
                rootUid = st.root.uid,
                rootPid = st.root.pid,
                rootNamespace = st.root.mountNamespace,
                rootSelinux = st.root.selinuxLabel,
                rootMountCount = st.root.mounts.size,
                rootUsedMountMasterFallback = st.root.usedMountMasterFallback,
                rootNativeLoaded = st.root.nativeLoaded,
                rootNativeLoadError = st.root.nativeLoadError,
                rootMountInfoRawBytes = st.root.mountInfoRawBytes,
                rootMessage = st.root.message,
                shizukuPhase = st.shizuku.phase.name,
                shizukuUid = st.shizuku.uid,
                shizukuPid = st.shizuku.pid,
                shizukuMessage = st.shizuku.message,
                shellProbeFacts = mgr.lastShellProbeFacts,
            )
        }

        val effectiveError = focusError
            ?: privilegedManager?.state?.value?.root?.lastError
            ?: privilegedManager?.state?.value?.shizuku?.lastError
            ?: logStore.lastError

        val logcatTail = captureSelfProcessLogcatTail()

        return DiagnosticsReportFormatter.formatReport(
            generatedAtMs = now,
            device = device,
            privileged = privSection,
            focusError = effectiveError,
            events = logStore.snapshotEvents(),
            logcatTail = logcatTail,
        )
    }

    fun saveReportToFile(context: Context, reportText: String): Result<SavedDiagnosticReport> = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "FTS-Diagnostics-$stamp.txt"

        val downloadDir = runCatching {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        }.getOrNull()

        if (downloadDir != null && (downloadDir.isDirectory || downloadDir.mkdirs()) && downloadDir.canWrite()) {
            val target = File(downloadDir, fileName)
            target.writeText(reportText, StandardCharsets.UTF_8)
            return@runCatching SavedDiagnosticReport(file = target, usedDownloadDir = true)
        }

        val fallbackDir = context.getExternalFilesDir("diagnostics")
            ?: File(context.filesDir, "diagnostics")
        fallbackDir.mkdirs()
        val fallbackFile = File(fallbackDir, fileName)
        fallbackFile.writeText(reportText, StandardCharsets.UTF_8)
        SavedDiagnosticReport(file = fallbackFile, usedDownloadDir = false)
    }

    fun shareReportText(context: Context, reportText: String, subject: String = "FTS Files 诊断报告"): Result<Unit> = runCatching {
        val trimmed = if (reportText.length > 180_000) {
            reportText.take(180_000) + "\n\n... (report truncated for share intent; save to file for full log)"
        } else {
            reportText
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, trimmed)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "分享诊断报告").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun captureSelfProcessLogcatTail(): String? = runCatching {
        val pid = Process.myPid().toString()
        val proc = ProcessBuilder(
            "logcat",
            "-d",
            "-v",
            "time",
            "-t",
            "200",
            "--pid=$pid",
        )
            .redirectErrorStream(true)
            .start()
        val text = proc.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            val sb = StringBuilder(4096)
            val buf = CharArray(2048)
            while (sb.length < MAX_LOGCAT_CHARS) {
                val n = reader.read(buf)
                if (n <= 0) break
                val allowed = minOf(n, MAX_LOGCAT_CHARS - sb.length)
                sb.append(buf, 0, allowed)
            }
            sb.toString()
        }
        proc.waitFor(1500L, TimeUnit.MILLISECONDS)
        if (proc.isAlive) proc.destroyForcibly()
        text.takeIf { it.isNotBlank() }
    }.getOrNull()
}
