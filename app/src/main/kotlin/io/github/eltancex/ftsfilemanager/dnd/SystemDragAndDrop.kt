package io.github.eltancex.ftsfilemanager.dnd

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.PersistableBundle
import android.provider.DocumentsContract
import android.view.DragEvent
import android.view.View
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import io.github.eltancex.ftsfilemanager.archive.ArchiveVirtualNode
import io.github.eltancex.ftsfilemanager.open.SelectedDocumentsProvider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.File

const val FTS_DND_MIME = "application/x-fts-file-paths"
const val FTS_ARCHIVE_DND_MIME = "application/x-fts-archive-entries"
private const val EXTRA_FTS_PATHS = "fts_drag_paths"
private const val EXTRA_FTS_BACKEND = "fts_drag_backend"
private const val EXTRA_FTS_ALL_DIRS = "fts_drag_all_dirs"
private const val EXTRA_FTS_ARC_PATH = "fts_arc_path"
private const val EXTRA_FTS_ARC_NAME = "fts_arc_name"
private const val EXTRA_FTS_ARC_BACKEND = "fts_arc_backend"
private const val EXTRA_FTS_ARC_VPATHS = "fts_arc_vpaths"
private const val EXTRA_FTS_ARC_BASE_DIR = "fts_arc_base_dir"
private const val EXTRA_FTS_ARC_PANE = "fts_arc_pane"
private const val MAX_CROSS_APP_DRAG_URIS = 32

data class InternalDragPayload(
    val paths: List<String>,
    val sourceBackend: AccessBackend,
    val allDirectories: Boolean,
)

data class ArchiveEntryDragPayload(
    val archivePath: String,
    val archiveName: String,
    val archiveBackend: AccessBackend,
    val virtualPaths: List<String>,
    val baseVirtualDir: String,
    val password: String?,
    val sourcePaneName: String,
)

sealed interface ParsedDropPayload {
    data class InternalPaths(
        val paths: List<String>,
        val sourceBackend: AccessBackend,
        val allDirectories: Boolean,
    ) : ParsedDropPayload

    data class ArchiveEntries(
        val archivePath: String,
        val archiveName: String,
        val archiveBackend: AccessBackend,
        val virtualPaths: List<String>,
        val baseVirtualDir: String,
        val password: String?,
        val sourcePaneName: String,
    ) : ParsedDropPayload

    data class ExternalUris(
        val uris: List<Uri>,
    ) : ParsedDropPayload

    data class ExternalPlainText(
        val text: String,
    ) : ParsedDropPayload
}

object SystemDragAndDrop {

