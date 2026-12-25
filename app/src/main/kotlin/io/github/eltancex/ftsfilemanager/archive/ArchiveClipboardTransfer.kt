package io.github.eltancex.ftsfilemanager.archive

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.ArchiveClipboardSource
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class ArchivePasteOutcome(
    val entryCount: Int,
    val outputPath: String,
)

/**
 * Pure, JVM-testable clipboard transfer helpers bridging archive virtual entries and
 * host directories or writable `.zip` archives.
 */
object ArchiveClipboardTransfer {

    /**
     * Extracts selected virtual entries from [source] directly into [targetDirPath],
     * stripping [ArchiveClipboardSource.stripBaseVirtualDir] so only the copied subtree lands
     * in the destination folder.
     */
    fun pasteArchiveToDirectory(
        source: ArchiveClipboardSource,
        targetDirPath: String,
        sourceOps: PosixOpsAdapter,
        targetOps: PosixOpsAdapter,
        engine: ArchiveEngine = ArchiveEngine(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
    ): ArchivePasteOutcome {
        require(source.selectedVirtualPaths.isNotEmpty()) { "剪贴板中没有可粘贴的归档条目" }
        val op = engine.extractArchive(
            archivePath = source.archivePath,
            targetDirPath = targetDirPath,
            selectedPrefixes = source.selectedVirtualPaths.toSet(),
            ops = sourceOps,
            cancelled = cancelled,
            password = source.password,
            stripBaseVirtualDir = source.stripBaseVirtualDir,
            targetOps = targetOps,
        )
        return ArchivePasteOutcome(
            entryCount = op.entryCount,
            outputPath = op.outputPath,
        )
    }

    /**
     * Adds normal host files/directories from clipboard into a writable target `.zip` archive
     * at [targetVirtualDir], automatically skipping the target archive itself to prevent recursion.
     */
    fun pasteFilesToZip(
        sourcePaths: List<String>,
        targetArchivePath: String,
        targetVirtualDir: String,
        sourceOps: PosixOpsAdapter,
        targetArchiveOps: PosixOpsAdapter,
        targetExistingPassword: String? = null,
        engine: ArchiveEngine = ArchiveEngine(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
    ): ArchivePasteOutcome {
        val normTarget = PathFormat.normalizePosixPath(targetArchivePath)
        val filtered = sourcePaths
            .map { PathFormat.normalizePosixPath(it) }
            .distinct()
            .filter { it != normTarget }
        require(filtered.isNotEmpty()) { "剪贴板中仅包含目标压缩包自身，无法添加到自身" }

        val op = engine.addEntriesToZip(
            archivePath = targetArchivePath,
            sourcePaths = filtered,
            targetVirtualDir = targetVirtualDir,
            archiveOps = targetArchiveOps,
            sourceOps = sourceOps,
            cancelled = cancelled,
            existingPassword = targetExistingPassword,
        )
        return ArchivePasteOutcome(
            entryCount = op.entryCount,
            outputPath = op.outputPath,
        )
    }

    /**
     * Copies selected virtual entries from any supported archive (ZIP/7z/TAR/RAR/etc.) into
     * a writable `.zip` archive via an isolated private staging directory that is always cleaned up.
     */
    fun pasteArchiveToZip(
        source: ArchiveClipboardSource,
        targetArchivePath: String,
        targetVirtualDir: String,
        sourceOps: PosixOpsAdapter,
        targetArchiveOps: PosixOpsAdapter,
        stagingRootDir: File,
        targetExistingPassword: String? = null,
        engine: ArchiveEngine = ArchiveEngine(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
    ): ArchivePasteOutcome {
        require(source.selectedVirtualPaths.isNotEmpty()) { "剪贴板中没有可粘贴的归档条目" }
        val normSource = PathFormat.normalizePosixPath(source.archivePath)
        val normTarget = PathFormat.normalizePosixPath(targetArchivePath)
        val cleanSourceDir = source.stripBaseVirtualDir.orEmpty().trim('/')
        val cleanTargetDir = targetVirtualDir.trim('/')
        require(!(normSource == normTarget && cleanSourceDir == cleanTargetDir)) {
            "不能将归档条目直接粘贴到同一压缩包的同一目录"
        }

        stagingRootDir.mkdirs()
        val stageDir = File(stagingRootDir, "fts_arc_clip_${System.nanoTime()}").apply { mkdirs() }
        val localOps = DefaultPosixOpsAdapter()
        return try {
            engine.extractArchive(
                archivePath = source.archivePath,
                targetDirPath = PathFormat.normalizePosixPath(stageDir.absolutePath),
                selectedPrefixes = source.selectedVirtualPaths.toSet(),
                ops = sourceOps,
                cancelled = cancelled,
                password = source.password,
                stripBaseVirtualDir = source.stripBaseVirtualDir,
                targetOps = localOps,
            )
            val stagedChildren = stageDir.listFiles()
                ?.map { PathFormat.normalizePosixPath(it.absolutePath) }
                .orEmpty()
            require(stagedChildren.isNotEmpty()) { "未能从源归档提取出可粘贴的内容" }

            val op = engine.addEntriesToZip(
                archivePath = targetArchivePath,
                sourcePaths = stagedChildren,
                targetVirtualDir = targetVirtualDir,
                archiveOps = targetArchiveOps,
                sourceOps = localOps,
                cancelled = cancelled,
                existingPassword = targetExistingPassword,
            )
            ArchivePasteOutcome(
                entryCount = op.entryCount,
                outputPath = op.outputPath,
            )
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }
}
