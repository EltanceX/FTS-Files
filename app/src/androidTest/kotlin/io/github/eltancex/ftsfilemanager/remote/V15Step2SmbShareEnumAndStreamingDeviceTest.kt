package io.github.eltancex.ftsfilemanager.remote

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.jobs.ConflictAction
import io.github.eltancex.ftsfilemanager.jobs.ConflictDecision
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.FileJobKind
import io.github.eltancex.ftsfilemanager.jobs.FileJobRequest
import io.github.eltancex.ftsfilemanager.jobs.FileJobSnapshot
import io.github.eltancex.ftsfilemanager.jobs.FileJobStatus
import io.github.eltancex.ftsfilemanager.jobs.JobControlHandle
import io.github.eltancex.ftsfilemanager.jobs.LocalFileJobExecutor
import io.github.eltancex.ftsfilemanager.open.RemoteStreamProvider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream

@RunWith(AndroidJUnit4::class)
class V15Step2SmbShareEnumAndStreamingDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun smbBlankShareEnumeratesHostSharesAndStreamsRandomAccessViaProxyFd() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("smbHost")?.takeIf { it.isNotBlank() } ?: "192.168.66.110"
        val expectedShare = args.getString("smbShare")?.takeIf { it.isNotBlank() } ?: "Shared"

        val sharedMgr = RemoteConnectionManager.getShared(ctx)
        val profileId = "v15-smb-enum-${System.currentTimeMillis()}"
        val profile = RemoteProfile(
            id = profileId,
            name = "SMB Server Root Test",
            protocol = RemoteProtocol.SMB,
            host = host,
            port = 445,
            shareName = "", // Intentionally blank (Issue #3)
            authMode = RemoteAuthMode.GUEST_OR_ANONYMOUS,
        )
        sharedMgr.saveProfile(profile)

        val tmpDir = File(ctx.cacheDir, "v15_smb_stream_${System.currentTimeMillis()}").apply { mkdirs() }
        val remoteOps = RemoteNetworkOpsAdapter(sharedMgr)
        val localOps = DefaultPosixOpsAdapter()
        val testFolderRemotePath = "smb://$profileId/$expectedShare/_fts_v15_stream_${System.currentTimeMillis()}"

        try {
            // 1. Test connection with blank share name succeeds and discovers shares
            val testRes = sharedMgr.testConnection(profile)
            assertTrue("Blank-share testConnection failed: ${testRes.exceptionOrNull()?.message}", testRes.isSuccess)
            assertTrue("Expected share count message, got ${testRes.getOrNull()}", testRes.getOrNull()?.contains("共享文件夹") == true)

            // 2. Listing smb://<id> enumerates visible disk shares including "Shared" and hides IPC$/ADMIN$/C$
            val driver = sharedMgr.getOrConnectDriver(profileId)
            val serverRootList = driver.listDirectory(profile.rootPath)
            assertTrue("Server root list error: ${serverRootList.errorMessage}", serverRootList.errorMessage == null)
            assertTrue("Server root should be marked read-only", serverRootList.isReadOnlyMount)
            val shareNames = serverRootList.entries.map { it.name }
            assertTrue("Expected '$expectedShare' in enumerated shares: $shareNames", shareNames.any { it.equals(expectedShare, ignoreCase = true) })
            assertTrue("IPC$/ADMIN$ should be hidden by default: $shareNames", shareNames.none { it.endsWith('$') })

            // 3. Entering an enumerated share on the SAME session lists its real contents
            val shareEntry = serverRootList.entries.first { it.name.equals(expectedShare, ignoreCase = true) }
            val insideShare = driver.listDirectory(shareEntry.path)
            assertTrue("Inside share list error: ${insideShare.errorMessage}", insideShare.errorMessage == null)
            assertTrue("Expected files inside $expectedShare", insideShare.entries.isNotEmpty())

            // 4. Upload a 1.5 MiB patterned file and stream-read it via RemoteStreamProvider + ProxyFileDescriptor
            assertEquals(0, remoteOps.createDirectory(testFolderRemotePath))
            val sampleSize = 1536 * 1024 + 513 // ~1.5 MiB (spans 4 x 512 KiB blocks)
            val pattern = ByteArray(sampleSize) { idx -> ((idx * 131 + 17) and 0xFF).toByte() }
            val localFile = File(tmpDir, "stream_sample.mp4").apply { writeBytes(pattern) }

            val upExec = LocalFileJobExecutor(ops = remoteOps, sourceOps = localOps, targetOps = remoteOps)
            val upSnap = upExec.execute(
                jobId = "v15-up",
                initialSnapshot = FileJobSnapshot("v15-up", FileJobKind.COPY, "Upload", testFolderRemotePath, FileJobStatus.QUEUED),
                request = FileJobRequest.Copy(listOf(localFile.absolutePath), testFolderRemotePath, AccessBackend.ORDINARY, AccessBackend.SMB),
                control = JobControlHandle(),
                onUpdate = {},
                onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
            )
            assertEquals("Upload failed: ${upSnap.errorSummary}", FileJobStatus.COMPLETED, upSnap.status)

            val remoteVideoPath = PathFormat.childPath(testFolderRemotePath, localFile.name)
            val (streamUri, streamMime) = RemoteStreamProvider.issue(
                context = ctx,
                remotePath = remoteVideoPath,
                displayName = localFile.name,
                sizeBytes = sampleSize.toLong(),
            )
            assertEquals("video/mp4", streamMime)
            assertEquals("video/mp4", ctx.contentResolver.getType(streamUri))

            // 5. Verify OpenableColumns query returns display name & exact size
            ctx.contentResolver.query(
                streamUri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(localFile.name, cursor.getString(0))
                assertEquals(sampleSize.toLong(), cursor.getLong(1))
            } ?: error("Expected non-null cursor from RemoteStreamProvider.query")

            // 6. Open seekable ProxyFileDescriptor via ContentResolver and perform random-access seeks
            val pfd = ctx.contentResolver.openFileDescriptor(streamUri, "r")
                ?: error("openFileDescriptor returned null")
            pfd.use { fd ->
                assertEquals(sampleSize.toLong(), fd.statSize)
                FileInputStream(fd.fileDescriptor).channel.use { ch ->
                    fun readSlice(offset: Long, len: Int): ByteArray {
                        val bb = java.nio.ByteBuffer.allocate(len)
                        var pos = offset
                        while (bb.hasRemaining()) {
                            val n = ch.read(bb, pos)
                            if (n <= 0) break
                            pos += n
                        }
                        return bb.array()
                    }

                    // Trailer seek (MP4 moov at end)
                    val tailOff = (sampleSize - 4096).toLong()
                    assertArrayEquals(
                        pattern.copyOfRange(tailOff.toInt(), sampleSize),
                        readSlice(tailOff, 4096),
                    )
                    // Header seek (offset 0)
                    assertArrayEquals(
                        pattern.copyOfRange(0, 8192),
                        readSlice(0L, 8192),
                    )
                    // Cross-block middle seek (across 512 KiB boundary)
                    val midOff = 512L * 1024L - 1024L
                    assertArrayEquals(
                        pattern.copyOfRange(midOff.toInt(), midOff.toInt() + 4096),
                        readSlice(midOff, 4096),
                    )
                }
            }
        } finally {
            runCatching {
                val delExec = LocalFileJobExecutor(ops = remoteOps, sourceOps = remoteOps, targetOps = remoteOps)
                delExec.execute(
                    jobId = "v15-cleanup",
                    initialSnapshot = FileJobSnapshot("v15-cleanup", FileJobKind.DELETE, "Cleanup", testFolderRemotePath, FileJobStatus.QUEUED),
                    request = FileJobRequest.Delete(listOf(testFolderRemotePath), testFolderRemotePath, AccessBackend.SMB, AccessBackend.SMB),
                    control = JobControlHandle(),
                    onUpdate = {},
                    onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
                )
            }
            sharedMgr.deleteProfile(profileId)
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun remoteProfileDialogAllowsSubmittingSmbWithBlankShareName() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .forEach { it.finish() }
        }
        SystemClock.sleep(150)

        val pkg = instrumentation.targetContext.packageName
        val component = "$pkg/${MainActivity::class.java.name}"
        val userId = Process.myUid() / 100_000
        val out = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(
                "am start -W --user $userId --activity-clear-task -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

        var launched: MainActivity? = null
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline && launched == null) {
            instrumentation.runOnMainSync {
                val candidate = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .firstOrNull { !it.isFinishing && it.hasWindowFocus() }
                if (candidate != null) {
                    candidate.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    launched = candidate
                }
            }
            if (launched == null) SystemClock.sleep(40)
        }
        val activity = requireNotNull(launched)
        try {
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("nav_add_remote").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("remote_profile_dialog_root").assertIsDisplayed()
            // Leave shareName blank, only enter host -> Save button must become enabled
            composeRule.onNodeWithTag("remote_input_host").performTextInput("192.168.66.110")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("remote_save_btn").assertIsEnabled()
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
        }
    }
}
