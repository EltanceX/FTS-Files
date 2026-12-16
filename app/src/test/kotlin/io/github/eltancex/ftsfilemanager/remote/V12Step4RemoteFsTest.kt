package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.jobs.ConflictAction
import io.github.eltancex.ftsfilemanager.jobs.ConflictDecision
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.FileJobKind
import io.github.eltancex.ftsfilemanager.jobs.FileJobRequest
import io.github.eltancex.ftsfilemanager.jobs.FileJobSnapshot
import io.github.eltancex.ftsfilemanager.jobs.FileJobStatus
import io.github.eltancex.ftsfilemanager.jobs.JobControlHandle
import io.github.eltancex.ftsfilemanager.jobs.LocalFileJobExecutor
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.PrivilegedPathPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

class V12Step4RemoteFsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun remotePathsNormalizeParentChildAndBreadcrumbsCorrectly() {
        val smbServerRoot = PathFormat.normalizePosixPath("smb://p1/")
        assertEquals("smb://p1", smbServerRoot)
        assertFalse(PathFormat.canGoUp(smbServerRoot))
        assertEquals("smb://p1", PathFormat.parentPath(smbServerRoot))

        val smbRoot = PathFormat.normalizePosixPath("smb://p1/Shared/")
        assertEquals("smb://p1/Shared", smbRoot)
        assertTrue(PathFormat.canGoUp(smbRoot))
        assertEquals("smb://p1", PathFormat.parentPath(smbRoot))
        assertEquals("Shared", PathFormat.fileName(smbRoot))

        val smbChild = PathFormat.childPath(smbRoot, "hw/runtime.log.txt")
        assertEquals("smb://p1/Shared/hw/runtime.log.txt", smbChild)
        assertTrue(PathFormat.canGoUp(smbChild))
        assertEquals("smb://p1/Shared/hw", PathFormat.parentPath(smbChild))
        assertEquals("runtime.log.txt", PathFormat.fileName(smbChild))

        val smbParsed = ParsedRemotePath.parse(smbChild) as ParsedRemotePath.Smb
        assertEquals("p1", smbParsed.profileId)
        assertEquals("Shared", smbParsed.shareName)
        assertEquals("hw\\runtime.log.txt", smbParsed.smbRelativePath)

        val smbCrumbs = PathFormat.breadcrumbSegments(smbChild) { "SMB · 本机" }
        assertEquals(
            listOf(
                "SMB · 本机" to "smb://p1",
                "Shared" to "smb://p1/Shared",
                "hw" to "smb://p1/Shared/hw",
                "runtime.log.txt" to "smb://p1/Shared/hw/runtime.log.txt",
            ),
            smbCrumbs,
        )

