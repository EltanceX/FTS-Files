package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.ui.explorer.shouldStreamRemoteExternally
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

class V15Step2SmbShareEnumAndStreamingTest {

    @Test
    fun smbProfileWithBlankShareUsesServerRootAndCleanDisplayName() {
        val profile = RemoteProfile(
            id = "nas-1",
            name = "",
            protocol = RemoteProtocol.SMB,
            host = "192.168.66.110",
            shareName = "",
        )
        assertEquals("192.168.66.110", profile.displayName)
        assertEquals("smb://nas-1", profile.rootPath)

        val parsedRoot = ParsedRemotePath.parse(profile.rootPath) as ParsedRemotePath.Smb
        assertTrue(parsedRoot.isServerRoot)
        assertEquals("", parsedRoot.shareName)
        assertEquals("smb://nas-1/Movies", parsedRoot.childVirtualPath("Movies"))
    }

    @Test
    fun dceRpcBindAndNetrShareEnumStubEncodeAndDecodeLevel1Shares() {
        val bindPdu = SmbShareEnumerator.buildBindPdu(callId = 1)
        assertEquals(72, bindPdu.size)
        assertEquals(5, bindPdu[0].toInt())
        assertEquals(11, bindPdu[2].toInt()) // BIND

        // Valid BindAck with secondary address "\PIPE\srvsvc\0" (13 bytes) and acceptance result=0
        val ack = ByteArrayOutputStream().apply {
            write(byteArrayOf(5, 0, 12, 3, 0x10, 0, 0, 0))
            // frag_len placeholder (offset 8..9), auth_len=0, call_id=1
            write(byteArrayOf(68, 0, 0, 0, 1, 0, 0, 0))
            // max_xmit, max_recv, assoc_group
            write(byteArrayOf(0xB8.toByte(), 0x10, 0xB8.toByte(), 0x10, 1, 0, 0, 0))
            val sec = "\\PIPE\\srvsvc\u0000".toByteArray(StandardCharsets.US_ASCII)
            write(sec.size and 0xFF)
            write((sec.size ushr 8) and 0xFF)
            write(sec)
            while (size() % 4 != 0) write(0)
            // n_results=1 + 3 pad, result=0 (accept), reason=0, transfer syntax (20 bytes)
            write(byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0))
            write(ByteArray(20))
        }.toByteArray()
        SmbShareEnumerator.parseBindAck(ack)

        val reqPdu = SmbShareEnumerator.buildNetrShareEnumRequestPdu("192.168.66.110", callId = 2)
        assertEquals(0, reqPdu[2].toInt()) // REQUEST
        assertEquals(15, reqPdu[22].toInt()) // Opnum 15 = NetrShareEnum

        // Construct realistic NDR Level 1 response stub containing 5 shares
        val stub = buildSampleLevel1Stub(
            listOf(
                Triple("Shared", SmbShareEnumerator.STYPE_DISKTREE, "Public Folder"),
                Triple("影视库", SmbShareEnumerator.STYPE_DISKTREE, "4K 电影"),
                Triple("C$", SmbShareEnumerator.STYPE_DISKTREE or SmbShareEnumerator.STYPE_SPECIAL_MASK, "Default share"),
                Triple("IPC$", SmbShareEnumerator.STYPE_IPC or SmbShareEnumerator.STYPE_SPECIAL_MASK, "Remote IPC"),
                Triple("LaserJet", SmbShareEnumerator.STYPE_PRINTQ, "Printer"),
            ),
        )
        val allShares = SmbShareEnumerator.parseNetrShareEnumLevel1Response(stub)
        assertEquals(5, allShares.size)
        assertEquals("影视库", allShares[1].name)
        assertEquals("4K 电影", allShares[1].remark)

        val visible = SmbShareEnumerator.filterVisibleDiskShares(allShares, includeSpecial = false)
        assertEquals(listOf("Shared", "影视库"), visible.map { it.name })