    /**
     * Initiates an Android system-level Drag & Drop session (`View.startDragAndDrop`).
     * - For Ordinary storage entries, issues scoped `content://` URIs via [SelectedDocumentsProvider]
     *   with `DRAG_FLAG_GLOBAL | DRAG_FLAG_GLOBAL_URI_READ` so files can be dragged directly into
     *   other apps (Notes, WeChat, Telegram, Chrome, Gallery, Split-Screen apps).
     * - For Root/Shizuku or Mock entries, restricts drag to in-app / multi-window FTS Files without
     *   leaking privileged files to third-party apps.
     */
    fun startSystemFileDrag(
        view: View,
        context: Context,
        entries: List<FsEntry>,
        sourceBackend: AccessBackend,
        isRealFileSystem: Boolean,
        darkTheme: Boolean,
    ): Boolean {
        if (entries.isEmpty()) return false
        val paths = entries.map { PathFormat.normalizePosixPath(it.path) }
        val allDirs = entries.all { it.isDirectory }
        val payload = InternalDragPayload(
            paths = paths,
            sourceBackend = sourceBackend,
            allDirectories = allDirs,
        )

        val extras = PersistableBundle().apply {
            putStringArray(EXTRA_FTS_PATHS, paths.toTypedArray())
            putString(EXTRA_FTS_BACKEND, sourceBackend.name)
            putBoolean(EXTRA_FTS_ALL_DIRS, allDirs)
        }

        val issuedUris = if (isRealFileSystem && sourceBackend == AccessBackend.ORDINARY) {
            entries.take(MAX_CROSS_APP_DRAG_URIS).mapNotNull { entry ->
                SelectedDocumentsProvider.issueForDrag(context, File(entry.path))
            }
        } else {
            emptyList()
        }

        val (clipData, flags) = if (issuedUris.isNotEmpty()) {
            val mimeSet = LinkedHashSet<String>()
            issuedUris.forEach { (_, mime) -> mimeSet.add(mime) }
            mimeSet.add(FTS_DND_MIME)
            val desc = ClipDescription(
                if (entries.size == 1) entries.first().name else "FTS Files (${entries.size})",
                mimeSet.toTypedArray(),
            ).apply {
                this.extras = extras
            }
            val clip = ClipData(desc, ClipData.Item(issuedUris.first().first))
            for (i in 1 until issuedUris.size) {
                clip.addItem(ClipData.Item(issuedUris[i].first))
            }
            val hasDirUri = issuedUris.any { (_, mime) -> mime == DocumentsContract.Document.MIME_TYPE_DIR }
            var dragFlags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
            if (hasDirUri) {
                dragFlags = dragFlags or View.DRAG_FLAG_GLOBAL_PREFIX_URI_PERMISSION
            }
            clip to dragFlags
        } else {
            val desc = ClipDescription(
                if (entries.size == 1) entries.first().name else "FTS Files (${entries.size})",
                arrayOf(FTS_DND_MIME),
            ).apply {
                this.extras = extras
            }
            val clip = ClipData(desc, ClipData.Item(paths.joinToString("\n")))
            // Local-only for Root/Shizuku/Mock: no cross-app URI grant
            clip to 0
        }

        val label = if (entries.size == 1) {
            entries.first().name
        } else {
            "${entries.first().name} 等 ${entries.size} 项"
        }
        val shadow = FluentDragShadowBuilder(
            context = context,
            label = label,
            itemCount = entries.size,
            isFolder = entries.size == 1 && entries.first().isDirectory,
            darkTheme = darkTheme,
        )

        return runCatching {
            view.startDragAndDrop(clipData, shadow, payload, flags)
        }.getOrDefault(false)
    }

    /**
     * Initiates an in-app / multi-window Drag & Drop session for selected entries inside an archive view.
     * Dragging onto any folder pane, subfolder row, navigation tree item, breadcrumb segment, or folder tab
     * triggers targeted extraction of [nodes] while stripping [baseVirtualDir].
     * Never issues external `content://` URIs (respects Ordinary-First boundary).
     */
    fun startArchiveEntryDrag(
        view: View,
        context: Context,
        archivePath: String,
        archiveName: String,
        archiveBackend: AccessBackend,
        nodes: List<ArchiveVirtualNode>,
        baseVirtualDir: String,
        password: String?,
        sourcePaneName: String,
        darkTheme: Boolean,
    ): Boolean {
        if (nodes.isEmpty()) return false
        val normArchive = PathFormat.normalizePosixPath(archivePath)
        val vPaths = nodes.map { it.virtualPath }.distinct()
        val payload = ArchiveEntryDragPayload(
            archivePath = normArchive,
            archiveName = archiveName,
            archiveBackend = archiveBackend,
            virtualPaths = vPaths,
            baseVirtualDir = baseVirtualDir,
            password = password,
            sourcePaneName = sourcePaneName,
        )
        val extras = PersistableBundle().apply {
            putString(EXTRA_FTS_ARC_PATH, normArchive)
            putString(EXTRA_FTS_ARC_NAME, archiveName)
            putString(EXTRA_FTS_ARC_BACKEND, archiveBackend.name)
            putStringArray(EXTRA_FTS_ARC_VPATHS, vPaths.toTypedArray())
            putString(EXTRA_FTS_ARC_BASE_DIR, baseVirtualDir)
            putString(EXTRA_FTS_ARC_PANE, sourcePaneName)
        }
        val desc = ClipDescription(
            if (nodes.size == 1) nodes.first().name else "$archiveName (${nodes.size})",
            arrayOf(FTS_ARCHIVE_DND_MIME),
        ).apply {
            this.extras = extras
        }
        val clip = ClipData(desc, ClipData.Item(vPaths.joinToString("\n")))
        val label = if (nodes.size == 1) {
            "解压 ${nodes.first().name}"
        } else {
            "解压 ${nodes.first().name} 等 ${nodes.size} 项"
        }
        val shadow = FluentDragShadowBuilder(
            context = context,
            label = label,
            itemCount = nodes.size,
            isFolder = nodes.size == 1 && nodes.first().isDirectory,
            darkTheme = darkTheme,
        )
        return runCatching {
            view.startDragAndDrop(clip, shadow, payload, 0)
        }.getOrDefault(false)
    }

