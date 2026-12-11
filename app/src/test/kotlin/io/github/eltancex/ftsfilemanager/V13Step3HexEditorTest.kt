package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.devtools.HexChunkCache
import io.github.eltancex.ftsfilemanager.devtools.HexDataInspector
import io.github.eltancex.ftsfilemanager.devtools.HexEditSession
import io.github.eltancex.ftsfilemanager.devtools.HexEndianness
import io.github.eltancex.ftsfilemanager.devtools.HexFileSaver
import io.github.eltancex.ftsfilemanager.devtools.HexPatchRun
import io.github.eltancex.ftsfilemanager.devtools.HexPatternSearcher
import io.github.eltancex.ftsfilemanager.devtools.HexSearchMode
import io.github.eltancex.ftsfilemanager.devtools.HexVirtualScrollMath
import io.github.eltancex.ftsfilemanager.devtools.PagedFileReader
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class V13Step3HexEditorTest {

    @Test
    fun sessionSparseEditsNibblesUndoRedoAndCoalescingWorkCleanly() {
        val session = HexEditSession("/tmp/sample.bin", totalBytes = 1024L)
        val raw = ByteArray(16) { it.toByte() } // 00 01 02 ... 0F

        // Nibble edit on offset 2 (0x02 -> high 0xA -> 0xA2 -> low 0x5 -> 0xA5)
        val afterHi = session.writeNibble(2L, isHighNibble = true, nibble = 0xA, originalDiskByte = raw[2])
        assertEquals(0xA2.toByte(), afterHi)
        assertTrue(session.isDirty)
        assertEquals(1, session.dirtyCount)

        val afterLo = session.writeNibble(2L, isHighNibble = false, nibble = 0x5, originalDiskByte = raw[2])
        assertEquals(0xA5.toByte(), afterLo)
        assertEquals(1, session.dirtyCount)

        // Adjacent byte at offset 3 and distant byte at offset 500
        assertTrue(session.writeByte(3L, 0x7F.toByte(), originalDiskByte = raw[3]))
        assertTrue(session.writeByte(500L, 0xCC.toByte(), originalDiskByte = 0x00))
        assertEquals(3, session.dirtyCount)

        // Coalesce contiguous runs: [2..3] and [500]
        val runs = session.buildPatchRuns()
        assertEquals(2, runs.size)
        assertEquals(HexPatchRun(2L, byteArrayOf(0xA5.toByte(), 0x7F.toByte())), runs[0])
        assertEquals(HexPatchRun(500L, byteArrayOf(0xCC.toByte())), runs[1])

        // Overlay preserves original raw array and applies patches cleanly
        val overlaid = session.applyOverlay(0L, raw)
        assertEquals(0x02.toByte(), raw[2])
        assertEquals(0xA5.toByte(), overlaid[2])
        assertEquals(0x7F.toByte(), overlaid[3])

        // Dirty offset navigation wraps cleanly
        assertEquals(3L, session.nextDirtyOffset(2L))
        assertEquals(500L, session.nextDirtyOffset(3L))
        assertEquals(2L, session.nextDirtyOffset(500L))
        assertEquals(500L, session.previousDirtyOffset(2L))

        // Undo/Redo restores original disk state and clears dirty when back to disk byte
        assertEquals(500L, session.undo())
        assertFalse(session.isOffsetDirty(500L))
        assertEquals(2, session.dirtyCount)
        assertTrue(session.canRedo)

        assertEquals(500L, session.redo())
        assertTrue(session.isOffsetDirty(500L))
        assertEquals(3, session.dirtyCount)

        // Revert single byte
        assertTrue(session.revertOffset(3L))
        assertFalse(session.isOffsetDirty(3L))
        assertEquals(2, session.dirtyCount)

        // Writing original byte directly clears dirty state
        assertTrue(session.writeByte(2L, 0x02.toByte(), originalDiskByte = raw[2]))
        assertFalse(session.isOffsetDirty(2L))
        assertEquals(1, session.dirtyCount)
    }

    @Test
    fun dataInspectorDecodesLittleAndBigEndianAndUtf8Correctly() {
        // 0x01 0x02 0x03 0x04 + IEEE-754 float 1.0f in LE (00 00 80 3F)
        val data = byteArrayOf(
            0x01, 0x02, 0x03, 0x04,
            0x00, 0x00, 0x80.toByte(), 0x3F,
        )
        val le = HexDataInspector.inspect(data, offsetInSlice = 0, absoluteOffset = 0L, endianness = HexEndianness.LITTLE_ENDIAN)
        assertNotNull(le)
        requireNotNull(le)
        assertEquals("00000001", le.binaryBits)
        assertEquals("1", le.int8)
        assertEquals("1", le.uint8)
        assertEquals("513", le.int16) // 0x0201
        assertEquals("67305985", le.int32) // 0x04030201
        assertNotNull(le.int64)

        val be = HexDataInspector.inspect(data, offsetInSlice = 0, absoluteOffset = 0L, endianness = HexEndianness.BIG_ENDIAN)
        assertNotNull(be)
        requireNotNull(be)
        assertEquals("258", be.int16) // 0x0102
        assertEquals("16909060", be.int32) // 0x01020304

        // Float32 at offset 4 (1.0f LE)
        val flt = HexDataInspector.inspect(data, offsetInSlice = 4, absoluteOffset = 4L, endianness = HexEndianness.LITTLE_ENDIAN)
        assertEquals("1.00000", flt?.float32)
        assertNull("Only 4 bytes left so Int64 must be null", flt?.int64)

        // Multi-byte UTF-8 Chinese character "中" (E4 B8 AD)
        val zh = "中文OK".toByteArray(StandardCharsets.UTF_8)
        val zhInspected = HexDataInspector.inspect(zh, offsetInSlice = 0, absoluteOffset = 10L, endianness = HexEndianness.LITTLE_ENDIAN)
        assertEquals("'中' (3B)", zhInspected?.utf8Char)
    }

    @Test
    fun patternParserAndStreamingSearchAcrossChunkBoundaryAndDirtyOverlay() {
        assertArrayEquals(
            byteArrayOf(0x7F, 0x45, 0x4C, 0x46),
            HexPatternSearcher.parseHexPattern("7f 45:4C,0x46"),
        )
        assertArrayEquals(
            byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()),
            HexPatternSearcher.parseHexPattern("DEADBEEF"),
        )
        assertNull(HexPatternSearcher.parseHexPattern("7F 4")) // odd nibbles
        assertNull(HexPatternSearcher.parseHexPattern("ZZ 00")) // invalid hex

        val tmpDir = Files.createTempDirectory("fts_hex_search").toFile()
        try {
            val file = File(tmpDir, "boundary.bin")
            // 600 KiB file (> 2x 256 KiB chunk) with pattern placed straddling the 256 KiB boundary
            val totalSize = 600 * 1024
            val bytes = ByteArray(totalSize) { 0x11 }
            val crossOffset = 256 * 1024 - 2
            val magic = byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
            System.arraycopy(magic, 0, bytes, crossOffset, magic.size)
            val tailOffset = 520 * 1024 + 7
            val tag = "FTS-HEX-MARK".toByteArray(StandardCharsets.UTF_8)
            System.arraycopy(tag, 0, bytes, tailOffset, tag.size)
            file.writeBytes(bytes)

            val ops = DefaultPosixOpsAdapter()
            val path = file.absolutePath.replace('\\', '/').let { if (it.startsWith("/")) it else "/$it" }

            // 1. Forward search finds match straddling 256 KiB chunk boundary
            val m1 = HexPatternSearcher.searchNext(
                path = path,
                totalBytes = totalSize.toLong(),
                fromOffset = 0L,
                pattern = magic,
                ops = ops,
            )
            assertEquals(crossOffset.toLong(), m1?.offset)
            assertEquals(4, m1?.length)

            // 2. Forward UTF-8 search finds tail marker
            val utf8Pattern = HexPatternSearcher.parseSearchQuery("FTS-HEX-MARK", HexSearchMode.UTF8_TEXT)!!
            val m2 = HexPatternSearcher.searchNext(
                path = path,
                totalBytes = totalSize.toLong(),
                fromOffset = 0L,
                pattern = utf8Pattern,
                ops = ops,
            )
            assertEquals(tailOffset.toLong(), m2?.offset)

            // 3. Backward search from end finds boundary match accurately
            val mPrev = HexPatternSearcher.searchPrevious(
                path = path,
                totalBytes = totalSize.toLong(),
                beforeOffset = totalSize.toLong(),
                pattern = magic,
                ops = ops,
            )
            assertEquals(crossOffset.toLong(), mPrev?.offset)

            // 4. Unpersisted dirty patches are visible to search immediately
            val session = HexEditSession(path, totalSize.toLong())
            val dirtyTarget = 300_000L
            val dirtyMagic = byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte())
            dirtyMagic.forEachIndexed { idx, b ->
                session.writeByte(dirtyTarget + idx, b, originalDiskByte = 0x11)
            }
            val dirtyMatch = HexPatternSearcher.searchNext(
                path = path,
                totalBytes = totalSize.toLong(),
                fromOffset = 0L,
                pattern = dirtyMagic,
                dirtyPatches = session.dirtyPatchesSnapshot(),
                ops = ops,
            )
            assertEquals(dirtyTarget, dirtyMatch?.offset)

            // 5. Non-seekable stream fallback also finds backward matches
            val nonSeekOps = object : PosixOpsAdapter by ops {
                override fun openInputStream(path: String): InputStream = ByteArrayInputStream(bytes)
            }
            val mPrevFallback = HexPatternSearcher.searchPrevious(
                path = path,
                totalBytes = totalSize.toLong(),
                beforeOffset = totalSize.toLong(),
                pattern = magic,
                ops = nonSeekOps,
            )
            assertEquals(crossOffset.toLong(), mPrevFallback?.offset)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun inPlaceSaverPatchesLargeFileWithoutResizingAndRejectsReadOnly() {
        val tmpDir = Files.createTempDirectory("fts_hex_save").toFile()
        try {
            val file = File(tmpDir, "firmware.img")
            val size = 6L * 1024L * 1024L // 6 MiB
            RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(size)
                raf.seek(0L)
                raf.write(byteArrayOf(0x00, 0x01, 0x02, 0x03))
                raf.seek(size - 8L)
                raf.write("ENDMARK!".toByteArray(StandardCharsets.US_ASCII))
            }

            val ops = DefaultPosixOpsAdapter()
            val path = file.absolutePath.replace('\\', '/').let { if (it.startsWith("/")) it else "/$it" }

            val session = HexEditSession(path, size)
            session.writeByte(0L, 0x7F.toByte(), 0x00)
            session.writeByte(1L, 0x45.toByte(), 0x01)
            session.writeByte(size - 1L, '!'.code.toByte().inc(), '!'.code.toByte()) // '!' -> '"'

            // Read-only mount must be rejected without touching disk
            val roRes = HexFileSaver.saveInPlace(session, isReadOnlyMount = true, ops = ops)
            assertTrue(roRes.isFailure)

            // Writable save commits sparse patches in place
            val okRes = HexFileSaver.saveInPlace(session, isReadOnlyMount = false, ops = ops)
            assertTrue("Save failed: ${okRes.exceptionOrNull()}", okRes.isSuccess)
            val stats = okRes.getOrThrow()
            assertEquals(3, stats.patchedBytes)
            assertEquals(2, stats.patchRuns)
            assertEquals(size, stats.fileSizeBytes)
            assertEquals("File length must remain unchanged", size, file.length())

            // Verify patched bytes and untouched neighboring bytes
            val headSlice = PagedFileReader.readWindow(path, 0L, 256, ops)
            assertEquals(0x7F.toByte(), headSlice.bytes[0])
            assertEquals(0x45.toByte(), headSlice.bytes[1])
            assertEquals(0x02.toByte(), headSlice.bytes[2])

            val tailSlice = PagedFileReader.readWindow(path, size - 8L, 256, ops)
            assertEquals("ENDMARK\"", String(tailSlice.bytes, 0, 8, StandardCharsets.US_ASCII))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun builtInRouterHonorsHexEditorDefaultRuleAcrossOrdinaryAndRoot() {
        val settings = AppSettings(
            defaultOpenRules = mapOf(
                "bin" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.HEX_EDITOR),
            ),
        )
        val entry = FsEntry(
            path = "/storage/emulated/0/boot.bin",
            name = "boot.bin",
            kind = FsEntryKind.FILE,
            sizeBytes = 64L * 1024L * 1024L,
            modifiedEpochMs = 0L,
            modifiedLabel = "2026-01-01 00:00",
            typeLabel = "BIN 文件",
            posixMode = "-rw-r--r--",
            owner = "u0_a1:u0_a1",
            selinuxContext = "u:object_r:fuse:s0",
        )
        val ordinaryDecision = BuiltInFileRouter.resolveDefaultOpen(entry, AccessBackend.ORDINARY, settings)
        assertEquals(FileOpenAction.HEX_EDITOR, ordinaryDecision.action)
        assertEquals("bin", ordinaryDecision.matchedRuleKey)

        val rootDecision = BuiltInFileRouter.resolveDefaultOpen(entry, AccessBackend.ROOT, settings)
        assertEquals(FileOpenAction.HEX_EDITOR, rootDecision.action)
    }

    @Test
    fun defaultInterfaceFallbackPatchesViaTemporaryFile() {
        val tmpDir = Files.createTempDirectory("fts_hex_fallback").toFile()
        try {
            val file = File(tmpDir, "remote_sim.bin")
            file.writeBytes(byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50))
            val fallbackOnlyOps = object : PosixOpsAdapter by DefaultPosixOpsAdapter() {
                override fun openInputStream(path: String): InputStream = file.inputStream()
                override fun openOutputStream(path: String): OutputStream = file.outputStream()
                override fun writeInPlacePatches(path: String, runs: List<Pair<Long, ByteArray>>) {
                    // Explicitly exercise the PosixOpsAdapter interface default implementation
                    super.writeInPlacePatches(path, runs)
                }
            }
            val session = HexEditSession(file.absolutePath, 5L)
            session.writeByte(1L, 0xAA.toByte(), 0x20)
            session.writeByte(3L, 0xBB.toByte(), 0x40)

            val saved = HexFileSaver.saveInPlace(session, isReadOnlyMount = false, ops = fallbackOnlyOps)
            assertTrue(saved.isSuccess)
            assertArrayEquals(byteArrayOf(0x10, 0xAA.toByte(), 0x30, 0xBB.toByte(), 0x50), file.readBytes())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun chunkCacheReadsAcrossChunkBoundariesWithDirtyOverlayAndBoundedLruEviction() {
        val cache = HexChunkCache(chunkSizeBytes = 64, maxChunks = 3)
        val chunk0 = ByteArray(64) { i -> i.toByte() }
        val chunk1 = ByteArray(64) { i -> (64 + i).toByte() }
        val chunk2 = ByteArray(64) { i -> (128 + i).toByte() }
        val chunk3 = ByteArray(64) { i -> (192 + i).toByte() }
        cache.putChunk(0L, chunk0)
        cache.putChunk(1L, chunk1)

        val session = HexEditSession("/tmp/demo.bin", 256L)
        session.writeByte(63L, 0xAA.toByte(), originalDiskByte = 63)
        session.writeByte(65L, 0xBB.toByte(), originalDiskByte = 65)

        // Read 8 bytes crossing boundary 64 (offsets 61..68)
        val slice = cache.readEffectiveBytes(startOffset = 61L, maxLength = 8, totalBytes = 256L, session = session)
        assertArrayEquals(
            byteArrayOf(61, 62, 0xAA.toByte(), 64, 0xBB.toByte(), 66, 67, 68),
            slice,
        )

        // Touch chunk 0 to keep it MRU, then insert chunks 2 and 3 so LRU evicts chunk 1
        assertEquals(61.toByte(), cache.readDiskByte(61L))
        cache.putChunk(2L, chunk2)
        cache.putChunk(3L, chunk3)
        assertEquals(3, cache.cachedChunkCount())
        assertTrue(cache.hasChunk(0L))
        assertFalse("LRU should evict least-recently-used chunk 1", cache.hasChunk(1L))
        assertTrue(cache.hasChunk(2L))
        assertTrue(cache.hasChunk(3L))
    }

    @Test
    fun virtualScrollMathHandlesMultiGigabyteFilesWithoutPrecisionLoss() {
        val fiveGiB = 5L * 1024L * 1024L * 1024L
        val totalRows = HexVirtualScrollMath.totalRows(fiveGiB, 16)
        assertEquals(fiveGiB / 16L, totalRows)

        val rowH = 65.0
        val viewportH = 1040.0
        val maxScrollY = HexVirtualScrollMath.maxScrollYPx(totalRows, rowH, viewportH)
        assertTrue(maxScrollY > 2.0e10)

        // Jump near 4.5 GiB and verify exact row-top viewport coordinates stay in [-rowH, viewportH]
        val deepRow = (4_500_000_000L / 16L)
        val scrollY = deepRow.toDouble() * rowH + 17.5
        val range = HexVirtualScrollMath.visibleRowRange(scrollY, viewportH, rowH, totalRows)
        assertEquals(deepRow, range.first)
        assertEquals(deepRow + 16L, range.last)
        assertEquals(-17.5f, HexVirtualScrollMath.rowTopInViewportPx(deepRow, rowH, scrollY), 0.01f)
        assertEquals(47.5f, HexVirtualScrollMath.rowTopInViewportPx(deepRow + 1L, rowH, scrollY), 0.01f)
        assertEquals(1.0f, HexVirtualScrollMath.scrollFraction(maxScrollY, maxScrollY), 0.0001f)
    }
}
