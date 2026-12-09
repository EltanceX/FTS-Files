package io.github.eltancex.ftsfilemanager.remote

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.editor.LineEnding
import io.github.eltancex.ftsfilemanager.editor.TextDocumentStore
import io.github.eltancex.ftsfilemanager.editor.TextLoadOutcome
import io.github.eltancex.ftsfilemanager.jobs.ConflictAction
import io.github.eltancex.ftsfilemanager.jobs.ConflictDecision
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.FileJobKind
import io.github.eltancex.ftsfilemanager.jobs.FileJobRequest
import io.github.eltancex.ftsfilemanager.jobs.FileJobSnapshot
import io.github.eltancex.ftsfilemanager.jobs.FileJobStatus
import io.github.eltancex.ftsfilemanager.jobs.JobControlHandle
import io.github.eltancex.ftsfilemanager.jobs.LocalFileJobExecutor
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.StandardCharsets

@RunWith(AndroidJUnit4::class)
class V12Step4RemoteSmbDeviceTest {
    @Test
    fun androidKeyStoreSecretVaultEncryptsAndDecryptsOnRealDevice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val tmpDir = File(ctx.cacheDir, "fts_ks_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val repo1 = RemoteProfileRepository(tmpDir, AndroidKeyStoreSecretVault("fts_test_ks_alias_v1"))
            val saved = repo1.upsert(
                RemoteProfile(
                    id = "ks-smb",
                    name = "Keystore Test",
                    protocol = RemoteProtocol.SMB,
                    host = "192.168.66.110",
                    shareName = "Shared",
                    authMode = RemoteAuthMode.PASSWORD,
                    username = "tester",
                    password = "RealDeviceKeystoreSecret!42",
                ),
            )
            val diskRaw = File(tmpDir, "fts_remote_profiles.json").readText(StandardCharsets.UTF_8)
            assertFalse("Plaintext password must not exist on disk", diskRaw.contains("RealDeviceKeystoreSecret!42"))
            assertTrue("Expected gcm1: ciphertext", diskRaw.contains("gcm1:"))

            val repo2 = RemoteProfileRepository(tmpDir, AndroidKeyStoreSecretVault("fts_test_ks_alias_v1"))
            val reloaded = repo2.findById(saved.id)
            assertNotNull(reloaded)
            assertEquals("RealDeviceKeystoreSecret!42", reloaded!!.password)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun smbDriverConnectsToHostSharedFolderAndPerformsFullCrudAndCrossCopy() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("smbHost")?.takeIf { it.isNotBlank() } ?: "192.168.66.110"
        val share = args.getString("smbShare")?.takeIf { it.isNotBlank() } ?: "Shared"

        val tmpStore = File(ctx.cacheDir, "fts_smb_live_${System.currentTimeMillis()}").apply { mkdirs() }
        val repo = RemoteProfileRepository(tmpStore, SoftwareAesGcmSecretVault())
        val mgr = RemoteConnectionManager(repo, tmpStore)
        val profile = repo.upsert(
            RemoteProfile(
                id = "host-shared",
                name = "Host Shared",
                protocol = RemoteProtocol.SMB,
                host = host,
                port = 445,
                shareName = share,
                authMode = RemoteAuthMode.GUEST_OR_ANONYMOUS,
            ),
        )

        val testFolderName = "_fts_smb_verify_${System.currentTimeMillis()}"
        val testFolderRemotePath = PathFormat.childPath(profile.rootPath, testFolderName)
        val remoteOps = RemoteNetworkOpsAdapter(mgr)
        val localOps = DefaultPosixOpsAdapter()

        try {
            // 1. Test connection & list K:\Shared root
            val testRes = mgr.testConnection(profile)
            assertTrue("testConnection failed: ${testRes.exceptionOrNull()?.message}", testRes.isSuccess)

            val driver = mgr.getOrConnectDriver(profile.id)
            val rootListed = driver.listDirectory(profile.rootPath)
            assertTrue("Root list failed: ${rootListed.errorMessage}", rootListed.errorMessage == null)
            assertTrue("Expected real files in K:\\Shared", rootListed.entries.isNotEmpty())
            assertTrue("Expected real SMB totalSpaceBytes > 0", rootListed.totalSpaceBytes > 0L)

            // 2. Remote mkdir + TextDocumentStore write & read back + rename
            assertEquals(0, remoteOps.createDirectory(testFolderRemotePath))
            assertTrue(remoteOps.isDirectoryNoFollow(testFolderRemotePath))

            val remoteTxt = PathFormat.childPath(testFolderRemotePath, "hello_smb.txt")
            val saveRes = TextDocumentStore.saveInPlace(
                path = remoteTxt,
                text = "Hello from FTS Files tablet over SMB3!\n中文路径与内容验证\n",
                hasUtf8Bom = false,
                lineEnding = LineEnding.LF,
                ops = remoteOps,
            )
            assertTrue("Remote text save failed: ${saveRes.exceptionOrNull()?.message}", saveRes.isSuccess)

            val loaded = TextDocumentStore.load(remoteTxt, maxBytes = 1024L * 1024L, ops = remoteOps)
            assertTrue("Expected TextLoadOutcome.Success, got $loaded", loaded is TextLoadOutcome.Success)
            assertEquals(
                "Hello from FTS Files tablet over SMB3!\n中文路径与内容验证\n",
                (loaded as TextLoadOutcome.Success).document.text,
            )

            val renamedTxt = PathFormat.childPath(testFolderRemotePath, "renamed_smb.txt")
            assertEquals(0, remoteOps.rename(remoteTxt, renamedTxt, replaceExisting = true))
            assertTrue(remoteOps.existsNoFollow(renamedTxt))

            // 3. Cross-backend Local -> SMB -> Local copy via dual-ops LocalFileJobExecutor
            val localSrcFile = File(tmpStore, "local_upload.bin").apply {
                writeBytes(ByteArray(256 * 1024) { idx -> (idx % 251).toByte() })
            }
            val localDownloadDir = File(tmpStore, "downloaded").apply { mkdirs() }

            val uploadExec = LocalFileJobExecutor(ops = remoteOps, sourceOps = localOps, targetOps = remoteOps)
            val upSnap = uploadExec.execute(
                jobId = "smb-up",
                initialSnapshot = FileJobSnapshot("smb-up", FileJobKind.COPY, "Upload", testFolderRemotePath, FileJobStatus.QUEUED),
                request = FileJobRequest.Copy(listOf(localSrcFile.absolutePath), testFolderRemotePath, AccessBackend.ORDINARY, AccessBackend.SMB),
                control = JobControlHandle(),
                onUpdate = {},
                onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
            )
            assertEquals("Upload failed: ${upSnap.errorSummary}", FileJobStatus.COMPLETED, upSnap.status)

            val uploadedRemotePath = PathFormat.childPath(testFolderRemotePath, localSrcFile.name)
            val downloadExec = LocalFileJobExecutor(ops = localOps, sourceOps = remoteOps, targetOps = localOps)
            val dlSnap = downloadExec.execute(
                jobId = "smb-dl",
                initialSnapshot = FileJobSnapshot("smb-dl", FileJobKind.COPY, "Download", localDownloadDir.absolutePath, FileJobStatus.QUEUED),
                request = FileJobRequest.Copy(listOf(uploadedRemotePath), localDownloadDir.absolutePath, AccessBackend.SMB, AccessBackend.ORDINARY),
                control = JobControlHandle(),
                onUpdate = {},
                onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
            )
            assertEquals("Download failed: ${dlSnap.errorSummary}", FileJobStatus.COMPLETED, dlSnap.status)
            val downloadedFile = File(localDownloadDir, localSrcFile.name)
            assertTrue(downloadedFile.isFile)
            assertTrue(
                "Round-tripped 256 KiB binary bytes must match identically",
                localSrcFile.readBytes().contentEquals(downloadedFile.readBytes()),
            )

            // 4. Remote bounded cache staging for external open
            val staged = mgr.stageRemoteFileToCache(renamedTxt)
            assertTrue("Staging failed: ${staged.exceptionOrNull()?.message}", staged.isSuccess)
            assertTrue(staged.getOrThrow().readText(StandardCharsets.UTF_8).contains("中文路径与内容验证"))
        } finally {
            // Clean up remote test directory cleanly
            runCatching {
                val delExec = LocalFileJobExecutor(ops = remoteOps, sourceOps = remoteOps, targetOps = remoteOps)
                delExec.execute(
                    jobId = "smb-cleanup",
                    initialSnapshot = FileJobSnapshot("smb-cleanup", FileJobKind.DELETE, "Cleanup", profile.rootPath, FileJobStatus.QUEUED),
                    request = FileJobRequest.Delete(listOf(testFolderRemotePath), profile.rootPath, AccessBackend.SMB, AccessBackend.SMB),
                    control = JobControlHandle(),
                    onUpdate = {},
                    onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
                )
            }
            mgr.disconnectAll()
            tmpStore.deleteRecursively()
        }
    }
}