    fun acceptsDragEvent(event: DragAndDropEvent): Boolean {
        val androidEvent = event.toAndroidDragEvent()
        if (androidEvent.localState is InternalDragPayload || androidEvent.localState is ArchiveEntryDragPayload) {
            return true
        }
        val mimes = event.mimeTypes()
        if (mimes.isEmpty()) return true
        return mimes.any { mime ->
            mime == FTS_DND_MIME ||
                mime == FTS_ARCHIVE_DND_MIME ||
                mime == "*/*" ||
                mime.startsWith("image/") ||
                mime.startsWith("video/") ||
                mime.startsWith("audio/") ||
                mime.startsWith("application/") ||
                mime.startsWith("text/") ||
                mime == ClipDescription.MIMETYPE_TEXT_URILIST
        }
    }

    fun peekArchiveDragPayload(event: DragAndDropEvent): ArchiveEntryDragPayload? {
        val androidEvent = event.toAndroidDragEvent()
        (androidEvent.localState as? ArchiveEntryDragPayload)?.let { return it }
        val extras = androidEvent.clipDescription?.extras ?: return null
        val arcPath = extras.getString(EXTRA_FTS_ARC_PATH)?.takeIf { it.isNotBlank() } ?: return null
        val vPaths = extras.getStringArray(EXTRA_FTS_ARC_VPATHS)?.toList()?.takeIf { it.isNotEmpty() } ?: return null
        val backend = runCatching {
            AccessBackend.valueOf(extras.getString(EXTRA_FTS_ARC_BACKEND) ?: AccessBackend.ORDINARY.name)
        }.getOrDefault(AccessBackend.ORDINARY)
        return ArchiveEntryDragPayload(
            archivePath = arcPath,
            archiveName = extras.getString(EXTRA_FTS_ARC_NAME) ?: PathFormat.fileName(arcPath),
            archiveBackend = backend,
            virtualPaths = vPaths,
            baseVirtualDir = extras.getString(EXTRA_FTS_ARC_BASE_DIR).orEmpty(),
            password = null,
            sourcePaneName = extras.getString(EXTRA_FTS_ARC_PANE).orEmpty(),
        )
    }

    fun peekInternalDragPayload(event: DragAndDropEvent): InternalDragPayload? {
        val androidEvent = event.toAndroidDragEvent()
        (androidEvent.localState as? InternalDragPayload)?.let { return it }
        val extras = androidEvent.clipDescription?.extras ?: return null
        val paths = extras.getStringArray(EXTRA_FTS_PATHS)?.toList()?.takeIf { it.isNotEmpty() } ?: return null
        val backend = runCatching {
            AccessBackend.valueOf(extras.getString(EXTRA_FTS_BACKEND) ?: AccessBackend.ORDINARY.name)
        }.getOrDefault(AccessBackend.ORDINARY)
        val allDirs = extras.getBoolean(EXTRA_FTS_ALL_DIRS, false)
        return InternalDragPayload(paths = paths, sourceBackend = backend, allDirectories = allDirs)
    }

