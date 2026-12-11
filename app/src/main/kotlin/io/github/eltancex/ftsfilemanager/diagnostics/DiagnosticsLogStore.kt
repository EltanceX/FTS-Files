package io.github.eltancex.ftsfilemanager.diagnostics

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class DiagnosticLevel(val tag: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
}

data class DiagnosticEvent(
    val timestampMs: Long,
    val category: String,
    val stage: String,
    val level: DiagnosticLevel,
    val message: String,
    val detail: String? = null,
)

data class DiagnosticErrorSnapshot(
    val timestampMs: Long,
    val category: String,
    val stage: String,
    val title: String,
    val summary: String,
    val exceptionClass: String?,
    val exceptionMessage: String?,
    val stackTrace: String?,
    val extras: Map<String, String> = emptyMap(),
) {
    val isBinderSmallParcelFailure: Boolean
        get() {
            val combined = listOfNotNull(summary, exceptionClass, exceptionMessage, stackTrace)
                .joinToString("\n")
            return combined.contains("Transaction failed on small parcel", ignoreCase = true) ||
                combined.contains("DeadObjectException", ignoreCase = true) ||
                combined.contains("TransactionTooLargeException", ignoreCase = true) ||
                combined.contains("binder buffer", ignoreCase = true)
        }
}

data class DiagnosticDeviceSection(
    val appVersion: String,
    val buildType: String,
    val packageName: String,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val device: String,
    val androidRelease: String,
    val sdkInt: Int,
    val securityPatch: String,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val is64BitProcess: Boolean,
    val allFilesAccessGranted: Boolean,
    val nativeProbeSummary: String,
    val nativeCoreLoaded: Boolean,
    val nativeCoreLoadError: String?,
    val nativeLibraryDir: String?,
)

data class DiagnosticPrivilegedSection(
    val rootPhase: String,
    val rootUid: Int?,
    val rootPid: Int?,
    val rootNamespace: String?,
    val rootSelinux: String?,
    val rootMountCount: Int,
    val rootUsedMountMasterFallback: Boolean,
    val rootNativeLoaded: Boolean?,
    val rootNativeLoadError: String?,
    val rootMountInfoRawBytes: Long?,
    val rootMessage: String?,
    val shizukuPhase: String,
    val shizukuUid: Int?,
    val shizukuPid: Int?,
    val shizukuMessage: String?,
    val shellProbeFacts: Map<String, String> = emptyMap(),
)

/**
 * Thread-safe bounded in-memory diagnostic ring buffer & latest error store.
 * Pure JVM compatible so formatting, redaction, and ring eviction can be unit-tested.
 */
class DiagnosticsLogStore(
    private val maxEvents: Int = DEFAULT_MAX_EVENTS,
) {
    private val lock = Any()
    private val events = ArrayDeque<DiagnosticEvent>(maxEvents)

    @Volatile
    var lastError: DiagnosticErrorSnapshot? = null
        private set

    fun record(
        category: String,
        stage: String,
        level: DiagnosticLevel,
        message: String,
        detail: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val event = DiagnosticEvent(
            timestampMs = timestampMs,
            category = category,
            stage = stage,
            level = level,
            message = sanitizeLine(message),
            detail = detail?.takeIf { it.isNotBlank() }?.let(::sanitizeText),
        )
        synchronized(lock) {
            if (events.size >= maxEvents) {
                events.removeFirst()
            }
            events.addLast(event)
        }
    }

    fun recordError(
        category: String,
        stage: String,
        title: String,
        summary: String,
        throwable: Throwable? = null,
        extras: Map<String, String> = emptyMap(),
        timestampMs: Long = System.currentTimeMillis(),
    ): DiagnosticErrorSnapshot {
        val rootCause = unwrapMeaningfulCause(throwable)
        val stack = throwable?.stackTraceToString()?.let(::sanitizeText)?.take(MAX_STACK_CHARS)
        val sanitizedExtras = extras.entries.associate { (k, v) -> k to sanitizeLine(v) }
        val snapshot = DiagnosticErrorSnapshot(
            timestampMs = timestampMs,
            category = category,
            stage = stage,
            title = sanitizeLine(title),
            summary = sanitizeLine(summary),
            exceptionClass = rootCause?.javaClass?.name,
            exceptionMessage = rootCause?.message?.let(::sanitizeLine),
            stackTrace = stack,
            extras = sanitizedExtras,
        )
        lastError = snapshot
        record(
            category = category,
            stage = stage,
            level = DiagnosticLevel.ERROR,
            message = "$title: $summary",
            detail = rootCause?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" },
            timestampMs = timestampMs,
        )
        return snapshot
    }

    fun snapshotEvents(): List<DiagnosticEvent> = synchronized(lock) {
        events.toList()
    }

    fun clear() {
        synchronized(lock) {
            events.clear()
            lastError = null
        }
    }

    companion object {
        const val DEFAULT_MAX_EVENTS = 160
        private const val MAX_STACK_CHARS = 8_192

        val shared: DiagnosticsLogStore = DiagnosticsLogStore()

        private val SECRET_KEY_VALUE_REGEX = Regex(
            pattern = """(?i)(password|passwd|passphrase|secret|token|authorization|cookie)\s*[:=]\s*\S+""",
        )
        private val PRIVATE_KEY_BLOCK_REGEX = Regex(
            pattern = """-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----""",
        )

        fun unwrapMeaningfulCause(throwable: Throwable?): Throwable? {
            var cur = throwable ?: return null
            var depth = 0
            while (depth < 6) {
                val next = cur.cause
                val isWrapper = cur is java.util.concurrent.ExecutionException ||
                    cur.javaClass.simpleName == "RuntimeException"
                if (isWrapper && next != null && next !== cur) {
                    cur = next
                    depth++
                } else {
                    break
                }
            }
            return cur
        }

        fun sanitizeLine(input: String): String =
            sanitizeText(input).replace('\r', ' ').replace('\n', ' ').trim()

        fun sanitizeText(input: String): String {
            var out = PRIVATE_KEY_BLOCK_REGEX.replace(input, "<REDACTED_PRIVATE_KEY>")
            out = SECRET_KEY_VALUE_REGEX.replace(out) { m ->
                val key = m.groupValues[1]
                "$key=<REDACTED>"
            }
            return out
        }
    }
}

