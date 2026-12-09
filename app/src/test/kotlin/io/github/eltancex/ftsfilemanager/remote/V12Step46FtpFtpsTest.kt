package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.PrivilegedPathPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date

class V12Step46FtpFtpsTest {
    @Test
    fun pathFormatAndParsedRemotePathHandleFtpAndFtps() {
        assertTrue(PathFormat.isFtpPath("ftp://net-f1/docs"))
        assertTrue(PathFormat.isFtpsPath("ftps://net-f2/docs"))
        assertTrue(PathFormat.isRemotePath("ftp://net-f1/"))
        assertTrue(PathFormat.isRemotePath("ftps://net-f2/sub/file.txt"))
        assertFalse(PathFormat.isFtpPath("ftps://net-f2/"))
        assertFalse(PathFormat.isFtpsPath("ftp://net-f1/"))

        assertEquals("net-f1", PathFormat.remoteProfileId("ftp://net-f1/a/b"))
        assertEquals("net-f2", PathFormat.remoteProfileId("ftps://net-f2/"))
        assertEquals("ftp://net-f1/", PathFormat.normalizePosixPath("ftp://net-f1///"))
        assertEquals("ftps://net-f2/a/b", PathFormat.normalizePosixPath("ftps://net-f2//a//b/"))

        assertFalse(PathFormat.canGoUp("ftp://net-f1/"))
        assertTrue(PathFormat.canGoUp("ftp://net-f1/docs"))
        assertEquals("ftp://net-f1/", PathFormat.parentPath("ftp://net-f1/docs"))
        assertEquals("ftps://net-f2/docs", PathFormat.parentPath("ftps://net-f2/docs/notes.txt"))

        assertEquals("ftp://net-f1/docs", PathFormat.childPath("ftp://net-f1/", "docs"))
        assertEquals("ftps://net-f2/docs/notes.txt", PathFormat.childPath("ftps://net-f2/docs", "notes.txt"))
        assertEquals("/", PathFormat.fileName("ftp://net-f1/"))
        assertEquals("notes.txt", PathFormat.fileName("ftps://net-f2/docs/notes.txt"))

        val crumbs = PathFormat.breadcrumbSegments("ftps://net-f2/a/b") { "SFTPGo FTPS" }
        assertEquals(
            listOf(
                "SFTPGo FTPS" to "ftps://net-f2/",
                "a" to "ftps://net-f2/a",
                "b" to "ftps://net-f2/a/b",
            ),
            crumbs,
        )

        val parsedFtp = ParsedRemotePath.parse("ftp://net-f1/hello/world.txt") as ParsedRemotePath.Ftp
        assertEquals("net-f1", parsedFtp.profileId)
        assertFalse(parsedFtp.isFtps)
        assertEquals("/hello/world.txt", parsedFtp.remotePosixPath)
        assertEquals("ftp://net-f1/hello/world.txt/sub", parsedFtp.childVirtualPath("sub"))

        val parsedFtps = ParsedRemotePath.parse("ftps://net-f2/") as ParsedRemotePath.Ftp
        assertEquals("net-f2", parsedFtps.profileId)
        assertTrue(parsedFtps.isFtps)
        assertEquals("/", parsedFtps.remotePosixPath)
        assertEquals("ftps://net-f2/readme.md", parsedFtps.childVirtualPath("readme.md"))
    }

    @Test
    fun remoteProfileAndPrivilegedPolicySupportFtpAndFtps() {
        val ftpAnon = RemoteProfile(
            id = "p-ftp",
            name = "",
            protocol = RemoteProtocol.FTP,
            host = "192.168.66.110",
            port = 2121,
            initialPath = "/pub",
            authMode = RemoteAuthMode.GUEST_OR_ANONYMOUS,
        )
        assertEquals(AccessBackend.FTP, ftpAnon.backend)
        assertEquals("anonymous@192.168.66.110", ftpAnon.displayName)
        assertEquals("ftp://p-ftp/pub", ftpAnon.rootPath)
        assertTrue(ftpAnon.backend.isRemote)

        val ftpsUser = RemoteProfile(
            id = "p-ftps",
            name = "",
            protocol = RemoteProtocol.FTPS,
            host = "192.168.66.110",
            port = 2990,
            initialPath = "/",
            authMode = RemoteAuthMode.PASSWORD,
            username = "dev",
            password = "secret",
            ftpsMode = FtpsMode.IMPLICIT_TLS,
            ftpPassiveMode = false,
        )
        assertEquals(AccessBackend.FTPS, ftpsUser.backend)
        assertEquals("dev@192.168.66.110", ftpsUser.displayName)
        assertEquals("ftps://p-ftps/", ftpsUser.rootPath)

        assertEquals(
            AccessBackend.FTP,
            PrivilegedPathPolicy.inferBackendForPath("ftp://p-ftp/a", AccessBackend.ORDINARY),
        )
        assertEquals(
            AccessBackend.FTPS,
            PrivilegedPathPolicy.inferBackendForPath("ftps://p-ftps/a", AccessBackend.ORDINARY),
        )
        assertNull(
            PrivilegedPathPolicy.resolveConnectedPrivilegedBackend(
                AccessBackend.FTPS,
                "ftps://p-ftps/",
                shizukuConnected = true,
                rootConnected = true,
            ),
        )
    }