    fun parseDropEvent(androidEvent: DragEvent): ParsedDropPayload? {
        // 1. In-process archive entry drag fast path
        (androidEvent.localState as? ArchiveEntryDragPayload)?.let { arc ->
            if (arc.virtualPaths.isNotEmpty()) {
                return ParsedDropPayload.ArchiveEntries(
                    archivePath = arc.archivePath,
                    archiveName = arc.archiveName,
                    archiveBackend = arc.archiveBackend,
                    virtualPaths = arc.virtualPaths,
                    baseVirtualDir = arc.baseVirtualDir,
                    password = arc.password,
                    sourcePaneName = arc.sourcePaneName,
                )
            }
        }

        // 2. In-process internal file path drag fast path
        (androidEvent.localState as? InternalDragPayload)?.let { local ->
            if (local.paths.isNotEmpty()) {
                return ParsedDropPayload.InternalPaths(
                    paths = local.paths,
                    sourceBackend = local.sourceBackend,
                    allDirectories = local.allDirectories,
                )
            }
        }

        // 3. Multi-window FTS Files extras path (archive entries or file paths)
        val desc = androidEvent.clipDescription
        val extras = desc?.extras
        val extraArcPath = extras?.getString(EXTRA_FTS_ARC_PATH)?.takeIf { it.isNotBlank() }
        val extraArcVPaths = extras?.getStringArray(EXTRA_FTS_ARC_VPATHS)?.toList()?.filter { it.isNotBlank() }
        if (extraArcPath != null && !extraArcVPaths.isNullOrEmpty()) {
            val backend = runCatching {
                AccessBackend.valueOf(extras.getString(EXTRA_FTS_ARC_BACKEND) ?: AccessBackend.ORDINARY.name)
            }.getOrDefault(AccessBackend.ORDINARY)
            return ParsedDropPayload.ArchiveEntries(
                archivePath = extraArcPath,
                archiveName = extras.getString(EXTRA_FTS_ARC_NAME) ?: PathFormat.fileName(extraArcPath),
                archiveBackend = backend,
                virtualPaths = extraArcVPaths,
                baseVirtualDir = extras.getString(EXTRA_FTS_ARC_BASE_DIR).orEmpty(),
                password = null,
                sourcePaneName = extras.getString(EXTRA_FTS_ARC_PANE).orEmpty(),
            )
        }

        val extraPaths = extras?.getStringArray(EXTRA_FTS_PATHS)?.toList()?.filter { it.startsWith("/") }
        if (!extraPaths.isNullOrEmpty()) {
            val backend = runCatching {
                AccessBackend.valueOf(extras.getString(EXTRA_FTS_BACKEND) ?: AccessBackend.ORDINARY.name)
            }.getOrDefault(AccessBackend.ORDINARY)
            return ParsedDropPayload.InternalPaths(
                paths = extraPaths,
                sourceBackend = backend,
                allDirectories = extras.getBoolean(EXTRA_FTS_ALL_DIRS, false),
            )
        }

        val clip = androidEvent.clipData ?: return null
        if (clip.itemCount <= 0) return null

        // 3. External app content:// / file:// URIs
        val uris = buildList {
            for (i in 0 until clip.itemCount) {
                val uri = clip.getItemAt(i)?.uri
                if (uri != null) add(uri)
            }
        }
        if (uris.isNotEmpty()) {
            return ParsedDropPayload.ExternalUris(uris)
        }

        // 4. Legacy FTS_DND_MIME newline-separated paths
        val text = clip.getItemAt(0)?.text?.toString().orEmpty()
        if (desc?.hasMimeType(FTS_DND_MIME) == true) {
            val paths = text.lineSequence().map { it.trim() }.filter { it.startsWith("/") }.toList()
            if (paths.isNotEmpty()) {
                return ParsedDropPayload.InternalPaths(
                    paths = paths,
                    sourceBackend = AccessBackend.ORDINARY,
                    allDirectories = false,
                )
            }
        }

        // 5. External plain text snippet drop
        if (text.isNotBlank()) {
            return ParsedDropPayload.ExternalPlainText(text)
        }
        return null
    }

