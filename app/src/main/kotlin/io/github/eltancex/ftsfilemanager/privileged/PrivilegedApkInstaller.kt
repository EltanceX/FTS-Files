package io.github.eltancex.ftsfilemanager.privileged

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

data class ApkInstallOptions(
    val replaceExisting: Boolean = true,
    val allowTest: Boolean = true,
    val allowDowngrade: Boolean = false,
    val grantPermissions: Boolean = false,
)

enum class ApkInstallStage {
    PREPARING,
    STREAMING,
    COMMITTING,
    SUCCEEDED,
    FAILED,
}

data class ApkInstallResult(
    val success: Boolean,
    val exitCode: Int,
    val summary: String,
    val rawOutput: String,
)

data class ApkInstallProgress(
    val stage: ApkInstallStage,
    val bytesWritten: Long = 0L,
    val totalBytes: Long = 0L,
    val logLines: List<String> = emptyList(),
    val result: ApkInstallResult? = null,
)

/**
 * Pure & privileged-process-safe APK streaming installer using Android's `cmd package install -S <size>`.
 *
 * Security & compatibility properties:
 * - Invokes `/system/bin/cmd` directly via ProcessBuilder argument array (ZERO `/bin/sh -c` shell injection).
 * - Streams APK bytes from the privileged process (Root uid=0 or Shizuku uid=2000) into stdin (`-S <size>`),
 *   bypassing system_server SELinux restrictions on `/data/data`, `/data/local/tmp`, and `/Android/data`.
 */
object PrivilegedApkInstaller {
    private const val STREAM_BUFFER_SIZE = 64 * 1024
    private const val PROGRESS_EMIT_INTERVAL_BYTES = 256L * 1024L
    private const val INSTALL_TIMEOUT_SECONDS = 180L

    fun buildInstallCommand(
        sizeBytes: Long,
        options: ApkInstallOptions,
        usePmFallback: Boolean = false,
    ): List<String> = buildList {
        if (usePmFallback) {
            add("/system/bin/pm")
            add("install")
        } else {
            add("/system/bin/cmd")
            add("package")
            add("install")
        }
        if (options.replaceExisting) add("-r")
        if (options.allowTest) add("-t")
        if (options.allowDowngrade) add("-d")
        if (options.grantPermissions) add("-g")
        add("-S")
        add(sizeBytes.coerceAtLeast(0L).toString())
    }

