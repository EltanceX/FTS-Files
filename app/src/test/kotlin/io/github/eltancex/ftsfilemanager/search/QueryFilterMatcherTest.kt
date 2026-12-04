package io.github.eltancex.ftsfilemanager.search

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryFilterMatcherTest {
    private fun entry(
        name: String,
        kind: FsEntryKind = FsEntryKind.FILE,
        size: Long? = 1024L,
        typeLabel: String = "文件",
    ) = FsEntry(
        path = "/test/$name",
        name = name,
        kind = kind,
        sizeBytes = size,
        modifiedLabel = "2026-12-04 12:00",
        modifiedEpochMs = 1_700_000_000_000L,
        typeLabel = typeLabel,
        posixMode = if (kind == FsEntryKind.DIRECTORY) "drwxr-xr-x" else "-rw-r--r--",
        owner = "u0_a100:u0_a100",
        selinuxContext = "",
    )

    @Test
    fun supportsMultiTokenGlobRegexExtensionTypeAndSizePredicates() {
        val ktFile = entry("MainActivity.kt", size = 8 * 1024L, typeLabel = "Kotlin 源码")
        val bigApk = entry("release_v2.apk", size = 25L * 1024L * 1024L, typeLabel = "Android 安装包")
        val folder = entry("Downloads", kind = FsEntryKind.DIRECTORY, size = null, typeLabel = "文件夹")
        val link = entry("latest.so", kind = FsEntryKind.SYMLINK, size = 16L, typeLabel = "符号链接")

        // Glob wildcard
        val glob = CompiledQueryFilter.compile("*.kt")
        assertTrue(glob.matches(ktFile))
        assertFalse(glob.matches(bigApk))

        // Regex literal
        val rx = CompiledQueryFilter.compile("/^release_v\\d+\\.apk$/")
        assertTrue(rx.matches(bigApk))
        assertFalse(rx.matches(ktFile))

        // Extension + size combined AND predicate
        val extSize = CompiledQueryFilter.compile("ext:apk,zip >10m")
        assertTrue(extSize.matches(bigApk))
        assertFalse(extSize.matches(ktFile))

        // Type filter
        val onlyDirs = CompiledQueryFilter.compile("type:dir")
        assertTrue(onlyDirs.matches(folder))
        assertFalse(onlyDirs.matches(ktFile))

        val onlyLinks = CompiledQueryFilter.compile("type:link")
        assertTrue(onlyLinks.matches(link))
        assertFalse(onlyLinks.matches(ktFile))

        // Multi-token substring
        val multi = CompiledQueryFilter.compile("main kt")
        assertTrue(multi.matches(ktFile))
        assertFalse(multi.matches(bigApk))
    }
}
