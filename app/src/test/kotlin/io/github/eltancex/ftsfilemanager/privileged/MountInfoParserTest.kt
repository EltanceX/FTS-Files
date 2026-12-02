package io.github.eltancex.ftsfilemanager.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MountInfoParserTest {
    @Test
    fun parseMountInfoFiltersVirtualMountsDeduplicatesAndOrdersByPriority() {
        val sample = """
            22 1 0:20 / /proc rw,nosuid,nodev,noexec,relatime - proc proc rw
            23 1 0:21 / /sys rw,nosuid,nodev,noexec,relatime - sysfs sysfs rw
            24 1 253:0 / / ro,relatime shared:1 - erofs /dev/block/dm-0 ro,seclabel
            25 24 253:4 / /vendor ro,relatime shared:2 - erofs /dev/block/dm-4 ro,seclabel
            26 24 253:1 / /system ro,relatime shared:3 - erofs /dev/block/dm-1 ro,seclabel
            27 24 254:55 / /data rw,nosuid,nodev,noatime shared:4 - f2fs /dev/block/dm-55 rw,lazytime
            28 24 253:9 / /apex/com.android.art ro,relatime - ext4 /dev/block/loop1 ro
            29 27 0:45 / /mnt/custom\040drive rw,relatime - fuse /dev/fuse rw
            30 24 253:1 / /system rw,relatime shared:5 - overlay overlay rw,lowerdir=/system
        """.trimIndent()

        val mounts = MountInfoParser.parseMountInfo(sample)

        // Filtered out virtual mounts & /apex/*
        assertFalse(mounts.any { it.mountPoint == "/proc" })
        assertFalse(mounts.any { it.mountPoint == "/sys" })
        assertFalse(mounts.any { it.mountPoint.startsWith("/apex/") })

        // Priority ordering: "/" -> "/data" -> "/system" -> "/vendor" -> "/mnt/custom drive"
        assertEquals(listOf("/", "/data", "/system", "/vendor", "/mnt/custom drive"), mounts.map { it.mountPoint })

        // Top-most duplicate mount wins for /system (overlay rw overrides earlier erofs ro)
        val system = mounts.first { it.mountPoint == "/system" }
        assertEquals("overlay", system.fsType)
        assertFalse(system.isReadOnly)

        val root = mounts.first { it.mountPoint == "/" }
        assertTrue(root.isReadOnly)

        val data = mounts.first { it.mountPoint == "/data" }
        assertFalse(data.isReadOnly)
        assertEquals("f2fs", data.fsType)
    }

    @Test
    fun parseAndFormatOctalModeHandlesStandardAndSpecialBits() {
        assertEquals(0b110_100_100, MountInfoParser.parseOctalMode("644"))
        assertEquals(0b110_100_100, MountInfoParser.parseOctalMode("0644"))
        assertEquals(0b111_101_101, MountInfoParser.parseOctalMode("0755"))
        assertEquals(0x9ED, MountInfoParser.parseOctalMode("4755")) // SUID + 0755
        assertEquals(0x5E8, MountInfoParser.parseOctalMode("2750")) // SGID + 0750
        assertEquals(0x3FF, MountInfoParser.parseOctalMode("1777")) // Sticky + 0777
        assertEquals(0xFFF, MountInfoParser.parseOctalMode("7777"))
        assertEquals(0, MountInfoParser.parseOctalMode("0000"))

        assertEquals("0644", MountInfoParser.formatOctalMode(0b110_100_100))
        assertEquals("4755", MountInfoParser.formatOctalMode(0x9ED))
        assertEquals("1777", MountInfoParser.formatOctalMode(0x3FF))

        // Invalid inputs
        assertNull(MountInfoParser.parseOctalMode(""))
        assertNull(MountInfoParser.parseOctalMode("0899"))
        assertNull(MountInfoParser.parseOctalMode("12345"))
        assertNull(MountInfoParser.parseOctalMode("rwxr-xr-x"))
    }

    @Test
    fun parsePosixStringToModeBitsRoundTripsAllBits() {
        assertEquals(0b110_100_100, MountInfoParser.parsePosixStringToModeBits("-rw-r--r--"))
        assertEquals(0b111_101_101, MountInfoParser.parsePosixStringToModeBits("drwxr-xr-x"))
        assertEquals(0x9ED, MountInfoParser.parsePosixStringToModeBits("-rwsr-xr-x")) // 4755
        assertEquals(0x9A0, MountInfoParser.parsePosixStringToModeBits("-rwSr-----")) // 4640
        assertEquals(0x5E8, MountInfoParser.parsePosixStringToModeBits("drwxr-s---")) // 2750
        assertEquals(0x5A0, MountInfoParser.parsePosixStringToModeBits("drw-r-S---")) // 2640
        assertEquals(0x3FF, MountInfoParser.parsePosixStringToModeBits("drwxrwxrwt")) // 1777
        assertEquals(0x3FE, MountInfoParser.parsePosixStringToModeBits("drwxrwxrwT")) // 1776
    }
}
