package io.github.eltancex.ftsfilemanager.vfs

import org.junit.Assert.assertEquals
import org.junit.Test

class PathFormatTest {
    @Test
    fun normalizePosixPathCollapsesSlashesAndTrailingSeparator() {
        assertEquals("/", PathFormat.normalizePosixPath(""))
        assertEquals("/", PathFormat.normalizePosixPath("///"))
        assertEquals("/storage/emulated/0", PathFormat.normalizePosixPath("/storage//emulated/0/"))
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
}
