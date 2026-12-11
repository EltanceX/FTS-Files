package io.github.eltancex.ftsfilemanager.diagnostics

import io.github.eltancex.ftsfilemanager.privileged.MountInfoParser
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ExecutionException

class V13Step1DiagnosticsAndInputModeTest {

    @Test
    fun ringBufferEvictsOldestAndRedactsSecrets() {
        val store = DiagnosticsLogStore(maxEvents = 3)
        store.record("Root", "S1", DiagnosticLevel.INFO, "first password=supersecret")
        store.record("Root", "S2", DiagnosticLevel.WARN, "second token:abcd1234")
        store.record("Root", "S3", DiagnosticLevel.INFO, "third")
        store.record("Root", "S4", DiagnosticLevel.ERROR, "fourth")

        val list = store.snapshotEvents()
        assertEquals(3, list.size)
        assertEquals("S2", list[0].stage)
        assertTrue(list[0].message.contains("token=<REDACTED>"))
        assertFalse(list[0].message.contains("abcd1234"))
        assertEquals("S4", list[2].stage)

        val pem = """
            -----BEGIN OPENSSH PRIVATE KEY-----
            b3BlbnNzaC1rZXktdjEAAAAABG5vbmU=
            -----END OPENSSH PRIVATE KEY-----
        """.trimIndent()
        val sanitized = DiagnosticsLogStore.sanitizeText("key=$pem passphrase=mysecret")
        assertTrue(sanitized.contains("<REDACTED_PRIVATE_KEY>"))
        assertTrue(sanitized.contains("passphrase=<REDACTED>"))
        assertFalse(sanitized.contains("b3BlbnNzaC1rZXktdjE"))
        assertFalse(sanitized.contains("mysecret"))
    }

    @Test
    fun detectsBinderSmallParcelFailureAndUnwrapsExecutionException() {
        val store = DiagnosticsLogStore()
        val rawBinderErr = IllegalStateException(
            "Transaction failed on small parcel; remote process probably died, but this could also be caused by running out of binder buffer",
        )
        val wrapped = ExecutionException("java.lang.IllegalStateException: wrapper", rawBinderErr)

        val snapshot = store.recordError(
            category = "Root",
            stage = "INSPECT_HANDSHAKE",
            title = "Root 服务连接失败",
            summary = rawBinderErr.message!!,
            throwable = wrapped,
            extras = mapOf("failedStage" to "INSPECT_HANDSHAKE", "probe.SUV" to "27.0:MAGISKSU"),
        )

        assertEquals(IllegalStateException::class.java.name, snapshot.exceptionClass)
        assertTrue(snapshot.isBinderSmallParcelFailure)
        assertEquals("INSPECT_HANDSHAKE", snapshot.stage)
        assertEquals(snapshot, store.lastError)

        val report = DiagnosticsReportFormatter.formatReport(
            generatedAtMs = 1_700_000_000_000L,
            device = DiagnosticDeviceSection(
                appVersion = "v1.2.0 (120)",
                buildType = "release",
                packageName = "io.github.eltancex.ftsfilemanager",
                manufacturer = "Xiaomi",
                brand = "Xiaomi",
                model = "TestDevice",
                device = "test",
                androidRelease = "12",
                sdkInt = 31,
                securityPatch = "2024-01-01",
                primaryAbi = "arm64-v8a",
                supportedAbis = listOf("arm64-v8a"),
                is64BitProcess = true,
                allFilesAccessGranted = true,
                nativeProbeSummary = "OK",
                nativeCoreLoaded = true,
                nativeCoreLoadError = null,
                nativeLibraryDir = "/data/app/lib/arm64",
            ),
            privileged = DiagnosticPrivilegedSection(
                rootPhase = "ERROR",
                rootUid = null,
                rootPid = null,
                rootNamespace = null,
                rootSelinux = null,
                rootMountCount = 0,
                rootUsedMountMasterFallback = true,
                rootNativeLoaded = null,
                rootNativeLoadError = null,
                rootMountInfoRawBytes = 524288L,
                rootMessage = "Root failed password=leak",
                shizukuPhase = "UNAVAILABLE",
                shizukuUid = null,
                shizukuPid = null,
                shizukuMessage = "Shizuku not running",
                shellProbeFacts = mapOf("SUV" to "27.0:MAGISKSU"),
            ),
            focusError = snapshot,
            events = store.snapshotEvents(),
            logcatTail = "01-01 00:00:00.000 E/JavaBinder: !!! FAILED BINDER TRANSACTION !!!",
        )

        assertTrue(report.contains("FTS Files Diagnostic Report"))
        assertTrue(report.contains("API 31"))
        assertTrue(report.contains("INSPECT_HANDSHAKE"))
        assertTrue(report.contains("27.0:MAGISKSU"))
        assertTrue(report.contains("FAILED BINDER TRANSACTION"))
        assertTrue(report.contains("password=<REDACTED>"))
        assertFalse(report.contains("password=leak"))
    }

