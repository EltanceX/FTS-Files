package io.github.eltancex.ftsfilemanager.vfs

interface VfsRepository {
    val isRealFileSystem: Boolean
    val supportsWriteMutations: Boolean

    fun initialPrimaryTabs(): List<InitialTabSpec>
    fun initialSecondaryTab(): InitialTabSpec
    fun navigationSections(): List<NavTreeSection>

    fun listDirectory(path: String): VfsListResult
    fun isDirectory(path: String): Boolean
    fun isReadOnlyPath(path: String): Boolean
    fun resolveSymlinkTarget(entry: FsEntry): String?

    fun loadEntryDetails(entry: FsEntry): EntryPreviewDetails

    fun createDirectory(parentPath: String, name: String): Result<FsEntry> =
        Result.failure(UnsupportedOperationException("当前阶段为只读浏览模式，写操作任务引擎将在 Phase 3 接入"))

    fun createFile(parentPath: String, name: String): Result<FsEntry> =
        Result.failure(UnsupportedOperationException("当前阶段为只读浏览模式，写操作任务引擎将在 Phase 3 接入"))

    fun rename(path: String, newName: String): Result<FsEntry> =
        Result.failure(UnsupportedOperationException("当前阶段为只读浏览模式，写操作任务引擎将在 Phase 3 接入"))

    fun delete(paths: Collection<String>): Result<Int> =
        Result.failure(UnsupportedOperationException("当前阶段为只读浏览模式，写操作任务引擎将在 Phase 3 接入"))

    fun paste(sourcePaths: List<String>, targetDirPath: String, move: Boolean): Result<List<String>> =
        Result.failure(UnsupportedOperationException("当前阶段为只读浏览模式，写操作任务引擎将在 Phase 3 接入"))
}
