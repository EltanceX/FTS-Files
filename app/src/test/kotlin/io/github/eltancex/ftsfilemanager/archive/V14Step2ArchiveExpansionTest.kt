package io.github.eltancex.ftsfilemanager.archive

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Random

class V14Step2ArchiveExpansionTest {

    private fun toPosix(file: File): String {
        val raw = file.absolutePath.replace('\\', '/')
        return if (raw.startsWith("/")) raw else "/$raw"
    }

    @Test
    fun detectsAndStripsAllExtendedArchiveFormats() {
        assertEquals(ArchiveFormat.ZIP, ArchiveFormat.detect("bundle.zip"))
        assertEquals(ArchiveFormat.SEVEN_Z, ArchiveFormat.detect("backup.7z"))
        assertEquals(ArchiveFormat.TAR_GZ, ArchiveFormat.detect("logs.tar.gz"))
        assertEquals(ArchiveFormat.TAR_GZ, ArchiveFormat.detect("logs.tgz"))
        assertEquals(ArchiveFormat.TAR_BZ2, ArchiveFormat.detect("src.tar.bz2"))
        assertEquals(ArchiveFormat.TAR_BZ2, ArchiveFormat.detect("src.tbz2"))
        assertEquals(ArchiveFormat.TAR_XZ, ArchiveFormat.detect("kernel.tar.xz"))
        assertEquals(ArchiveFormat.TAR_XZ, ArchiveFormat.detect("kernel.txz"))
        assertEquals(ArchiveFormat.GZIP_SINGLE, ArchiveFormat.detect("dump.sql.gz"))
        assertEquals(ArchiveFormat.BZIP2_SINGLE, ArchiveFormat.detect("dump.sql.bz2"))
        assertEquals(ArchiveFormat.XZ_SINGLE, ArchiveFormat.detect("dump.sql.xz"))

        assertEquals("logs", ArchiveFormat.stripArchiveExtension("logs.tar.gz"))
        assertEquals("src", ArchiveFormat.stripArchiveExtension("src.tar.bz2"))
        assertEquals("kernel", ArchiveFormat.stripArchiveExtension("kernel.tar.xz"))
        assertEquals("backup", ArchiveFormat.stripArchiveExtension("backup.7z"))
    }