    @Test
    fun mountInfoFilterShrinksPseudoMountsWithoutChangingParsedResult() {
        val raw = buildString {
            appendLine("17 1 0:16 / /proc rw,relatime - proc proc rw")
            appendLine("18 1 0:17 / /dev/pts rw,nosuid - devpts devpts rw")
            appendLine("19 1 7:10 / /apex/com.android.art ro,nodev - ext4 /dev/block/loop10 ro")
            appendLine("20 1 253:0 / / ro,relatime - ext4 /dev/block/dm-0 ro")
            appendLine("21 20 253:1 / /data rw,nosuid,nodev - f2fs /dev/block/dm-1 rw")
            appendLine("22 20 0:30 / /storage/emulated rw,nosuid - fuse /dev/fuse rw")
        }
        val filtered = MountInfoParser.filterRawMountInfoLines(raw)
        assertFalse(filtered.contains("/apex/com.android.art"))
        assertFalse(filtered.contains("/proc"))
        assertFalse(filtered.contains("/dev/pts"))
        assertTrue(filtered.length < raw.length)

        val directParsed = MountInfoParser.parseMountInfo(raw)
        val filteredParsed = MountInfoParser.parseMountInfo(filtered)
        assertEquals(directParsed, filteredParsed)
        assertEquals(3, filteredParsed.size)
    }

    @Test
    fun inputInteractionModePersistsAcrossRepositoryRestartAndSyncsWithController() {
        val tempDir = Files.createTempDirectory("fts_v13_step1_settings").toFile()
        try {
            val repo1 = AppSettingsRepository(tempDir)
            assertEquals(InputInteractionMode.AUTO, repo1.current.inputInteractionMode)

            repo1.update { it.copy(inputInteractionMode = InputInteractionMode.DESKTOP) }
            val repo2 = AppSettingsRepository(tempDir)
            assertEquals(InputInteractionMode.DESKTOP, repo2.current.inputInteractionMode)

            val controller = ExplorerController(
                repository = MockVfsRepository(),
                initialInputMode = repo2.current.inputInteractionMode,
            )
            assertEquals(InputInteractionMode.DESKTOP, controller.state.inputMode)
            assertTrue(controller.state.effectiveDesktopInteraction)

            val next = controller.cycleInputMode()
            assertEquals(InputInteractionMode.TOUCH, next)
            repo2.update { it.copy(inputInteractionMode = next) }

            val repo3 = AppSettingsRepository(tempDir)
            assertEquals(InputInteractionMode.TOUCH, repo3.current.inputInteractionMode)

            val controller3 = ExplorerController(
                repository = MockVfsRepository(),
                initialInputMode = repo3.current.inputInteractionMode,
            )
            assertFalse(controller3.state.effectiveDesktopInteraction)

            // Corrupted legacy value falls back gracefully to AUTO
            File(tempDir, "fts_settings.json").writeText("""{"inputInteractionMode":"INVALID_MODE"}""")
            val repo4 = AppSettingsRepository(tempDir)
            assertEquals(InputInteractionMode.AUTO, repo4.current.inputInteractionMode)
            assertNotNull(repo4.current)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