        val sftpRoot = PathFormat.normalizePosixPath("sftp://s1")
        assertEquals("sftp://s1/", sftpRoot)
        assertFalse(PathFormat.canGoUp(sftpRoot))
        val sftpFile = PathFormat.childPath(sftpRoot, "etc/hosts")
        assertEquals("sftp://s1/etc/hosts", sftpFile)
        assertEquals("sftp://s1/etc", PathFormat.parentPath(sftpFile))
        assertEquals("sftp://s1/", PathFormat.parentPath("sftp://s1/etc"))
        val sftpParsed = ParsedRemotePath.parse(sftpFile) as ParsedRemotePath.Sftp
        assertEquals("s1", sftpParsed.profileId)
        assertEquals("/etc/hosts", sftpParsed.remotePosixPath)
    }

    @Test
    fun remoteProfileRepositoryEncryptsSecretsAtRestWithAesGcm() {
        val dir = tmp.newFolder("remote_profiles")
        val vault = SoftwareAesGcmSecretVault()
        val repo1 = RemoteProfileRepository(dir, vault)

        val smb = RemoteProfile(
            id = "smb-home",
            name = "本机 Shared",
            protocol = RemoteProtocol.SMB,
            host = "192.168.66.110",
            port = 445,
            shareName = "Shared",
            authMode = RemoteAuthMode.PASSWORD,
            username = "devuser",
            password = "SuperSecretSmbPassword!2026",
        )
        val sftp = RemoteProfile(
            id = "sftp-dev",
            name = "Linux Dev Box",
            protocol = RemoteProtocol.SFTP,
            host = "10.0.0.5",
            port = 22,
            initialPath = "/home/dev",
            authMode = RemoteAuthMode.SSH_PRIVATE_KEY,
            username = "dev",
            privateKeyPem = "-----BEGIN OPENSSH PRIVATE KEY-----\nSECRET_KEY_BODY\n-----END OPENSSH PRIVATE KEY-----",
            privateKeyPassphrase = "KeyPassphrase#99",
            trustedHostKeyFingerprint = "SHA256:abc123fingerprint",
        )

        repo1.upsert(smb)
        repo1.upsert(sftp)

        // Verify disk JSON does NOT contain any plaintext credential
        val rawJson = File(dir, "fts_remote_profiles.json").readText(StandardCharsets.UTF_8)
        assertFalse("Password must be encrypted at rest", rawJson.contains("SuperSecretSmbPassword!2026"))
        assertFalse("Private key must be encrypted at rest", rawJson.contains("SECRET_KEY_BODY"))
        assertFalse("Passphrase must be encrypted at rest", rawJson.contains("KeyPassphrase#99"))
        assertTrue("Ciphertext prefix gcm1: must be present", rawJson.contains("gcm1:"))

        // Reload with fresh repo instance
        val repo2 = RemoteProfileRepository(dir, vault)
        assertEquals(2, repo2.current.size)
        val loadedSmb = repo2.findById("smb-home")
        assertNotNull(loadedSmb)
        assertEquals("SuperSecretSmbPassword!2026", loadedSmb!!.password)
        assertEquals("smb://smb-home/Shared", loadedSmb.rootPath)

        val loadedSftp = repo2.findById("sftp-dev")
        assertNotNull(loadedSftp)
        assertTrue(loadedSftp!!.privateKeyPem.contains("SECRET_KEY_BODY"))
        assertEquals("KeyPassphrase#99", loadedSftp.privateKeyPassphrase)
        assertEquals("SHA256:abc123fingerprint", loadedSftp.trustedHostKeyFingerprint)
        assertEquals("sftp://sftp-dev/home/dev", loadedSftp.rootPath)
    }

    @Test
    fun sftpHostKeySha256FingerprintMatchesOpenSshFormat() {
        val fp = SftpVfsDriver.computeSha256Fingerprint("test-host-key-bytes".toByteArray())
        assertTrue(fp.startsWith("SHA256:"))
        assertFalse("OpenSSH SHA256 fingerprints omit '=' padding", fp.endsWith("="))
        assertEquals(fp, SftpVfsDriver.computeSha256Fingerprint("test-host-key-bytes".toByteArray()))
    }

    @Test
    fun dualOpsLocalFileJobExecutorStreamsAcrossDistinctBackends() = runBlocking {
        val srcRoot = tmp.newFolder("src_backend")
        val dstRoot = tmp.newFolder("dst_backend")
        val subDir = File(srcRoot, "nested").apply { mkdirs() }
        File(subDir, "hello.txt").writeText("Cross-backend SMB/SFTP stream test!", StandardCharsets.UTF_8)

        val baseOps = DefaultPosixOpsAdapter()
        // Wrap as two distinct adapter instances (simulating Local <-> SMB)
        val srcOps = object : PosixOpsAdapter by baseOps {
            override fun openInputStream(path: String): InputStream = baseOps.openInputStream(path)
            override fun openOutputStream(path: String): OutputStream = baseOps.openOutputStream(path)
        }
        val dstOps = object : PosixOpsAdapter by baseOps {
            override fun openInputStream(path: String): InputStream = baseOps.openInputStream(path)
            override fun openOutputStream(path: String): OutputStream = baseOps.openOutputStream(path)
        }

        val executor = LocalFileJobExecutor(ops = dstOps, sourceOps = srcOps, targetOps = dstOps)
        val srcPath = PathFormat.normalizePosixPath(subDir.absolutePath.replace('\\', '/'))
        val dstPath = PathFormat.normalizePosixPath(dstRoot.absolutePath.replace('\\', '/'))

        val copySnap = executor.execute(
            jobId = "job-cross-copy",
            initialSnapshot = FileJobSnapshot("job-cross-copy", FileJobKind.COPY, "Cross copy", dstPath, FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(srcPath), dstPath, AccessBackend.ORDINARY, AccessBackend.SMB),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
        )
        assertEquals(FileJobStatus.COMPLETED, copySnap.status)
        val copiedFile = File(dstRoot, "nested/hello.txt")
        assertTrue(copiedFile.isFile)
        assertEquals("Cross-backend SMB/SFTP stream test!", copiedFile.readText(StandardCharsets.UTF_8))

        // Now test cross-backend MOVE (stream copy + unlink source)
        val moveTargetDir = tmp.newFolder("move_dst")
        val moveDstPath = PathFormat.normalizePosixPath(moveTargetDir.absolutePath.replace('\\', '/'))
        val moveSnap = executor.execute(
            jobId = "job-cross-move",
            initialSnapshot = FileJobSnapshot("job-cross-move", FileJobKind.MOVE, "Cross move", moveDstPath, FileJobStatus.QUEUED),
            request = FileJobRequest.Move(listOf(srcPath), moveDstPath, AccessBackend.SMB, AccessBackend.ORDINARY),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = true) },
        )
        assertEquals(FileJobStatus.COMPLETED, moveSnap.status)
        assertFalse("Source should be removed after cross-backend move", subDir.exists())
        assertEquals(
            "Cross-backend SMB/SFTP stream test!",
            File(moveTargetDir, "nested/hello.txt").readText(StandardCharsets.UTF_8),
        )
    }

    @Test
    fun remoteBackendRoutingAndInferenceWorkAsExpected() {
        assertEquals(AccessBackend.SMB, PrivilegedPathPolicy.inferBackendForPath("smb://p1/Shared/hw", AccessBackend.ORDINARY))
        assertEquals(AccessBackend.SFTP, PrivilegedPathPolicy.inferBackendForPath("sftp://s1/var/log", AccessBackend.ORDINARY))

        fun remoteEntry(name: String) = FsEntry(
            path = "smb://p1/Shared/$name",
            name = name,
            kind = FsEntryKind.FILE,
            sizeBytes = 4096L,
            modifiedEpochMs = 0L,
            modifiedLabel = "—",
            typeLabel = "文件",
            posixMode = "-rw-r--r--",
            owner = "SMB",
            selinuxContext = "",
        )

        val settings = AppSettings()
        assertEquals(
            FileOpenAction.TEXT_EDITOR,
            BuiltInFileRouter.resolveDefaultOpen(remoteEntry("runtime.log.txt"), AccessBackend.SMB, settings).action,
        )
        assertEquals(
            FileOpenAction.IMAGE_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(remoteEntry("无标题.png"), AccessBackend.SMB, settings).action,
        )
        assertEquals(
            FileOpenAction.ARCHIVE_BROWSER,
            BuiltInFileRouter.resolveDefaultOpen(remoteEntry("bundle.zip"), AccessBackend.SFTP, settings).action,
        )
        assertEquals(
            FileOpenAction.PDF_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(remoteEntry("manual.pdf"), AccessBackend.SMB, settings).action,
        )
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(remoteEntry("report.docx"), AccessBackend.SMB, settings).action,
        )
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(remoteEntry("demo.apk"), AccessBackend.SMB, settings).action,
        )
    }
}
