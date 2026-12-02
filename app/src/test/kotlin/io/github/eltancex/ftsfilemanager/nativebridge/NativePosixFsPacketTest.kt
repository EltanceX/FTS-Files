package io.github.eltancex.ftsfilemanager.nativebridge

import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NativePosixFsPacketTest {
    @Test
    fun formatPosixModeFormatsRegularDirectorySymlinkAndSpecialBits() {
        assertEquals("drwxr-xr-x", NativePosixFs.formatPosixMode(0x41ED, FsEntryKind.DIRECTORY))
        assertEquals("-rw-r--r--", NativePosixFs.formatPosixMode(0x81A4, FsEntryKind.FILE))
        assertEquals("lrwxrwxrwx", NativePosixFs.formatPosixMode(0xA1FF, FsEntryKind.SYMLINK))
        assertEquals("-rwsrwsrwt", NativePosixFs.formatPosixMode(0x8FFF, FsEntryKind.FILE))
        assertEquals("-rwsr-sr-t", NativePosixFs.formatPosixMode(0x8FED, FsEntryKind.FILE))
    }

    @Test
    fun formatAndroidUidResolvesWellKnownIdsAndAppUids() {
        assertEquals("root", NativePosixFs.formatAndroidUid(0))
        assertEquals("system", NativePosixFs.formatAndroidUid(1000))
        assertEquals("shell", NativePosixFs.formatAndroidUid(2000))
        assertEquals("u0_a393", NativePosixFs.formatAndroidUid(10393))
        assertEquals("u10_a12", NativePosixFs.formatAndroidUid(1_010_012))
    }

    @Test
    fun decodeFts1PacketParsesDirectoryFileAndSymlink() {
        val baos = ByteArrayOutputStream()
        fun writeLe(block: (ByteBuffer) -> Unit, size: Int) {
            val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            block(buf)
            baos.write(buf.array())
        }

        // Header: magic='FTS1', errno=0, count=2
        writeLe({
            it.putInt(0x31535446)
            it.putInt(0)
            it.putInt(2)
        }, 12)

        // Entry 1: file "notes.md", size=128
        val name1 = "notes.md".toByteArray(Charsets.UTF_8)
        writeLe({
            it.put(1) // FILE
            it.putInt(0x81A4)
            it.putInt(10393)
            it.putInt(1077)
            it.putLong(128L)
            it.putLong(1_796_140_000_000L)
            it.putLong(1L)
            it.putLong(42L)
            it.putInt(1)
            it.putShort(name1.size.toShort())
        }, 51)
        baos.write(name1)
        writeLe({ it.putShort(0) }, 2)

        // Entry 2: symlink "latest" -> "/data/local/tmp"
        val name2 = "latest".toByteArray(Charsets.UTF_8)
        val link2 = "/data/local/tmp".toByteArray(Charsets.UTF_8)
        writeLe({
            it.put(2) // SYMLINK
            it.putInt(0xA1FF)
            it.putInt(0)
            it.putInt(0)
            it.putLong(link2.size.toLong())
            it.putLong(1_796_140_000_000L)
            it.putLong(1L)
            it.putLong(43L)
            it.putInt(1)
            it.putShort(name2.size.toShort())
        }, 51)
        baos.write(name2)
        writeLe({ it.putShort(link2.size.toShort()) }, 2)
        baos.write(link2)

        val decoded = NativePosixFs.decodeFts1Packet("/storage/emulated/0", baos.toByteArray(), isReadOnlyMount = false)
        assertEquals(0, decoded.errnoCode)
        assertEquals(2, decoded.entries.size)

        val first = decoded.entries[0]
        assertEquals("/storage/emulated/0/notes.md", first.path)
        assertEquals(FsEntryKind.FILE, first.kind)
        assertEquals(128L, first.sizeBytes)
        assertEquals("-rw-r--r--", first.posixMode)
        assertEquals("u0_a393:ext_data", first.owner)
        assertNull(first.symlinkTarget)

        val second = decoded.entries[1]
        assertEquals("/storage/emulated/0/latest", second.path)
        assertEquals(FsEntryKind.SYMLINK, second.kind)
        assertEquals("/data/local/tmp", second.symlinkTarget)
        assertEquals("root:root", second.owner)
    }
}