    /**
     * Filters out invalid drops:
     * - Dropping a folder onto itself (`src == target`)
     * - Dropping a folder into one of its own descendants (`target.startsWith("$src/")`)
     * - Moving an item into the exact parent directory it already resides in (`!copyMode && parent(src) == target`)
     */
    fun filterValidDropSources(
        sourcePaths: List<String>,
        targetDirPath: String,
        copyMode: Boolean,
    ): List<String> {
        val normTarget = PathFormat.normalizePosixPath(targetDirPath)
        return sourcePaths.map { PathFormat.normalizePosixPath(it) }.distinct().filter { src ->
            if (src == normTarget) return@filter false
            if (normTarget.startsWith(if (src == "/") "/" else "$src/")) return@filter false
            if (!copyMode && PathFormat.parentPath(src) == normTarget) return@filter false
            true
        }
    }
}

private class FluentDragShadowBuilder(
    context: Context,
    private val label: String,
    private val itemCount: Int,
    private val isFolder: Boolean,
    private val darkTheme: Boolean,
) : View.DragShadowBuilder() {
    private val density = context.resources.displayMetrics.density
    private val displayLabel = if (label.length > 26) label.take(24) + "…" else label

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (darkTheme) 0xFFF5F5F5.toInt() else 0xFF1A1A1A.toInt()
        textSize = 13f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 11f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (darkTheme) 0xEE2B2B2B.toInt() else 0xF2FFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (darkTheme) 0xFF60CDFF.toInt() else 0xFF0067C0.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isFolder) 0xFFE3A838.toInt() else if (darkTheme) 0xFF60CDFF.toInt() else 0xFF0067C0.toInt()
        style = Paint.Style.FILL
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (darkTheme) 0xFF60CDFF.toInt() else 0xFF0067C0.toInt()
        style = Paint.Style.FILL
    }

    private val shadowWidthPx: Int
    private val shadowHeightPx: Int

    init {
        val textWidth = textPaint.measureText(displayLabel)
        val badgeExtra = if (itemCount > 1) 30f * density else 0f
        shadowWidthPx = (48f * density + textWidth + badgeExtra).toInt().coerceIn(
            (124f * density).toInt(),
            (300f * density).toInt(),
        )
        shadowHeightPx = (44f * density).toInt()
    }

    override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
        outShadowSize.set(shadowWidthPx, shadowHeightPx)
        // Anchor slightly below center so finger/cursor does not obscure the floating card
        outShadowTouchPoint.set(shadowWidthPx / 3, (shadowHeightPx * 0.72f).toInt())
    }

    override fun onDrawShadow(canvas: Canvas) {
        val pad = 2f * density
        val radius = 10f * density
        val card = RectF(pad, pad, shadowWidthPx - pad, shadowHeightPx - pad)
        canvas.drawRoundRect(card, radius, radius, bgPaint)
        canvas.drawRoundRect(card, radius, radius, borderPaint)

        // Small folder / file badge on left
        val iconLeft = 12f * density
        val iconTop = (shadowHeightPx - 16f * density) / 2f
        val iconRect = RectF(iconLeft, iconTop, iconLeft + 16f * density, iconTop + 16f * density)
        canvas.drawRoundRect(iconRect, 3f * density, 3f * density, iconPaint)

        // Filename / summary text
        val fm = textPaint.fontMetrics
        val baselineY = shadowHeightPx / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(displayLabel, 36f * density, baselineY, textPaint)

        // Multi-item count pill on right
        if (itemCount > 1) {
            val pillR = 11f * density
            val cx = shadowWidthPx - 18f * density
            val cy = shadowHeightPx / 2f
            canvas.drawCircle(cx, cy, pillR, badgeBgPaint)
            val bfm = badgeTextPaint.fontMetrics
            val bBase = cy - (bfm.ascent + bfm.descent) / 2f
            canvas.drawText(itemCount.toString(), cx, bBase, badgeTextPaint)
        }
    }
}
