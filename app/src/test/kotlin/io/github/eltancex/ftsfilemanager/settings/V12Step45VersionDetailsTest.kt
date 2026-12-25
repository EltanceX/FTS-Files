package io.github.eltancex.ftsfilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V12Step45VersionDetailsTest {
    @Test
    fun catalogContainsExpectedGitHubLinksAndValidatesUrlSchemes() {
        assertEquals("https://github.com/EltanceX/FTS-Files", AppVersionCatalog.GITHUB_REPO_URL)
        assertEquals("https://github.com/EltanceX/FTS-Files/releases", AppVersionCatalog.GITHUB_RELEASES_URL)
        assertEquals("https://github.com/EltanceX/FTS-Files/issues", AppVersionCatalog.GITHUB_ISSUES_URL)

        assertTrue(AppVersionCatalog.isSupportedExternalUrl(AppVersionCatalog.GITHUB_RELEASES_URL))
        assertTrue(AppVersionCatalog.isSupportedExternalUrl("  https://example.com/path  "))
        assertTrue(AppVersionCatalog.isSupportedExternalUrl("http://localhost:8080"))
        assertFalse(AppVersionCatalog.isSupportedExternalUrl(""))
        assertFalse(AppVersionCatalog.isSupportedExternalUrl("file:///etc/passwd"))
        assertFalse(AppVersionCatalog.isSupportedExternalUrl("javascript:alert(1)"))
        assertFalse(AppVersionCatalog.isSupportedExternalUrl("intent://foo"))
    }

    @Test
    fun releaseHistoryCoversAllPublicMilestonesWithHighlights() {
        val versions = AppVersionCatalog.releaseHistory.map { it.version }
        assertEquals(listOf("v1.8.0", "v1.7.0", "v1.6.0", "v1.5.0", "v1.4.0", "v1.3.0", "v1.2.0", "v1.1.0", "v1.0.0"), versions)
        assertEquals(versions.size, versions.toSet().size)
        AppVersionCatalog.releaseHistory.forEach { release ->
            assertTrue("Title must not be blank for ${release.version}", release.title.isNotBlank())
            assertTrue("Summary must not be blank for ${release.version}", release.summary.isNotBlank())
            assertTrue("Highlights must not be empty for ${release.version}", release.highlights.isNotEmpty())
        }
    }

    @Test
    fun buildInfoFormatsVersionAndDiagnosticsCleanly() {
        val info = AppBuildInfo(
            versionName = "1.8.0",
            versionCode = 180,
            buildType = "release",
            applicationId = "io.github.eltancex.ftsfilemanager",
            androidRelease = "16",
            sdkInt = 36,
            primaryAbi = "arm64-v8a",
            nativeProbeSummary = "posix-ok fts3-ok",
            allFilesAccessGranted = true,
        )

        assertEquals("v1.8.0 (180)", info.versionDisplay)
        assertFalse(info.isDebugBuild)

        val diag = info.formatDiagnostics()
        assertTrue(diag.contains("FTS Files v1.8.0 (180) [release]"))
        assertTrue(diag.contains("Package: io.github.eltancex.ftsfilemanager"))
        assertTrue(diag.contains("Android: 16 (API 36) · ABI: arm64-v8a"))
        assertTrue(diag.contains("AllFilesAccess: Granted"))
        assertTrue(diag.contains("NativeEngine: posix-ok fts3-ok"))
    }
}
