package io.github.eltancex.ftsfilemanager.devtools

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

class V13Step2AppExtractorTest {

    private fun sampleApp(
        pkg: String,
        label: String,
        ver: String = "1.0.0",
        isSystem: Boolean = false,
        basePath: String = "/tmp/base.apk",
        splits: List<String> = emptyList(),
        size: Long = 1024L,
        updated: Long = 1_000L,
    ) = InstalledAppRecord(
        packageName = pkg,
        appLabel = label,
        versionName = ver,
        versionCode = 100L,
        isSystemApp = isSystem,
        isUpdatedSystemApp = false,
        baseApkPath = basePath,
        splitApkPaths = splits,
        totalApkBytes = size,
        lastUpdateTimeMs = updated,
        minSdk = 29,
        targetSdk = 36,
    )

    @Test
    fun filenameSanitizationNamingAndConflictDeduplication() {
        val single = sampleApp(pkg = "com.example.app", label = "My:App/Test*?", ver = "2.1/beta")
        assertEquals("My_App_Test_com.example.app_v2.1_beta.apk", AppExtractorEngine.buildOutputFileName(single, SplitExtractMode.BUNDLE_APKS))

        val split = single.copy(splitApkPaths = listOf("/tmp/split_arm64.apk"))
        assertEquals("My_App_Test_com.example.app_v2.1_beta.apks", AppExtractorEngine.buildOutputFileName(split, SplitExtractMode.BUNDLE_APKS))
        assertEquals("My_App_Test_com.example.app_v2.1_beta.apk", AppExtractorEngine.buildOutputFileName(split, SplitExtractMode.BASE_ONLY))

        val dir = Files.createTempDirectory("fts_apk_name_test").toFile()
        try {
            val f1 = AppExtractorEngine.resolveUniqueTargetFile(dir, "demo.apk")
            assertEquals("demo.apk", f1.name)
            f1.writeText("1")
            val f2 = AppExtractorEngine.resolveUniqueTargetFile(dir, "demo.apk")
            assertEquals("demo (2).apk", f2.name)
            f2.writeText("2")
            val f3 = AppExtractorEngine.resolveUniqueTargetFile(dir, "demo.apk")
            assertEquals("demo (3).apk", f3.name)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun filterAndSortCoversCategoriesQueryAndOrdering() {
        val apps = listOf(
            sampleApp("com.b.user", "Beta Tool", isSystem = false, size = 5000L, updated = 200L),
            sampleApp("com.a.user", "Alpha Files", isSystem = false, size = 1000L, updated = 500L),
            sampleApp("com.android.settings", "System Settings", isSystem = true, size = 9000L, updated = 100L),
        )

        val userOnly = AppExtractorEngine.filterAndSort(apps, AppFilterCategory.USER, "", AppSortField.NAME, descending = false)
        assertEquals(listOf("com.a.user", "com.b.user"), userOnly.map { it.packageName })

        val sysOnly = AppExtractorEngine.filterAndSort(apps, AppFilterCategory.SYSTEM, "", AppSortField.NAME, descending = false)
        assertEquals(listOf("com.android.settings"), sysOnly.map { it.packageName })

        val bySizeDesc = AppExtractorEngine.filterAndSort(apps, AppFilterCategory.ALL, "", AppSortField.SIZE, descending = true)
        assertEquals(listOf("com.android.settings", "com.b.user", "com.a.user"), bySizeDesc.map { it.packageName })

        val byPkgQuery = AppExtractorEngine.filterAndSort(apps, AppFilterCategory.ALL, "SETTINGS", AppSortField.NAME)
        assertEquals(listOf("com.android.settings"), byPkgQuery.map { it.packageName })
    }

    @Test
    fun extractSingleAndSplitBundleProducesValidArtifactsAndRespectsCancel() {
        val root = Files.createTempDirectory("fts_apk_extract_test").toFile()
        val srcDir = File(root, "src").apply { mkdirs() }
        val outDir = File(root, "out").apply { mkdirs() }
        try {
            val baseBytes = ByteArray(128 * 1024) { ((it * 17) and 0xFF).toByte() }
            val split1Bytes = ByteArray(64 * 1024) { ((it * 29 + 3) and 0xFF).toByte() }
            val split2Bytes = ByteArray(32 * 1024) { ((it * 7 + 11) and 0xFF).toByte() }

            val baseFile = File(srcDir, "base.apk").apply { writeBytes(baseBytes) }
            val split1 = File(srcDir, "split_config.arm64_v8a.apk").apply { writeBytes(split1Bytes) }
            val split2 = File(srcDir, "split_config.zh.apk").apply { writeBytes(split2Bytes) }

            val singleApp = sampleApp(
                pkg = "com.test.single",
                label = "SingleApp",
                basePath = baseFile.absolutePath,
                size = baseBytes.size.toLong(),
            )
            val splitApp = sampleApp(
                pkg = "com.test.bundle",
                label = "BundleApp",
                basePath = baseFile.absolutePath,
                splits = listOf(split1.absolutePath, split2.absolutePath),
                size = (baseBytes.size + split1Bytes.size + split2Bytes.size).toLong(),
            )

            // 1. Batch extract single + split bundle (.apks)
            var progressUpdates = 0
            val batch = AppExtractorEngine.extractBatch(
                apps = listOf(singleApp, splitApp),
                targetDir = outDir,
                splitMode = SplitExtractMode.BUNDLE_APKS,
                onProgress = { progressUpdates++ },
            )
            assertFalse(batch.cancelled)
            assertEquals(2, batch.succeededCount)
            assertEquals(0, batch.failedCount)
            assertTrue(progressUpdates >= 2)

            val singleOut = File(requireNotNull(batch.items[0].outputPath))
            assertTrue(singleOut.name.endsWith(".apk"))
            assertArrayEquals(baseBytes, singleOut.readBytes())

            val bundleOut = File(requireNotNull(batch.items[1].outputPath))
            assertTrue(bundleOut.name.endsWith(".apks"))
            assertTrue(batch.items[1].isSplitBundle)
            ZipFile(bundleOut).use { zf ->
                val names = zf.entries().asSequence().map { it.name }.toSet()
                assertEquals(setOf("base.apk", "split_config.arm64_v8a.apk", "split_config.zh.apk"), names)
                assertArrayEquals(baseBytes, zf.getInputStream(zf.getEntry("base.apk")).readBytes())
                assertArrayEquals(split1Bytes, zf.getInputStream(zf.getEntry("split_config.arm64_v8a.apk")).readBytes())
                assertArrayEquals(split2Bytes, zf.getInputStream(zf.getEntry("split_config.zh.apk")).readBytes())
            }

            // 2. BASE_ONLY mode extracts only base.apk for a split app
            val baseOnlyRes = AppExtractorEngine.extractSingleApp(
                app = splitApp,
                targetDir = outDir,
                splitMode = SplitExtractMode.BASE_ONLY,
            )
            assertTrue(baseOnlyRes.success)
            assertFalse(baseOnlyRes.isSplitBundle)
            val baseOnlyFile = File(requireNotNull(baseOnlyRes.outputPath))
            assertTrue(baseOnlyFile.name.endsWith(".apk"))
            assertArrayEquals(baseBytes, baseOnlyFile.readBytes())

            // 3. Pre-cancelled extraction leaves no .tmp residue
            val cancelFlag = AtomicBoolean(true)
            val cancelledBatch = AppExtractorEngine.extractBatch(
                apps = listOf(singleApp),
                targetDir = outDir,
                splitMode = SplitExtractMode.BUNDLE_APKS,
                cancelled = cancelFlag,
            )
            assertTrue(cancelledBatch.cancelled)
            assertEquals(0, cancelledBatch.succeededCount)
            assertTrue(outDir.listFiles()?.none { it.name.contains(".tmp.") } == true)
            assertNotNull(baseOnlyRes.outputPath)
        } finally {
            root.deleteRecursively()
        }
    }
}
