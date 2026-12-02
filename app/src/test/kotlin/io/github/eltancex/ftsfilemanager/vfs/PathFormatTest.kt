package io.github.eltancex.ftsfilemanager.vfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PathFormatTest {
    @Test
    fun normalizePosixPathCollapsesSlashesAndTrailingSeparator() {
        assertEquals("/", PathFormat.normalizePosixPath(""))
        assertEquals("/", PathFormat.normalizePosixPath("///"))
        assertEquals("/storage/emulated/0", PathFormat.normalizePosixPath("/storage//emulated/0/"))
        assertEquals("/data/local", PathFormat.normalizePosixPath("data/local/"))
    }

    @Test
    fun parentAndChildPathsHandleRootCorrectly() {
        assertEquals("/", PathFormat.parentPath("/"))
        assertEquals("/", PathFormat.parentPath("/data"))
        assertEquals("/data", PathFormat.parentPath("/data/local"))
        assertEquals("/test", PathFormat.childPath("/", "test"))
        assertEquals("/data/local/tmp", PathFormat.childPath("/data/local", "tmp"))
    }

    @Test
    fun breadcrumbSegmentsBuildPrefixChain() {
        assertEquals(
            listOf(
                "/" to "/",
                "data" to "/data",
                "local" to "/data/local",
                "tmp" to "/data/local/tmp",
            ),
            PathFormat.breadcrumbSegments("/data/local/tmp/"),
        )
    }

    @Test
    fun formatBytesFormatsBinaryUnits() {
        assertEquals("—", PathFormat.formatBytes(null))
        assertEquals("512 B", PathFormat.formatBytes(512L))
        assertEquals("1.5 KiB", PathFormat.formatBytes(1536L))
        assertEquals("2.0 MiB", PathFormat.formatBytes(2L * 1024L * 1024L))
    }

    @Test
    fun naturalCompareOrdersNumericSuffixesNaturally() {
        assertTrue(PathFormat.naturalCompare("snapshot-2.json", "snapshot-10.json") < 0)
        assertTrue(PathFormat.naturalCompare("Alpha", "beta") < 0)
    }
}