    fun parseInstallResult(exitCode: Int, rawOutput: String): ApkInstallResult {
        val trimmed = rawOutput.trim()
        val hasSuccess = trimmed.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }
        val hasFailure = trimmed.contains("Failure", ignoreCase = true) ||
            trimmed.contains("Exception", ignoreCase = true)
        if (exitCode == 0 && hasSuccess && !hasFailure) {
            return ApkInstallResult(
                success = true,
                exitCode = 0,
                summary = "安装成功",
                rawOutput = trimmed.ifEmpty { "Success" },
            )
        }
        val friendly = translateFailureReason(trimmed, exitCode)
        return ApkInstallResult(
            success = false,
            exitCode = if (exitCode == 0) -1 else exitCode,
            summary = friendly,
            rawOutput = trimmed.ifEmpty { "安装失败 (exitCode=$exitCode)" },
        )
    }

    fun translateFailureReason(rawOutput: String, exitCode: Int): String = when {
        "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in rawOutput ->
            "签名冲突：设备已安装同包名应用但签名不一致，需先卸载旧版本"
        "INSTALL_FAILED_VERSION_DOWNGRADE" in rawOutput ->
            "版本降级被系统拒绝：请卸载旧版，或对可调试包勾选「允许降级 (-d)」"
        "INSTALL_FAILED_TEST_ONLY" in rawOutput ->
            "测试专用安装包：请勾选「允许测试包 (-t)」后重试"
        "INSTALL_FAILED_NO_MATCHING_ABIS" in rawOutput ->
            "ABI 架构不兼容：APK 不包含当前设备支持的原生库架构"
        "INSTALL_FAILED_OLDER_SDK" in rawOutput ->
            "系统版本过低：APK 要求的最低 Android 版本高于当前系统"
        "INSTALL_FAILED_NEWER_SDK" in rawOutput ->
            "APK 仅支持更低 Android 版本"
        "INSTALL_FAILED_INSUFFICIENT_STORAGE" in rawOutput ->
            "设备存储空间不足，无法完成安装"
        "INSTALL_FAILED_ALREADY_EXISTS" in rawOutput ->
            "应用已存在：请勾选「覆盖/替换安装 (-r)」"
        "INSTALL_FAILED_USER_RESTRICTED" in rawOutput ->
            "安装被系统策略或安全中心拦截（请检查开发者选项/USB安装权限）"
        "INSTALL_PARSE_FAILED" in rawOutput ->
            "APK 解析失败：文件可能损坏或缺少有效签名"
        "INSTALL_FAILED_DEPRECATED_SDK_VERSION" in rawOutput ->
            "APK 目标 SDK 版本过旧，被当前 Android 系统拒绝安装"
        "SecurityException" in rawOutput || "Permission Denial" in rawOutput ->
            "特权进程缺少安装权限（请确认 Root / Shizuku 授权正常）"
        else -> {
            val failureLine = rawOutput.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("Failure", ignoreCase = true) || it.startsWith("Error", ignoreCase = true) }
            failureLine ?: "安装失败 (exitCode=$exitCode)"
        }
    }

    /**
     * Executes streaming APK installation inside the privileged Root/Shizuku process and writes
     * line-based progress/result events to [pipeOutput].
     */
    fun executeInPrivilegedProcess(
        apkPath: String,
        options: ApkInstallOptions,
        pipeOutput: OutputStream,
    ) {
        val writer = BufferedWriter(OutputStreamWriter(pipeOutput, Charsets.UTF_8))

        fun emit(line: String) {
            runCatching {
                writer.write(line)
                writer.newLine()
                writer.flush()
            }
        }

        try {
            val file = File(apkPath)
            if (!file.exists() || !file.isFile) {
                emit("RESULT:-1:APK 文件不存在或不是常规文件: $apkPath")
                return
            }
            val totalBytes = file.length()
            if (totalBytes <= 0L) {
                emit("RESULT:-1:APK 文件为空或无法读取大小")
                return
            }

            val usePmFallback = !File("/system/bin/cmd").canExecute()
            val command = buildInstallCommand(totalBytes, options, usePmFallback = usePmFallback)
            emit("STAGE:STREAMING")
            emit("PROGRESS:0:$totalBytes")

            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()

            val outputBuilder = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            synchronized(outputBuilder) {
                                if (outputBuilder.isNotEmpty()) outputBuilder.append('\n')
                                outputBuilder.append(line)
                            }
                            emit("LOG:${sanitizeSingleLine(line)}")
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            var written = 0L
            var lastReported = 0L
            var streamError: Throwable? = null
            try {
                FileInputStream(file).use { input ->
                    process.outputStream.use { procStdin ->
                        val buf = ByteArray(STREAM_BUFFER_SIZE)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            procStdin.write(buf, 0, n)
                            written += n
                            if (written - lastReported >= PROGRESS_EMIT_INTERVAL_BYTES || written == totalBytes) {
                                lastReported = written
                                emit("PROGRESS:$written:$totalBytes")
                            }
                        }
                        procStdin.flush()
                    }
                }
            } catch (err: Throwable) {
                streamError = err
            }

            emit("STAGE:COMMITTING")
            val finished = process.waitFor(INSTALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(1_000L)
                emit("RESULT:-2:安装超时（超过 ${INSTALL_TIMEOUT_SECONDS}s），已中止")
                return
            }
            readerThread.join(2_000L)

            val exitCode = process.exitValue()
            val rawOut = synchronized(outputBuilder) { outputBuilder.toString() }
            val result = if (streamError != null && rawOut.isBlank()) {
                ApkInstallResult(
                    success = false,
                    exitCode = -3,
                    summary = "写入安装流失败: ${streamError.message ?: streamError.javaClass.simpleName}",
                    rawOutput = streamError.message.orEmpty(),
                )
            } else {
                parseInstallResult(exitCode, rawOut)
            }
            val code = if (result.success) 0 else result.exitCode
            emit("RESULT:$code:${sanitizeSingleLine(result.summary)}")
        } catch (err: Throwable) {
            emit("RESULT:-4:${sanitizeSingleLine(err.message ?: "启动安装进程失败")}")
        } finally {
            runCatching { writer.flush() }
        }
    }

    /**
     * Parses a single line emitted by [executeInPrivilegedProcess] and updates [current].
     */
    fun reducePipeLine(current: ApkInstallProgress, line: String): ApkInstallProgress = when {
        line.startsWith("STAGE:STREAMING") -> current.copy(stage = ApkInstallStage.STREAMING)
        line.startsWith("STAGE:COMMITTING") -> current.copy(stage = ApkInstallStage.COMMITTING)
        line.startsWith("PROGRESS:") -> {
            val parts = line.removePrefix("PROGRESS:").split(':')
            val written = parts.getOrNull(0)?.toLongOrNull() ?: current.bytesWritten
            val total = parts.getOrNull(1)?.toLongOrNull() ?: current.totalBytes
            current.copy(
                stage = if (current.stage == ApkInstallStage.PREPARING) ApkInstallStage.STREAMING else current.stage,
                bytesWritten = written,
                totalBytes = total,
            )
        }
        line.startsWith("LOG:") -> {
            val msg = line.removePrefix("LOG:")
            if (msg.isBlank()) current else current.copy(logLines = (current.logLines + msg).takeLast(40))
        }
        line.startsWith("RESULT:") -> {
            val payload = line.removePrefix("RESULT:")
            val sep = payload.indexOf(':')
            val code = if (sep > 0) payload.substring(0, sep).toIntOrNull() ?: -1 else -1
            val summary = if (sep > 0) payload.substring(sep + 1) else payload
            val ok = code == 0
            val rawOutput = current.logLines.joinToString("\n").ifBlank { summary }
            current.copy(
                stage = if (ok) ApkInstallStage.SUCCEEDED else ApkInstallStage.FAILED,
                result = ApkInstallResult(
                    success = ok,
                    exitCode = code,
                    summary = summary,
                    rawOutput = rawOutput,
                ),
            )
        }
        else -> current
    }

    private fun sanitizeSingleLine(raw: String): String =
        raw.replace('\r', ' ').replace('\n', ' ').trim()
}