    @Test
    fun repositoryPersistsFtpOptionsAndEncryptedPassword() {
        val dir = File(System.getProperty("java.io.tmpdir"), "fts_ftp_repo_${System.nanoTime()}").apply { mkdirs() }
        try {
            val vault = SoftwareAesGcmSecretVault()
            val repo1 = RemoteProfileRepository(dir, vault)
            repo1.upsert(
                RemoteProfile(
                    id = "ftps-1",
                    name = "SFTPGo FTPS",
                    protocol = RemoteProtocol.FTPS,
                    host = "192.168.66.110",
                    port = 2990,
                    initialPath = "/shared",
                    authMode = RemoteAuthMode.PASSWORD,
                    username = "tester",
                    password = "FtpSecret#2026",
                    trustedHostKeyFingerprint = "SHA256:abc123",
                    ftpsMode = FtpsMode.IMPLICIT_TLS,
                    ftpPassiveMode = false,
                ),
            )

            val rawJson = File(dir, "fts_remote_profiles.json").readText(StandardCharsets.UTF_8)
            assertFalse(rawJson.contains("FtpSecret#2026"))
            assertTrue(rawJson.contains("gcm1:"))

            val repo2 = RemoteProfileRepository(dir, vault)
            val loaded = repo2.findById("ftps-1")
            assertNotNull(loaded)
            assertEquals(RemoteProtocol.FTPS, loaded!!.protocol)
            assertEquals(FtpsMode.IMPLICIT_TLS, loaded.ftpsMode)
            assertFalse(loaded.ftpPassiveMode)
            assertEquals("FtpSecret#2026", loaded.password)
            assertEquals("SHA256:abc123", loaded.trustedHostKeyFingerprint)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun tofuTrustManagerPinsFirstCertAndRejectsChangedCert() {
        val certA = FakeX509Certificate("cert-payload-alpha".toByteArray(StandardCharsets.UTF_8))
        val certB = FakeX509Certificate("cert-payload-beta".toByteArray(StandardCharsets.UTF_8))
        val fpA = FtpVfsDriver.computeCertSha256Fingerprint(certA.encoded)

        // 1. First connection records fingerprint
        var firstSeen: String? = null
        var mismatch: String? = null
        val tmFirst = FtpVfsDriver.TofuX509TrustManager(
            expectedFingerprint = "",
            onFirstSeen = { firstSeen = it },
            onMismatch = { mismatch = it },
        )
        tmFirst.checkServerTrusted(arrayOf(certA), "RSA")
        assertEquals(fpA, firstSeen)
        assertNull(mismatch)

        // 2. Subsequent connection with same cert passes
        val tmPinned = FtpVfsDriver.TofuX509TrustManager(
            expectedFingerprint = fpA,
            onFirstSeen = { error("Should not fire onFirstSeen when already pinned") },
            onMismatch = { mismatch = it },
        )
        tmPinned.checkServerTrusted(arrayOf(certA), "RSA")
        assertNull(mismatch)

        // 3. Different cert is rejected with CertificateException
        var threw = false
        try {
            tmPinned.checkServerTrusted(arrayOf(certB), "RSA")
        } catch (_: CertificateException) {
            threw = true
        }
        assertTrue("Expected CertificateException on mismatched FTPS certificate", threw)
        assertNotNull(mismatch)
        assertTrue(mismatch!!.contains(fpA))

        // 4. Empty chain rejected
        var emptyThrew = false
        try {
            tmPinned.checkServerTrusted(emptyArray(), "RSA")
        } catch (_: CertificateException) {
            emptyThrew = true
        }
        assertTrue(emptyThrew)
    }

    private class FakeX509Certificate(private val raw: ByteArray) : X509Certificate() {
        override fun getEncoded(): ByteArray = raw.copyOf()
        override fun checkValidity() = Unit
        override fun checkValidity(date: Date?) = Unit
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getIssuerDN(): Principal = Principal { "CN=test" }
        override fun getSubjectDN(): Principal = Principal { "CN=test" }
        override fun getNotBefore(): Date = Date(0L)
        override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
        override fun getTBSCertificate(): ByteArray = raw
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getExtensionValue(oid: String?): ByteArray? = null
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun toString(): String = "FakeX509Certificate"
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
    }
}
