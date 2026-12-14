package io.github.eltancex.ftsfilemanager.jobs

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend

enum class FileJobKind(val verb: String) {
    COPY("正在复制"),
    MOVE("正在移动"),
    DELETE("正在删除"),
    CREATE_DIR("正在新建文件夹"),
    CREATE_FILE("正在新建文件"),
    RENAME("正在重命名"),
    BATCH_RENAME("正在批量重命名"),
}

enum class FileJobStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    WAITING_CONFLICT,
    COMPLETED,
    CANCELLED,
    FAILED,
}

enum class ConflictAction(val label: String) {
    REPLACE("替换目标文件"),
    SKIP("跳过此项目"),
    KEEP_BOTH("保留两者（自动编号）"),
}

data class ConflictDecision(
    val action: ConflictAction,
    val applyToAll: Boolean,
)

data class ConflictPrompt(
    val jobId: String,
    val sourcePath: String,
    val targetPath: String,
    val sourceSizeBytes: Long?,
    val targetSizeBytes: Long?,
    val sourceIsDirectory: Boolean,
    val targetIsDirectory: Boolean,
)

data class FileJobSnapshot(
    val id: String,
    val kind: FileJobKind,
    val title: String,
    val targetDirPath: String?,
    val status: FileJobStatus,
    val currentItemName: String = "",
    val completedItems: Int = 0,
    val totalItems: Int = 0,
    val completedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val failedItems: List<String> = emptyList(),
    val errorSummary: String? = null,
    val createdPaths: List<String> = emptyList(),
    val undoableOp: UndoableFileOp? = null,
) {
    val isActive: Boolean
        get() = status == FileJobStatus.QUEUED ||
            status == FileJobStatus.RUNNING ||
            status == FileJobStatus.PAUSED ||
            status == FileJobStatus.WAITING_CONFLICT

    val progressFraction: Float
        get() = when {
            status == FileJobStatus.COMPLETED -> 1f
            totalBytes > 0L -> (completedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            totalItems > 0 -> (completedItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

sealed interface FileJobRequest {
    val targetDirPath: String?
    val sourceBackend: AccessBackend
    val targetBackend: AccessBackend

    data class Copy(
        val sourcePaths: List<String>,
        override val targetDirPath: String,
        override val sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        override val targetBackend: AccessBackend = AccessBackend.ORDINARY,
    ) : FileJobRequest

    data class Move(
        val sourcePaths: List<String>,
        override val targetDirPath: String,
        override val sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        override val targetBackend: AccessBackend = AccessBackend.ORDINARY,
    ) : FileJobRequest

    data class Delete(
        val targetPaths: List<String>,
        override val targetDirPath: String?,
        override val sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        override val targetBackend: AccessBackend = sourceBackend,
    ) : FileJobRequest

    data class CreateDirectory(
        override val targetDirPath: String,
        val name: String,
        override val sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        override val targetBackend: AccessBackend = sourceBackend,
    ) : FileJobRequest

    data class CreateFile(
        override val targetDirPath: String,
        val name: String,
        override val sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        override val targetBackend: AccessBackend = sourceBackend,
    ) : FileJobRequest

    data class Rename(
        val sourcePath: String,
        val newName: String,
        override val targetDirPath: String,
        override val sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        override val targetBackend: AccessBackend = sourceBackend,
    ) : FileJobRequest

    data class BatchRename(
        val pairs: List<Pair<String, String>>,
        override val targetDirPath: String,
        override val sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        override val targetBackend: AccessBackend = sourceBackend,
    ) : FileJobRequest
}

data class JobManagerUiState(
    val jobs: List<FileJobSnapshot> = emptyList(),
    val activeConflict: ConflictPrompt? = null,
    val isPanelExpanded: Boolean = true,
) {
    val activeJobs: List<FileJobSnapshot> get() = jobs.filter { it.isActive }
    val hasActiveJobs: Boolean get() = activeJobs.isNotEmpty()
    val hasVisibleJobs: Boolean get() = jobs.isNotEmpty()
}