object DiagnosticsReportFormatter {
    fun formatReport(
        generatedAtMs: Long,
        device: DiagnosticDeviceSection,
        privileged: DiagnosticPrivilegedSection?,
        focusError: DiagnosticErrorSnapshot?,
        events: List<DiagnosticEvent>,
        logcatTail: String?,
    ): String = buildString {
        appendLine("============================================================")
        appendLine("FTS Files Diagnostic Report")
        appendLine("Generated: ${formatUtcTimestamp(generatedAtMs)}")
        appendLine("============================================================")
        appendLine()

        appendLine("[1. App & Runtime]")
        appendLine("Version: ${device.appVersion} [${device.buildType}]")
        appendLine("Package: ${device.packageName}")
        appendLine("Device: ${device.manufacturer} / ${device.brand} / ${device.model} (${device.device})")
        appendLine("Android: ${device.androidRelease} (API ${device.sdkInt}, Patch: ${device.securityPatch})")
        appendLine("ABI: primary=${device.primaryAbi}, supported=${device.supportedAbis.joinToString(",")}, process64Bit=${device.is64BitProcess}")
        appendLine("AllFilesAccess: ${if (device.allFilesAccessGranted) "Granted" else "Denied"}")
        appendLine("NativeProbe: ${device.nativeProbeSummary}")
        appendLine("NativeCore: loaded=${device.nativeCoreLoaded}, error=${device.nativeCoreLoadError ?: "none"}")
        if (!device.nativeLibraryDir.isNullOrBlank()) {
            appendLine("NativeLibDir: ${device.nativeLibraryDir}")
        }
        appendLine()

        if (privileged != null) {
            appendLine("[2. Privileged Backends]")
            appendLine(
                "Root: phase=${privileged.rootPhase}, uid=${privileged.rootUid ?: "-"}, pid=${privileged.rootPid ?: "-"}, " +
                    "mounts=${privileged.rootMountCount}, mountInfoRawBytes=${privileged.rootMountInfoRawBytes ?: "-"}, " +
                    "fallbackNoMountMaster=${privileged.rootUsedMountMasterFallback}",
            )
            appendLine(
                "RootProcess: nativeLoaded=${privileged.rootNativeLoaded ?: "-"}, " +
                    "nativeLoadError=${privileged.rootNativeLoadError ?: "none"}, " +
                    "ns=${privileged.rootNamespace ?: "-"}, selinux=${privileged.rootSelinux ?: "-"}",
            )
            if (!privileged.rootMessage.isNullOrBlank()) {
                appendLine("RootMessage: ${DiagnosticsLogStore.sanitizeLine(privileged.rootMessage)}")
            }
            appendLine(
                "Shizuku: phase=${privileged.shizukuPhase}, uid=${privileged.shizukuUid ?: "-"}, pid=${privileged.shizukuPid ?: "-"}",
            )
            if (!privileged.shizukuMessage.isNullOrBlank()) {
                appendLine("ShizukuMessage: ${DiagnosticsLogStore.sanitizeLine(privileged.shizukuMessage)}")
            }
            if (privileged.shellProbeFacts.isNotEmpty()) {
                appendLine("ShellProbe:")
                privileged.shellProbeFacts.forEach { (k, v) ->
                    appendLine("  $k = ${DiagnosticsLogStore.sanitizeLine(v)}")
                }
            }
            appendLine()
        }

        if (focusError != null) {
            appendLine("[3. Latest Error Snapshot]")
            appendLine("Time: ${formatUtcTimestamp(focusError.timestampMs)}")
            appendLine("Category: ${focusError.category}  |  Stage: ${focusError.stage}")
            appendLine("Title: ${focusError.title}")
            appendLine("Summary: ${focusError.summary}")
            if (!focusError.exceptionClass.isNullOrBlank()) {
                appendLine("Exception: ${focusError.exceptionClass}: ${focusError.exceptionMessage.orEmpty()}")
            }
            if (focusError.extras.isNotEmpty()) {
                appendLine("Extras:")
                focusError.extras.forEach { (k, v) ->
                    appendLine("  $k = $v")
                }
            }
            if (!focusError.stackTrace.isNullOrBlank()) {
                appendLine("StackTrace:")
                appendLine(focusError.stackTrace.trimEnd())
            }
            appendLine()
        }

        appendLine("[4. Diagnostic Timeline (${events.size} events)]")
        if (events.isEmpty()) {
            appendLine("(no recorded events)")
        } else {
            events.forEach { ev ->
                append(formatUtcTimestamp(ev.timestampMs))
                append(" [").append(ev.level.tag).append("] ")
                append(ev.category).append('/').append(ev.stage).append(": ")
                appendLine(ev.message)
                if (!ev.detail.isNullOrBlank()) {
                    append("    detail: ").appendLine(ev.detail)
                }
            }
        }
        appendLine()

        appendLine("[5. App Process Logcat Tail]")
        if (logcatTail.isNullOrBlank()) {
            appendLine("(unavailable or empty)")
        } else {
            appendLine(DiagnosticsLogStore.sanitizeText(logcatTail).trimEnd())
        }
    }

    private fun formatUtcTimestamp(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(epochMs))
    }
}
