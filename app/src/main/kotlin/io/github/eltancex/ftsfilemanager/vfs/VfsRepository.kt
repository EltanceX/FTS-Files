package io.github.eltancex.ftsfilemanager.vfs

interface VfsRepository {
    val isRealFileSystem: Boolean
    val supportsWriteMutations: Boolean

    fun initialPrimaryTabs(): List<InitialTabSpec>
    fun initialSecondaryTab(): InitialTabSpec
    fun navigationSections(): List<NavTreeSection>

    fun listDirectory(path: String, backend: AccessBackend = AccessBackend.ORDINARY): VfsListResult
    fun isDirectory(path: String, backend: AccessBackend = AccessBackend.ORDINARY): Boolean
    fun isReadOnlyPath(path: String, backend: AccessBackend = AccessBackend.ORDINARY): Boolean
    fun resolveSymlinkTarget(entry: FsEntry): String?
    fun inferBackendForPath(path: String, fallback: AccessBackend): AccessBackend =
        PrivilegedPathPolicy.inferBackendForPath(path, fallback)

    fun loadEntryDetails(entry: FsEntry, backend: AccessBackend = AccessBackend.ORDINARY): EntryPreviewDetails

    fun createDirectory(parentPath: String, name: String): Result<FsEntry> =
        Result.failure(UnsupportedOperationException("不支持直接同步新建目录"))

    fun createFile(parentPath: String, name: String): Result<FsEntry> =
        Result.failure(UnsupportedOperationException("不支持直接同步新建文件"))

    fun createSymlink(
        parentPath: String,
        linkName: String,
        target: String,
        backend: AccessBackend = AccessBackend.ORDINARY,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("不支持创建符号链接"))

    fun applyAttributes(
        path: String,
        backend: AccessBackend,
        chmodMode: Int?,
        chownUid: Int?,
        chownGid: Int?,
        selinuxContext: String?,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("不支持修改属性"))

    fun rename(path: String, newName: String): Result<FsEntry> =
        Result.failure(UnsupportedOperationException("不支持直接同步重命名"))

    fun delete(paths: Collection<String>): Result<Int> =
        Result.failure(UnsupportedOperationException("不支持直接同步删除"))

    fun paste(sourcePaths: List<String>, targetDirPath: String, move: Boolean): Result<List<String>> =
        Result.failure(UnsupportedOperationException("不支持直接同步粘贴"))
}