        val withSpecial = SmbShareEnumerator.filterVisibleDiskShares(allShares, includeSpecial = true)
        assertEquals(listOf("Shared", "影视库", "C$"), withSpecial.map { it.name })
    }

    @Test(expected = IOException::class)
    fun parseBindAckRejectsBindNak() {
        val nak = ByteArray(32)
        nak[0] = 5
        nak[2] = 13 // BIND_NAK
        SmbShareEnumerator.parseBindAck(nak)
    }

    @Test
    fun bufferedRandomAccessReaderCachesBlocksHandlesRandomSeekAndEvictsLru() {
        val totalSize = 1024 * 10 + 137 // ~10.1 KiB
        val backing = ByteArray(totalSize) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        var sourceReadCalls = 0
        var sourceClosed = false

        val fakeSource = object : RemoteRandomAccessSource {
            override val sizeBytes: Long = backing.size.toLong()
            override fun readAt(fileOffset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                sourceReadCalls++
                if (fileOffset >= backing.size) return -1
                val avail = minOf(length, backing.size - fileOffset.toInt())
                System.arraycopy(backing, fileOffset.toInt(), buffer, bufferOffset, avail)
                return avail
            }

            override fun close() {
                sourceClosed = true
            }
        }

        // Small 1024-byte blocks with max 2 cached blocks to exercise LRU eviction deterministically
        val reader = BufferedRemoteRandomAccessReader(fakeSource, blockSize = 1024, maxCachedBlocks = 2)
        try {
            // 1. Read header (block 0)
            val head = ByteArray(64)
            assertEquals(64, reader.readAt(0, head, 0, 64))
            assertArrayEquals(backing.copyOfRange(0, 64), head)
            assertEquals(1, sourceReadCalls)

            // 2. Repeated read inside block 0 hits cache (0 extra source reads!)
            val head2 = ByteArray(128)
            assertEquals(128, reader.readAt(100, head2, 0, 128))
            assertArrayEquals(backing.copyOfRange(100, 228), head2)
            assertEquals(1, sourceReadCalls)

            // 3. Trailer seek (MP4 moov at end, block 10)
            val tailOff = (totalSize - 100).toLong()
            val tail = ByteArray(150) // intentionally asks past EOF -> clamped to 100
            assertEquals(100, reader.readAt(tailOff, tail, 0, 150))
            assertArrayEquals(backing.copyOfRange(totalSize - 100, totalSize), tail.copyOf(100))
            assertEquals(2, sourceReadCalls)

            // 4. Cross-block read spanning block 4 and block 5 (evicts block 0 & 10)
            val crossOff = 4 * 1024L + 900L
            val cross = ByteArray(300)
            assertEquals(300, reader.readAt(crossOff, cross, 0, 300))
            assertArrayEquals(backing.copyOfRange(crossOff.toInt(), crossOff.toInt() + 300), cross)
            assertEquals(4, sourceReadCalls)

            // 5. EOF read returns 0
            assertEquals(0, reader.readAt(totalSize.toLong(), ByteArray(16), 0, 16))
        } finally {
            reader.close()
        }
        assertTrue(sourceClosed)
    }

    @Test
    fun shouldStreamRemoteExternallyRoutesMediaPdfAndLargeRemoteFiles() {
        fun entry(path: String, name: String, size: Long?, kind: FsEntryKind = FsEntryKind.FILE) = FsEntry(
            path = path,
            name = name,
            kind = kind,
            sizeBytes = size,
            modifiedLabel = "—",
            modifiedEpochMs = 0L,
            typeLabel = "",
            posixMode = "-rw-r--r--",
            owner = "SMB",
            selinuxContext = "",
        )

        assertTrue(shouldStreamRemoteExternally(entry("smb://p1/Shared/movie.mp4", "movie.mp4", 4L * 1024 * 1024 * 1024)))
        assertTrue(shouldStreamRemoteExternally(entry("smb://p1/Shared/clip.mkv", "clip.mkv", 2L * 1024 * 1024)))
        assertTrue(shouldStreamRemoteExternally(entry("sftp://s1/music/track.flac", "track.flac", 40L * 1024 * 1024)))
        assertTrue(shouldStreamRemoteExternally(entry("smb://p1/Shared/book.pdf", "book.pdf", 8L * 1024 * 1024)))
        assertTrue(shouldStreamRemoteExternally(entry("smb://p1/Shared/big.bin", "big.bin", 32L * 1024 * 1024)))

        assertFalse(shouldStreamRemoteExternally(entry("smb://p1/Shared/notes.txt", "notes.txt", 4096)))
        assertFalse(shouldStreamRemoteExternally(entry("ftp://f1/movie.mp4", "movie.mp4", 500L * 1024 * 1024)))
        assertFalse(shouldStreamRemoteExternally(entry("/storage/emulated/0/movie.mp4", "movie.mp4", 500L * 1024 * 1024)))
        assertFalse(shouldStreamRemoteExternally(entry("smb://p1/Shared/sub", "sub", null, FsEntryKind.DIRECTORY)))
    }

    private fun buildSampleLevel1Stub(items: List<Triple<String, Int, String>>): ByteArray {
        val out = ByteArrayOutputStream(256)
        fun u32(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        fun pad4() {
            while (out.size() % 4 != 0) out.write(0)
        }
        fun utf16Ndr(s: String) {
            pad4()
            val withNull = "$s\u0000"
            u32(withNull.length)
            u32(0)
            u32(withNull.length)
            out.write(withNull.toByteArray(StandardCharsets.UTF_16LE))
        }

        u32(1) // Level
        u32(1) // SwitchIs
        u32(0x00020000) // Container ptr
        u32(items.size) // EntriesRead
        u32(0x00020004) // Buffer ptr
        u32(items.size) // Conformant array maxCount
        var refId = 0x00020008
        items.forEach { (_, typeFlags, _) ->
            u32(refId); refId += 4 // netname ptr
            u32(typeFlags)
            u32(refId); refId += 4 // remark ptr
        }
        items.forEach { (name, _, remark) ->
            utf16Ndr(name)
            utf16Ndr(remark)
        }
        pad4()
        u32(items.size) // TotalEntries
        u32(0) // ResumeHandle
        u32(0) // Win32Status = ERROR_SUCCESS
        return out.toByteArray()
    }
}
