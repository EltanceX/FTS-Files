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
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

@RunWith(AndroidJUnit4::class)
class V12Step46RemoteFtpDeviceTest {
    private fun isTcpReachable(host: String, port: Int): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 1_500)
            true
        }
    }.getOrDefault(false)

    @Test
    fun ftpAndFtpsProfilesPersistWithHardwareKeyStore() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val tmpDir = File(ctx.cacheDir, "fts_ftp_ks_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val repo1 = RemoteProfileRepository(tmpDir, AndroidKeyStoreSecretVault("fts_test_ftp_ks_v1"))
            val saved = repo1.upsert(
                RemoteProfile(
                    id = "ks-ftps",
                    name = "SFTPGo FTPS",
                    protocol = RemoteProtocol.FTPS,
                    host = "192.168.66.110",
                    port = 2122,
                    authMode = RemoteAuthMode.PASSWORD,
                    username = "fts_test",
                    password = "HardwareFtpsSecret!99",
                    ftpsMode = FtpsMode.EXPLICIT_TLS,
                    ftpPassiveMode = true,
                ),
            )
            val repo2 = RemoteProfileRepository(tmpDir, AndroidKeyStoreSecretVault("fts_test_ftp_ks_v1"))
            val reloaded = repo2.findById(saved.id)
            assertNotNull(reloaded)
            assertEquals(RemoteProtocol.FTPS, reloaded!!.protocol)
            assertEquals(FtpsMode.EXPLICIT_TLS, reloaded.ftpsMode)
            assertEquals("HardwareFtpsSecret!99", reloaded.password)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun liveSftpGoFtpAndFtpsFullCrudTofuAndCrossCopy() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("ftpHost")?.takeIf { it.isNotBlank() } ?: "192.168.66.110"
        val ftpPort = args.getString("ftpPort")?.toIntOrNull() ?: 2121
        val ftpsExplicitPort = args.getString("ftpsExplicitPort")?.toIntOrNull() ?: 2122
        val ftpsImplicitPort = args.getString("ftpsImplicitPort")?.toIntOrNull() ?: 2990
        val user = args.getString("ftpUser")?.takeIf { it.isNotBlank() } ?: "ftstest"
        val pass = args.getString("ftpPass")?.takeIf { it.isNotBlank() } ?: "FtsTest123!"

        assumeTrue(
            "Skipping live SFTPGo FTP/FTPS test: $host:$ftpPort not reachable",
            isTcpReachable(host, ftpPort),
        )

        val tmpStore = File(ctx.cacheDir, "fts_ftp_live_${System.currentTimeMillis()}").apply { mkdirs() }
        val repo = RemoteProfileRepository(tmpStore, SoftwareAesGcmSecretVault())
        val mgr = RemoteConnectionManager(repo, tmpStore)
        val remoteOps = RemoteNetworkOpsAdapter(mgr)
        val localOps = DefaultPosixOpsAdapter()

        try {
            // === A. Plaintext FTP ===
            val ftpProfile = repo.upsert(
                RemoteProfile(
                    id = "sftpgo-ftp",
                    name = "SFTPGo FTP",
                    protocol = RemoteProtocol.FTP,
                    host = host,
                    port = ftpPort,
                    authMode = RemoteAuthMode.PASSWORD,
                    username = user,
                    password = pass,
                    ftpPassiveMode = true,
                ),
            )
            val ftpTestRes = mgr.testConnection(ftpProfile)
            assertTrue("FTP testConnection failed: ${ftpTestRes.exceptionOrNull()?.message}", ftpTestRes.isSuccess)

            val ftpDirName = "_fts_ftp_verify_${System.currentTimeMillis()}"
            val ftpDirPath = PathFormat.childPath(ftpProfile.rootPath, ftpDirName)
            assertEquals(0, remoteOps.createDirectory(ftpDirPath))
            assertTrue(remoteOps.isDirectoryNoFollow(ftpDirPath))

            val ftpTxt = PathFormat.childPath(ftpDirPath, "中文_ftp.txt")
            val saveRes = TextDocumentStore.saveInPlace(
                path = ftpTxt,
                text = "Hello from FTS Files over FTP!\n中文文件名与内容验证\n",
                hasUtf8Bom = false,
                lineEnding = LineEnding.LF,
                ops = remoteOps,
            )
            assertTrue("FTP text save failed: ${saveRes.exceptionOrNull()?.message}", saveRes.isSuccess)
            val loaded = TextDocumentStore.load(ftpTxt, maxBytes = 1024L * 1024L, ops = remoteOps)
            assertTrue("Expected Success, got $loaded", loaded is TextLoadOutcome.Success)
            assertEquals(
                "Hello from FTS Files over FTP!\n中文文件名与内容验证\n",
                (loaded as TextLoadOutcome.Success).document.text,
            )

            val renamedTxt = PathFormat.childPath(ftpDirPath, "renamed_ftp.txt")
            assertEquals(0, remoteOps.rename(ftpTxt, renamedTxt, replaceExisting = true))
            assertTrue(remoteOps.existsNoFollow(renamedTxt))

            // 256 KiB bidirectional Local <-> FTP binary copy
            val localSrc = File(tmpStore, "ftp_upload.bin").apply {
                writeBytes(ByteArray(256 * 1024) { idx -> ((idx * 7) % 251).toByte() })
            }
            val localDlDir = File(tmpStore, "ftp_dl").apply { mkdirs() }
            val upExec = LocalFileJobExecutor(ops = remoteOps, sourceOps = localOps, targetOps = remoteOps)
            val upSnap = upExec.execute(
                jobId = "ftp-up",
                initialSnapshot = FileJobSnapshot("ftp-up", FileJobKind.COPY, "Upload", ftpDirPath, FileJobStatus.QUEUED),
                request = FileJobRequest.Copy(listOf(localSrc.absolutePath), ftpDirPath, AccessBackend.ORDINARY, AccessBackend.FTP),
                control = JobControlHandle(),
                onUpdate = {},
                onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
            )
            assertEquals("FTP upload failed: ${upSnap.errorSummary}", FileJobStatus.COMPLETED, upSnap.status)

            val uploadedFtpPath = PathFormat.childPath(ftpDirPath, localSrc.name)
            val dlExec = LocalFileJobExecutor(ops = localOps, sourceOps = remoteOps, targetOps = localOps)
            val dlSnap = dlExec.execute(
                jobId = "ftp-dl",
                initialSnapshot = FileJobSnapshot("ftp-dl", FileJobKind.COPY, "Download", localDlDir.absolutePath, FileJobStatus.QUEUED),
                request = FileJobRequest.Copy(listOf(uploadedFtpPath), localDlDir.absolutePath, AccessBackend.FTP, AccessBackend.ORDINARY),
                control = JobControlHandle(),
                onUpdate = {},
                onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
            )
            assertEquals("FTP download failed: ${dlSnap.errorSummary}", FileJobStatus.COMPLETED, dlSnap.status)
            assertTrue(
                "256 KiB FTP round-trip bytes must match",
                localSrc.readBytes().contentEquals(File(localDlDir, localSrc.name).readBytes()),
            )

            // Cache staging for external open
            val staged = mgr.stageRemoteFileToCache(renamedTxt)
            assertTrue("stageRemoteFileToCache failed: ${staged.exceptionOrNull()?.message}", staged.isSuccess)
            assertTrue(staged.getOrThrow().readText().contains("中文文件名与内容验证"))

            // Cleanup FTP folder
            assertEquals(0, remoteOps.unlinkSingle(uploadedFtpPath))
            assertEquals(0, remoteOps.unlinkSingle(renamedTxt))
            assertEquals(0, remoteOps.unlinkSingle(ftpDirPath))

            // === B. Explicit FTPS (AUTH TLS) + TOFU Pinning + MITM Rejection ===
            if (isTcpReachable(host, ftpsExplicitPort)) {
                val ftpsProfile = repo.upsert(
                    RemoteProfile(
                        id = "sftpgo-ftps-exp",
                        name = "SFTPGo FTPS Explicit",
                        protocol = RemoteProtocol.FTPS,
                        host = host,
                        port = ftpsExplicitPort,
                        authMode = RemoteAuthMode.PASSWORD,
                        username = user,
                        password = pass,
                        ftpsMode = FtpsMode.EXPLICIT_TLS,
                        ftpPassiveMode = true,
                    ),
                )
                val driver = mgr.getOrConnectDriver(ftpsProfile.id)
                val listed = driver.listDirectory(ftpsProfile.rootPath)
                assertTrue("Explicit FTPS list failed: ${listed.errorMessage}", listed.errorMessage == null)

                val pinnedProfile = repo.findById(ftpsProfile.id)!!
                assertTrue(
                    "Expected TOFU SHA-256 cert fingerprint persisted, got: '${pinnedProfile.trustedHostKeyFingerprint}'",
                    pinnedProfile.trustedHostKeyFingerprint.startsWith("SHA256:"),
                )

                val ftpsFile = PathFormat.childPath(ftpsProfile.rootPath, "_fts_ftps_exp_${System.currentTimeMillis()}.txt")
                val ftpsSave = TextDocumentStore.saveInPlace(
                    path = ftpsFile,
                    text = "Encrypted Explicit FTPS payload!\n",
                    hasUtf8Bom = false,
                    lineEnding = LineEnding.LF,
                    ops = remoteOps,
                )
                assertTrue("Explicit FTPS write failed: ${ftpsSave.exceptionOrNull()?.message}", ftpsSave.isSuccess)
                val ftpsLoaded = TextDocumentStore.load(ftpsFile, maxBytes = 1024L * 1024L, ops = remoteOps)
                assertTrue("Explicit FTPS read failed: $ftpsLoaded", ftpsLoaded is TextLoadOutcome.Success)
                assertEquals("Encrypted Explicit FTPS payload!\n", (ftpsLoaded as TextLoadOutcome.Success).document.text)
                assertEquals(0, remoteOps.unlinkSingle(ftpsFile))

                // Tampered fingerprint must be rejected!
                val tampered = pinnedProfile.copy(trustedHostKeyFingerprint = "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
                val mitmRes = mgr.testConnection(tampered)
                assertFalse("Tampered FTPS cert fingerprint must be rejected", mitmRes.isSuccess)
            }

            // === C. Implicit FTPS (Direct TLS) ===
            if (isTcpReachable(host, ftpsImplicitPort)) {
                val implicitProfile = repo.upsert(
                    RemoteProfile(
                        id = "sftpgo-ftps-imp",
                        name = "SFTPGo FTPS Implicit",
                        protocol = RemoteProtocol.FTPS,
                        host = host,
                        port = ftpsImplicitPort,
                        authMode = RemoteAuthMode.PASSWORD,
                        username = user,
                        password = pass,
                        ftpsMode = FtpsMode.IMPLICIT_TLS,
                        ftpPassiveMode = true,
                    ),
                )
                val impTest = mgr.testConnection(implicitProfile)
                assertTrue("Implicit FTPS testConnection failed: ${impTest.exceptionOrNull()?.message}", impTest.isSuccess)
                val impDriver = mgr.getOrConnectDriver(implicitProfile.id)
                val impFile = PathFormat.childPath(implicitProfile.rootPath, "_fts_ftps_imp_${System.currentTimeMillis()}.txt")
                val impSave = TextDocumentStore.saveInPlace(
                    path = impFile,
                    text = "Encrypted Implicit FTPS payload!\n",
                    hasUtf8Bom = false,
                    lineEnding = LineEnding.LF,
                    ops = remoteOps,
                )
                assertTrue("Implicit FTPS write failed: ${impSave.exceptionOrNull()?.message}", impSave.isSuccess)
                val impLoaded = TextDocumentStore.load(impFile, maxBytes = 1024L * 1024L, ops = remoteOps)
                assertTrue("Implicit FTPS read failed: $impLoaded", impLoaded is TextLoadOutcome.Success)
                assertEquals("Encrypted Implicit FTPS payload!\n", (impLoaded as TextLoadOutcome.Success).document.text)
                assertEquals(0, remoteOps.unlinkSingle(impFile))
                assertTrue(impDriver.isConnected())
            }
        } finally {
            mgr.disconnectAll()
            tmpStore.deleteRecursively()
        }
    }
}