    @Test
    fun zipCompressionLevelsAndEncryptionModesRoundTripWithPasswordGuards() {
        val tmpDir = Files.createTempDirectory("fts_zip_adv_").toFile()
        try {
            val engine = ArchiveEngine()
            val payloadDir = File(tmpDir, "src").apply { mkdirs() }
            val textFile = File(payloadDir, "repeatable.txt")
            val textContent = "FTS Files Fluent 2 Archive Compression Benchmark 0123456789\n".repeat(1500)
            textFile.writeText(textContent)

            // 1. STORE vs ULTRA compression level
            val storeZip = File(tmpDir, "store.zip")
            val ultraZip = File(tmpDir, "ultra.zip")
            engine.createArchive(
                sourcePaths = listOf(toPosix(textFile)),
                outputArchivePath = toPosix(storeZip),
                format = ArchiveFormat.ZIP,
                options = ArchiveCreateOptions(compressionLevel = ArchiveCompressionLevel.STORE),
            )
            engine.createArchive(
                sourcePaths = listOf(toPosix(textFile)),
                outputArchivePath = toPosix(ultraZip),
                format = ArchiveFormat.ZIP,
                options = ArchiveCreateOptions(compressionLevel = ArchiveCompressionLevel.ULTRA),
            )
            assertTrue(
                "STORE (${storeZip.length()}) should be much larger than ULTRA (${ultraZip.length()})",
                storeZip.length() > ultraZip.length() * 5,
            )

            // 2. AES-256, AES-128, ZipCrypto encrypted round-trip + wrong/missing password checks
            for (enc in listOf(ZipEncryptionType.AES_256, ZipEncryptionType.AES_128, ZipEncryptionType.ZIP_STANDARD)) {
                val encZip = File(tmpDir, "enc_${enc.name}.zip")
                val secret = "Fts@2026!#${enc.name}"
                engine.createArchive(
                    sourcePaths = listOf(toPosix(payloadDir)),
                    outputArchivePath = toPosix(encZip),
                    format = ArchiveFormat.ZIP,
                    options = ArchiveCreateOptions(
                        compressionLevel = ArchiveCompressionLevel.NORMAL,
                        password = secret,
                        zipEncryption = enc,
                    ),
                )

                val listing = engine.listEntries(toPosix(encZip))
                assertTrue("Expected encrypted flag for $enc", listing.isEncrypted)
                assertTrue(listing.entries.any { it.normalizedPath.endsWith("repeatable.txt") && it.isEncrypted })

                val outMissing = File(tmpDir, "out_missing_${enc.name}")
                try {
                    engine.extractArchive(toPosix(encZip), toPosix(outMissing))
                    fail("Missing password should throw ArchivePasswordRequiredException for $enc")
                } catch (e: ArchivePasswordRequiredException) {
                    assertTrue(!e.wrongPassword)
                }

                val outWrong = File(tmpDir, "out_wrong_${enc.name}")
                try {
                    engine.extractArchive(toPosix(encZip), toPosix(outWrong), password = "wrong-password")
                    fail("Wrong password should throw ArchivePasswordRequiredException for $enc")
                } catch (e: ArchivePasswordRequiredException) {
                    assertTrue("Expected wrongPassword=true for $enc", e.wrongPassword)
                }

                val outOk = File(tmpDir, "out_ok_${enc.name}")
                val res = engine.extractArchive(toPosix(encZip), toPosix(outOk), password = secret)
                assertTrue(res.entryCount >= 1)
                assertEquals(textContent, File(outOk, "src/repeatable.txt").readText())
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun splitEncryptedZipCreatesMultipleVolumesAndExtractsCleanly() {
        val tmpDir = Files.createTempDirectory("fts_split_zip_").toFile()
        try {
            val engine = ArchiveEngine()
            // Random incompressible bytes guarantee multiple 64 KiB volumes
            val rawBytes = ByteArray(220 * 1024)
            Random(42L).nextBytes(rawBytes)
            val dataFile = File(tmpDir, "blob.bin").apply { writeBytes(rawBytes) }

            val splitDir = File(tmpDir, "packed").apply { mkdirs() }
            val splitZip = File(splitDir, "bundle.zip")
            val createRes = engine.createArchive(
                sourcePaths = listOf(toPosix(dataFile)),
                outputArchivePath = toPosix(splitZip),
                format = ArchiveFormat.ZIP,
                options = ArchiveCreateOptions(
                    compressionLevel = ArchiveCompressionLevel.STORE,
                    password = "SplitSecret99",
                    zipEncryption = ZipEncryptionType.AES_256,
                    splitSizeBytes = ArchiveCreateOptions.MIN_ZIP_SPLIT_BYTES, // 64 KiB
                ),
            )
            assertTrue("Expected >= 3 split volumes, got ${createRes.createdVolumePaths}", createRes.createdVolumePaths.size >= 3)
            assertTrue(File(splitDir, "bundle.z01").isFile)
            assertTrue(File(splitDir, "bundle.zip").isFile)

            val listing = engine.listEntries(toPosix(splitZip), password = "SplitSecret99")
            assertTrue("Split ZIP must be detected as split", listing.isSplitArchive)
            assertTrue("Expected splitVolumeCount >= 3, got ${listing.splitVolumeCount}", listing.splitVolumeCount >= 3)
            assertTrue(listing.isEncrypted)

            val extractDir = File(tmpDir, "extracted")
            engine.extractArchive(
                archivePath = toPosix(splitZip),
                targetDirPath = toPosix(extractDir),
                password = "SplitSecret99",
            )
            assertArrayEquals(rawBytes, File(extractDir, "blob.bin").readBytes())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun sevenZTarBz2TarXzAndSingleStreamsRoundTripCleanly() {
        val tmpDir = Files.createTempDirectory("fts_multiformat_").toFile()
        try {
            val engine = ArchiveEngine()
            val srcDir = File(tmpDir, "project").apply { mkdirs() }
            val nested = File(srcDir, "中文目录").apply { mkdirs() }
            val docFile = File(nested, "说明.txt").apply { writeText("多格式归档测试 7z / tar.bz2 / tar.xz") }
            val binBytes = ByteArray(16 * 1024) { (it * 31).toByte() }
            File(srcDir, "sample.bin").writeBytes(binBytes)

            for (fmt in listOf(ArchiveFormat.SEVEN_Z, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ)) {
                val archiveFile = File(tmpDir, "out_${fmt.name}${fmt.defaultExtension}")
                val packRes = engine.createArchive(
                    sourcePaths = listOf(toPosix(srcDir)),
                    outputArchivePath = toPosix(archiveFile),
                    format = fmt,
                    options = ArchiveCreateOptions(compressionLevel = ArchiveCompressionLevel.FAST),
                )
                assertTrue("Pack should succeed for $fmt", archiveFile.isFile && archiveFile.length() > 0L)
                assertTrue(packRes.entryCount >= 3)

                val listed = engine.listEntries(toPosix(archiveFile))
                assertEquals(fmt, listed.format)
                assertTrue(listed.entries.any { it.normalizedPath.endsWith("说明.txt") })

                val outDir = File(tmpDir, "extract_${fmt.name}")
                engine.extractArchive(toPosix(archiveFile), toPosix(outDir))
                assertEquals(docFile.readText(), File(outDir, "project/中文目录/说明.txt").readText())
                assertArrayEquals(binBytes, File(outDir, "project/sample.bin").readBytes())
            }

            // Single .bz2 and .xz streams
            val singleText = "Single compressed stream payload!".repeat(200)
            val bz2File = File(tmpDir, "hello.txt.bz2")
            BZip2CompressorOutputStream(FileOutputStream(bz2File)).use { it.write(singleText.toByteArray()) }
            val bz2Out = File(tmpDir, "out_bz2")
            engine.extractArchive(toPosix(bz2File), toPosix(bz2Out))
            assertEquals(singleText, File(bz2Out, "hello.txt").readText())

            val xzFile = File(tmpDir, "hello.txt.xz")
            XZCompressorOutputStream(FileOutputStream(xzFile), 2).use { it.write(singleText.toByteArray()) }
            val xzOut = File(tmpDir, "out_xz")
            engine.extractArchive(toPosix(xzFile), toPosix(xzOut))
            assertEquals(singleText, File(xzOut, "hello.txt").readText())
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
