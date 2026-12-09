package io.github.eltancex.ftsfilemanager.search

import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.VfsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

enum class SearchMatchMode(val code: Int, val label: String) {
    SUBSTRING(0, "包含关键词"),
    GLOB(1, "通配符 (*?)"),
    REGEX(2, "正则表达式"),
}

enum class SearchKindFilter(val code: Int, val label: String) {
    ALL(0, "全部"),
    FILES_ONLY(1, "仅文件"),
    DIRS_ONLY(2, "仅文件夹"),
}

data class RecursiveSearchQuery(
    val rootPath: String,
    val backend: AccessBackend,
    val query: String,
    val matchMode: SearchMatchMode = SearchMatchMode.SUBSTRING,
    val caseSensitive: Boolean = false,
    val includeHidden: Boolean = false,
    val kindFilter: SearchKindFilter = SearchKindFilter.ALL,
    val minSizeBytes: Long = -1L,
    val maxSizeBytes: Long = -1L,
    val maxDepth: Int = 24,
    val maxResults: Int = 1500,
)

data class RecursiveSearchResponse(
    val entries: List<FsEntry>,
    val scannedCount: Int,
    val elapsedMs: Long,
    val truncated: Boolean,
    val cancelled: Boolean,
    val errorMessage: String? = null,
)

class FileSearchEngine(
    private val repository: VfsRepository,
    private val privilegedManager: PrivilegedBackendManager? = null,
) {
    private val searchIdSeq = AtomicLong(1L)

    fun nextSearchId(): Long = searchIdSeq.getAndIncrement()

    fun cancel(searchId: Long, backend: AccessBackend) {
        if (searchId <= 0L) return
        if (backend == AccessBackend.ORDINARY) {
            NativePosixFs.cancelNativeSearch(searchId)
        } else {
            val service = privilegedManager?.serviceFor(backend)
            if (service != null) {
                runCatching { service.cancelNativeSearch(searchId) }
            }
        }
    }

    suspend fun search(request: RecursiveSearchQuery, searchId: Long): RecursiveSearchResponse = withContext(Dispatchers.IO) {
        val normRoot = PathFormat.normalizePosixPath(request.rootPath)
        if (!repository.isRealFileSystem || request.backend.isRemote) {
            return@withContext searchMockRepository(request.copy(rootPath = normRoot))
        }

        val nativeRes = if (request.backend == AccessBackend.ORDINARY) {
            NativePosixFs.searchDirectory(
                rootPath = normRoot,
                query = request.query,
                matchMode = request.matchMode.code,
                caseSensitive = request.caseSensitive,
                includeHidden = request.includeHidden,
                kindFilter = request.kindFilter.code,
                minSizeBytes = request.minSizeBytes,
                maxSizeBytes = request.maxSizeBytes,
                maxDepth = request.maxDepth,
                maxResults = request.maxResults,
                searchId = searchId,
            )
        } else {
            val mgr = privilegedManager
            val service = mgr?.serviceFor(request.backend)
            if (mgr == null || service == null) {
                return@withContext RecursiveSearchResponse(
                    entries = emptyList(),
                    scannedCount = 0,
                    elapsedMs = 0L,
                    truncated = false,
                    cancelled = false,
                    errorMessage = "请先连接 ${request.backend.displayLabel} 后再执行特权目录递归搜索",
                )
            }
            mgr.searchDirectoryViaService(
                service = service,
                rootPath = normRoot,
                query = request.query,
                matchMode = request.matchMode.code,
                caseSensitive = request.caseSensitive,
                includeHidden = request.includeHidden,
                kindFilter = request.kindFilter.code,
                minSizeBytes = request.minSizeBytes,
                maxSizeBytes = request.maxSizeBytes,
                maxDepth = request.maxDepth,
                maxResults = request.maxResults,
                searchId = searchId,
            )
        }

        val errorMsg = when (nativeRes.errnoCode) {
            0 -> null
            22 -> "正则表达式语法无效，请检查后重试"
            13 -> "无权读取搜索根目录：$normRoot"
            2 -> "搜索根目录不存在：$normRoot"
            else -> "搜索失败 (errno=${nativeRes.errnoCode})"
        }
        RecursiveSearchResponse(
            entries = nativeRes.entries,
            scannedCount = nativeRes.scannedCount,
            elapsedMs = nativeRes.elapsedMs,
            truncated = nativeRes.truncated,
            cancelled = nativeRes.cancelled,
            errorMessage = errorMsg,
        )
    }

    private fun searchMockRepository(request: RecursiveSearchQuery): RecursiveSearchResponse {
        val startMs = System.currentTimeMillis()
        val results = ArrayList<FsEntry>()
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(request.rootPath to 0)
        var scanned = 0

        val compiledRegex = if (request.matchMode == SearchMatchMode.REGEX && request.query.isNotEmpty()) {
            runCatching {
                if (request.caseSensitive) Regex(request.query)
                else Regex(request.query, RegexOption.IGNORE_CASE)
            }.getOrNull() ?: return RecursiveSearchResponse(
                entries = emptyList(),
                scannedCount = 0,
                elapsedMs = 0L,
                truncated = false,
                cancelled = false,
                errorMessage = "正则表达式语法无效",
            )
        } else {
            null
        }

        val globRegex = if (request.matchMode == SearchMatchMode.GLOB && request.query.isNotEmpty()) {
            val pattern = if (request.caseSensitive) request.query else request.query.lowercase()
            CompiledQueryFilter.globToRegex(pattern)
        } else {
            null
        }

        while (queue.isNotEmpty() && results.size < request.maxResults) {
            val (dir, depth) = queue.removeFirst()
            val listed = repository.listDirectory(dir, request.backend)
            for (entry in listed.entries) {
                if (!request.includeHidden && entry.isHidden) continue
                scanned++
                if (entry.isDirectory && depth < request.maxDepth) {
                    queue.add(entry.path to (depth + 1))
                }
                if (request.kindFilter == SearchKindFilter.FILES_ONLY && entry.isDirectory) continue
                if (request.kindFilter == SearchKindFilter.DIRS_ONLY && !entry.isDirectory) continue
                if (request.minSizeBytes >= 0 && (entry.sizeBytes == null || entry.sizeBytes < request.minSizeBytes)) continue
                if (request.maxSizeBytes >= 0 && (entry.sizeBytes == null || entry.sizeBytes > request.maxSizeBytes)) continue

                val hit = when {
                    request.query.isEmpty() -> true
                    compiledRegex != null -> compiledRegex.containsMatchIn(entry.name)
                    globRegex != null -> {
                        val candidate = if (request.caseSensitive) entry.name else entry.name.lowercase()
                        globRegex.matches(candidate)
                    }
                    else -> entry.name.contains(request.query, ignoreCase = !request.caseSensitive)
                }
                if (hit) {
                    results += entry
                    if (results.size >= request.maxResults) break
                }
            }
        }

        return RecursiveSearchResponse(
            entries = results,
            scannedCount = scanned,
            elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
            truncated = results.size >= request.maxResults,
            cancelled = false,
        )
    }
}
