package io.github.eltancex.ftsfilemanager.ui.editor

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.devtools.PagedFileReader
import io.github.eltancex.ftsfilemanager.editor.LineEnding
import io.github.eltancex.ftsfilemanager.editor.SyntaxColorInts
import io.github.eltancex.ftsfilemanager.editor.SyntaxSkipReason
import io.github.eltancex.ftsfilemanager.editor.TextDocumentStore
import io.github.eltancex.ftsfilemanager.editor.TextLoadOutcome
import io.github.eltancex.ftsfilemanager.editor.TextSyntaxHighlighter
import io.github.eltancex.ftsfilemanager.editor.TextUndoStack
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class EditorViewHolder(var view: FastCodeEditorView? = null)

@Composable
fun FluentTextEditorDialog(
    entry: FsEntry,
    backend: AccessBackend,
    isReadOnlyMount: Boolean,
    maxEditableBytes: Long,
    isDarkTheme: Boolean,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onSaved: (path: String, bytesWritten: Long) -> Unit,
    onSwitchToReadOnlyViewer: () -> Unit,
    onOpenExternal: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()
    val findFocusRequester = remember { FocusRequester() }
    val editorHolder = remember(entry.path, backend) { EditorViewHolder() }

    var isLoading by remember(entry.path, backend) { mutableStateOf(true) }
    var loadOutcome by remember(entry.path, backend) { mutableStateOf<TextLoadOutcome?>(null) }
    var reloadSeq by remember(entry.path, backend) { mutableIntStateOf(0) }

    var initialLoadedText by remember(entry.path, backend) { mutableStateOf("") }
    var initialTextAppliedToView by remember(entry.path, backend) { mutableStateOf(false) }

    var savedBaselineText by remember(entry.path, backend) { mutableStateOf("") }
    var savedBaselineEnding by remember(entry.path, backend) { mutableStateOf(LineEnding.LF) }
    var lineEnding by remember(entry.path, backend) { mutableStateOf(LineEnding.LF) }
    var hasUtf8Bom by remember(entry.path, backend) { mutableStateOf(false) }
    var lastByteSize by remember(entry.path, backend) { mutableLongStateOf(entry.sizeBytes ?: 0L) }

    var isDirty by remember(entry.path, backend) { mutableStateOf(false) }
    var textRevision by remember(entry.path, backend) { mutableIntStateOf(0) }
    var charCount by remember(entry.path, backend) { mutableIntStateOf(0) }
    var totalLines by remember(entry.path, backend) { mutableIntStateOf(1) }
    var maxLineLength by remember(entry.path, backend) { mutableIntStateOf(0) }
    var cursorLine by remember(entry.path, backend) { mutableIntStateOf(1) }
    var cursorCol by remember(entry.path, backend) { mutableIntStateOf(1) }

    // Coalescing, memory-bounded undo stack (no full-text copy on every rapid keystroke!)
    val undoStack = remember(entry.path, backend) {
        TextUndoStack(initialText = "", maxHistory = 60, maxTotalChars = 6 * 1024 * 1024, coalesceWindowMs = 650L)
    }
    var undoVersion by remember(entry.path, backend) { mutableIntStateOf(0) }

    var wordWrap by remember(entry.path) { mutableStateOf(true) }
    var showLineNumbers by remember(entry.path) { mutableStateOf(true) }
    var syntaxEnabled by remember(entry.path) { mutableStateOf(true) }
    var showFindBar by remember(entry.path) { mutableStateOf(false) }
    var findQuery by remember(entry.path) { mutableStateOf("") }
    var replaceQuery by remember(entry.path) { mutableStateOf("") }
    var matchCase by remember(entry.path) { mutableStateOf(false) }
    var searchMatches by remember(entry.path) { mutableStateOf<List<IntRange>>(emptyList()) }
    var activeMatchIndex by remember(entry.path) { mutableIntStateOf(0) }

    var isSaving by remember(entry.path, backend) { mutableStateOf(false) }
    var isFormatting by remember(entry.path, backend) { mutableStateOf(false) }
    var statusNotice by remember(entry.path, backend) { mutableStateOf<String?>(null) }
    var showUnsavedConfirm by remember(entry.path, backend) { mutableStateOf(false) }

    val syntaxPalette = remember(isDarkTheme) { SyntaxColorInts.forTheme(isDarkTheme) }

    LaunchedEffect(entry.path, backend, reloadSeq) {
        isLoading = true
        statusNotice = null
        initialTextAppliedToView = false
        val outcome = withContext(Dispatchers.IO) {
            TextDocumentStore.load(
                path = entry.path,
                maxBytes = maxEditableBytes,
                ops = resolveOps(backend),
            )
        }
        loadOutcome = outcome
        if (outcome is TextLoadOutcome.Success) {
            val doc = outcome.document
            initialLoadedText = doc.text
            savedBaselineText = doc.text
            savedBaselineEnding = doc.lineEnding
            lineEnding = doc.lineEnding
            hasUtf8Bom = doc.hasUtf8Bom
            lastByteSize = doc.byteSize
            charCount = doc.text.length
            totalLines = doc.lineCount
            maxLineLength = doc.maxLineLength
            cursorLine = 1
            cursorCol = 1
            isDirty = false
            undoStack.reset(doc.text)
            undoVersion++
            textRevision++
            if (doc.maxLineLength > TextSyntaxHighlighter.MAX_SINGLE_LINE_FOR_SYNTAX) {
                statusNotice = "检测到超长单行 (${doc.maxLineLength} 字符)，已自动启用极速纯文本模式"
            }
            editorHolder.view?.let { view ->
                view.setDocumentTextProgrammatically(doc.text, 0, 0)
                initialTextAppliedToView = true
            }
        }
        isLoading = false
    }

    val isLoadedEditable = loadOutcome is TextLoadOutcome.Success && !isReadOnlyMount
    val effectiveDirty = isDirty || (loadOutcome is TextLoadOutcome.Success && lineEnding != savedBaselineEnding)
    val syntaxSkipReason = remember(entry.name, charCount, maxLineLength) {
        TextSyntaxHighlighter.evaluateSkipReason(entry.name, charCount, maxLineLength)
    }
    val canFormatXml = remember(entry.name) { TextSyntaxHighlighter.isXmlFile(entry.name) }
    val canFormatJson = remember(entry.name) { TextSyntaxHighlighter.isJsonFile(entry.name) }

    // Debounced background syntax highlighting & undo snapshot sync (0ms main-thread blocking while typing!)
    LaunchedEffect(textRevision, syntaxEnabled, isDarkTheme, syntaxSkipReason, loadOutcome) {
        if (loadOutcome !is TextLoadOutcome.Success) return@LaunchedEffect
        val view = editorHolder.view ?: return@LaunchedEffect
        if (textRevision > 1) {
            delay(140L)
        }
        val snapshot = view.currentTextString()
        val snapshotLen = snapshot.length
        // Keep undo stack and dirty state synced without copying full text on every single keystroke
        if (snapshot != undoStack.current) {
            undoStack.record(snapshot)
            undoVersion++
        }
        val metrics = withContext(Dispatchers.Default) { TextDocumentStore.computeMetrics(snapshot) }
        totalLines = metrics.lineCount
        maxLineLength = metrics.maxLineLength
        isDirty = snapshot != savedBaselineText

        val currentSkip = TextSyntaxHighlighter.evaluateSkipReason(entry.name, snapshotLen, metrics.maxLineLength)
        if (!syntaxEnabled || currentSkip != SyntaxSkipReason.NONE) {
            view.clearSyntaxSpans()
            return@LaunchedEffect
        }
        val spans = withContext(Dispatchers.Default) {
            TextSyntaxHighlighter.computeSpans(
                text = snapshot,
                fileName = entry.name,
                palette = syntaxPalette,
                maxLineLength = metrics.maxLineLength,
            )
        }
        editorHolder.view?.applySyntaxSpans(spans, expectedLength = snapshotLen)
    }

    // Debounced background search matching + native highlight spans
    LaunchedEffect(showFindBar, findQuery, matchCase, textRevision, isDarkTheme) {
        val view = editorHolder.view
        if (!showFindBar || findQuery.isEmpty() || loadOutcome !is TextLoadOutcome.Success || view == null) {
            searchMatches = emptyList()
            activeMatchIndex = 0
            view?.applySearchHighlights(emptyList(), 0, syntaxPalette.matchHighlightBg, syntaxPalette.activeMatchBg)
            return@LaunchedEffect
        }
        delay(90L)
        val snapshot = view.currentTextString()
        val found = withContext(Dispatchers.Default) {
            TextDocumentStore.findAllMatches(snapshot, findQuery, ignoreCase = !matchCase)
        }
        searchMatches = found
        val safeIdx = if (found.isEmpty()) 0 else activeMatchIndex.coerceIn(0, found.lastIndex)
        activeMatchIndex = safeIdx
        editorHolder.view?.applySearchHighlights(
            matches = found,
            activeIndex = safeIdx,
            matchBgArgb = syntaxPalette.matchHighlightBg,
            activeBgArgb = syntaxPalette.activeMatchBg,
        )
    }

    fun jumpToMatch(index: Int) {
        val view = editorHolder.view ?: return
        if (searchMatches.isEmpty()) return
        val safeIdx = ((index % searchMatches.size) + searchMatches.size) % searchMatches.size
        activeMatchIndex = safeIdx
        val range = searchMatches[safeIdx]
        view.applySearchHighlights(
            matches = searchMatches,
            activeIndex = safeIdx,
            matchBgArgb = syntaxPalette.matchHighlightBg,
            activeBgArgb = syntaxPalette.activeMatchBg,
        )
        view.selectAndScrollToRange(range.first, range.last + 1)
    }

    fun applyProgrammaticDocumentUpdate(nextText: String, selectionStart: Int = 0, forceUndoSnapshot: Boolean = true) {
        val view = editorHolder.view ?: return
        undoStack.record(nextText, forceSnapshot = forceUndoSnapshot)
        undoVersion++
        view.setDocumentTextProgrammatically(nextText, selectionStart, selectionStart)
        charCount = nextText.length
        totalLines = view.currentLineCount()
        isDirty = nextText != savedBaselineText
        textRevision++
    }

    fun performUndo() {
        if (!isLoadedEditable) return
        val view = editorHolder.view ?: return
        val cur = view.currentTextString()
        if (cur != undoStack.current) {
            undoStack.record(cur, forceSnapshot = true)
        }
        val undone = undoStack.undo() ?: return
        undoVersion++
        view.setDocumentTextProgrammatically(undone, undone.length.coerceAtMost(view.selectionStart))
        charCount = undone.length
        totalLines = view.currentLineCount()
        isDirty = undone != savedBaselineText
        textRevision++
    }

    fun performRedo() {
        if (!isLoadedEditable) return
        val view = editorHolder.view ?: return
        val redone = undoStack.redo() ?: return
        undoVersion++
        view.setDocumentTextProgrammatically(redone, redone.length.coerceAtMost(view.selectionStart))
        charCount = redone.length
        totalLines = view.currentLineCount()
        isDirty = redone != savedBaselineText
        textRevision++
    }

    fun performFormatDocument() {
        if (!isLoadedEditable || isFormatting) return
        val view = editorHolder.view ?: return
        val currentText = view.currentTextString()
        if (currentText.isBlank()) return
        isFormatting = true
        scope.launch {
            val formatted = withContext(Dispatchers.Default) {
                when {
                    canFormatXml -> TextDocumentStore.prettyPrintXml(currentText)
                    canFormatJson -> {
                        val res = PagedFileReader.prettyPrintJson(currentText)
                        if (res.valid) res.formatted else null
                    }
                    else -> null
                }
            }
            isFormatting = false
            if (formatted == null) {
                statusNotice = "格式化失败：内容不是有效的标准格式"
            } else if (formatted == currentText) {
                statusNotice = "当前文档已是格式化排版"
            } else {
                applyProgrammaticDocumentUpdate(formatted, selectionStart = 0, forceUndoSnapshot = true)
                statusNotice = "已格式化排版 (${view.currentLineCount()} 行)"
            }
        }
    }

    fun performSave(closeAfter: Boolean = false) {
        if (!isLoadedEditable || isSaving) return
        val view = editorHolder.view ?: return
        val snapshotText = view.currentTextString()
        val snapshotEnding = lineEnding
        val snapshotBom = hasUtf8Bom
        isSaving = true
        statusNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                TextDocumentStore.saveInPlace(
                    path = entry.path,
                    text = snapshotText,
                    hasUtf8Bom = snapshotBom,
                    lineEnding = snapshotEnding,
                    ops = resolveOps(backend),
                )
            }
            isSaving = false
            res.fold(
                onSuccess = { written ->
                    savedBaselineText = snapshotText
                    savedBaselineEnding = snapshotEnding
                    lastByteSize = written
                    isDirty = false
                    statusNotice = "已保存 (${PathFormat.formatBytes(written)})"
                    onSaved(entry.path, written)
                    if (closeAfter) {
                        showUnsavedConfirm = false
                        onDismiss()
                    }
                },
                onFailure = { err ->
                    statusNotice = "保存失败: ${err.message ?: "写入异常"}"
                },
            )
        }
    }

    fun requestClose() {
        if (effectiveDirty) {
            showUnsavedConfirm = true
        } else {
            onDismiss()
        }
    }

    val shape = RoundedCornerShape(FluentTokens.CornerDialog)
    val textColorArgb = colors.textPrimary.toArgb()
    val contentBgArgb = colors.layerContent.toArgb()
    val gutterBgArgb = colors.layerChrome.toArgb()
    val gutterTextArgb = colors.textSecondary.toArgb()
    val gutterDividerArgb = colors.strokeDivider.toArgb()
    val selectionBgArgb = colors.accent.copy(alpha = 0.28f).toArgb()
    val accentArgb = colors.accent.toArgb()

    Dialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = !effectiveDirty,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.isCtrlPressed && event.key == Key.S -> {
                            performSave(closeAfter = false)
                            true
                        }
                        event.isCtrlPressed && event.isShiftPressed && event.key == Key.Z -> {
                            performRedo()
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Y -> {
                            performRedo()
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Z -> {
                            performUndo()
                            true
                        }
                        event.isCtrlPressed && (event.key == Key.F || event.key == Key.H) -> {
                            showFindBar = true
                            true
                        }
                        event.key == Key.Escape -> {
                            if (showFindBar) {
                                showFindBar = false
                            } else {
                                requestClose()
                            }
                            true
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val targetWidth = 1080.dp.coerceAtMost(maxWidth)
            val targetMinWidth = 340.dp.coerceAtMost(targetWidth)
            Column(
                modifier = Modifier
                    .widthIn(min = targetMinWidth, max = targetWidth)
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .testTag("text_editor_dialog")
                    .shadow(22.dp, shape)
                    .clip(shape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
            ) {
                // 1. Header title strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluentFileBadgeIcon(category = FileIconCategory.CODE, size = 20.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(
                                text = entry.name,
                                style = typography.subtitle.copy(color = colors.textPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (effectiveDirty) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent)
                                        .testTag("editor_dirty_dot"),
                                )
                            }
                            if (backend != AccessBackend.ORDINARY) {
                                val (bBg, bFg) = when (backend) {
                                    AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                                    AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                                    AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
                                    AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
                                }
                                FluentBadge(
                                    text = backend.badgeLabel,
                                    background = bBg,
                                    foreground = bFg,
                                )
                            }
                            if (isReadOnlyMount) {
                                FluentBadge(
                                    text = "只读挂载",
                                    background = colors.dangerBg,
                                    foreground = colors.dangerFg,
                                )
                            }
                        }
                        BasicText(
                            text = entry.path,
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FluentIconButton(
                        icon = FluentIcon.Dismiss,
                        contentDescription = "关闭文本编辑器",
                        onClick = ::requestClose,
                        modifier = Modifier.testTag("editor_close_btn"),
                    )
                }

                FluentHorizontalDivider()

                // 2. Editor toolbar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerSubChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    @Suppress("UNUSED_EXPRESSION")
                    undoVersion
                    FluentButton(
                        label = if (isSaving) "保存中…" else "保存 (Ctrl+S)",
                        leadingIcon = FluentIcon.Check,
                        variant = if (effectiveDirty) FluentButtonVariant.ACCENT else FluentButtonVariant.STANDARD,
                        enabled = isLoadedEditable && !isSaving && effectiveDirty,
                        onClick = { performSave(closeAfter = false) },
                        modifier = Modifier.testTag("editor_save_btn"),
                    )
                    FluentButton(
                        label = "撤销",
                        enabled = isLoadedEditable && (undoStack.canUndo || isDirty),
                        onClick = ::performUndo,
                        modifier = Modifier.testTag("editor_undo_btn"),
                    )
                    FluentButton(
                        label = "重做",
                        enabled = isLoadedEditable && undoStack.canRedo,
                        onClick = ::performRedo,
                        modifier = Modifier.testTag("editor_redo_btn"),
                    )
                    FluentVerticalDivider(height = 20.dp)
                    FluentButton(
                        label = "查找/替换",
                        leadingIcon = FluentIcon.Search,
                        active = showFindBar,
                        enabled = loadOutcome is TextLoadOutcome.Success,
                        onClick = { showFindBar = !showFindBar },
                        modifier = Modifier.testTag("editor_find_toggle"),
                    )
                    FluentButton(
                        label = "自动换行",
                        active = wordWrap,
                        enabled = loadOutcome is TextLoadOutcome.Success,
                        onClick = { wordWrap = !wordWrap },
                        modifier = Modifier.testTag("editor_wrap_toggle"),
                    )
                    FluentButton(
                        label = "行号",
                        active = showLineNumbers,
                        enabled = loadOutcome is TextLoadOutcome.Success,
                        onClick = { showLineNumbers = !showLineNumbers },
                        modifier = Modifier.testTag("editor_gutter_toggle"),
                    )
                    val syntaxAvailable = syntaxSkipReason == SyntaxSkipReason.NONE
                    FluentButton(
                        label = if (syntaxAvailable) "语法着色" else syntaxSkipReason.badgeLabel,
                        active = syntaxEnabled && syntaxAvailable,
                        enabled = loadOutcome is TextLoadOutcome.Success && syntaxAvailable,
                        onClick = { syntaxEnabled = !syntaxEnabled },
                        modifier = Modifier.testTag("editor_syntax_toggle"),
                    )
                    if (isLoadedEditable && (canFormatXml || canFormatJson)) {
                        FluentButton(
                            label = if (isFormatting) "格式化中…" else if (canFormatXml) "格式化 XML" else "格式化 JSON",
                            variant = if (syntaxSkipReason == SyntaxSkipReason.LONG_SINGLE_LINE) {
                                FluentButtonVariant.ACCENT
                            } else {
                                FluentButtonVariant.STANDARD
                            },
                            enabled = !isFormatting,
                            onClick = ::performFormatDocument,
                            modifier = Modifier.testTag("editor_format_btn"),
                        )
                    }
                    FluentButton(
                        label = lineEnding.label,
                        enabled = isLoadedEditable,
                        onClick = {
                            lineEnding = if (lineEnding == LineEnding.LF) LineEnding.CRLF else LineEnding.LF
                        },
                        modifier = Modifier.testTag("editor_eol_toggle"),
                    )
                    FluentVerticalDivider(height = 20.dp)
                    FluentButton(
                        label = "只读 / Hex",
                        leadingIcon = FluentIcon.Terminal,
                        onClick = onSwitchToReadOnlyViewer,
                        modifier = Modifier.testTag("editor_switch_viewer"),
                    )
                    if (onOpenExternal != null && backend == AccessBackend.ORDINARY) {
                        FluentButton(
                            label = "外部打开",
                            onClick = onOpenExternal,
                            modifier = Modifier.testTag("editor_open_external"),
                        )
                    }
                }

                // 3. Optional Find / Replace bar
                if (showFindBar && loadOutcome is TextLoadOutcome.Success) {
                    LaunchedEffect(Unit) {
                        runCatching { findFocusRequester.requestFocus() }
                    }
                    FluentHorizontalDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.layerChrome)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FluentTextBox(
                                value = findQuery,
                                onValueChange = {
                                    findQuery = it
                                    activeMatchIndex = 0
                                },
                                placeholder = "查找文本…",
                                leadingIcon = FluentIcon.Search,
                                trailingClear = true,
                                monospace = true,
                                modifier = Modifier.width(220.dp),
                                inputModifier = Modifier
                                    .focusRequester(findFocusRequester)
                                    .testTag("editor_find_input"),
                            )
                            val countText = when {
                                findQuery.isEmpty() -> "输入关键字"
                                searchMatches.isEmpty() -> "0 匹配"
                                else -> "${activeMatchIndex + 1} / ${searchMatches.size}"
                            }
                            BasicText(
                                text = countText,
                                style = typography.monoCaption.copy(
                                    color = if (findQuery.isNotEmpty() && searchMatches.isEmpty()) colors.dangerFg else colors.textSecondary,
                                ),
                                modifier = Modifier.widthIn(min = 66.dp),
                            )
                            FluentButton(
                                label = "上一个",
                                enabled = searchMatches.isNotEmpty(),
                                onClick = { jumpToMatch(activeMatchIndex - 1) },
                            )
                            FluentButton(
                                label = "下一个",
                                enabled = searchMatches.isNotEmpty(),
                                onClick = { jumpToMatch(activeMatchIndex + 1) },
                            )
                            FluentButton(
                                label = "区分大小写",
                                active = matchCase,
                                onClick = { matchCase = !matchCase },
                            )
                        }
                        if (isLoadedEditable) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FluentTextBox(
                                    value = replaceQuery,
                                    onValueChange = { replaceQuery = it },
                                    placeholder = "替换为…",
                                    monospace = true,
                                    modifier = Modifier.width(220.dp),
                                    inputModifier = Modifier.testTag("editor_replace_input"),
                                )
                                FluentButton(
                                    label = "替换当前",
                                    enabled = searchMatches.isNotEmpty(),
                                    onClick = {
                                        val view = editorHolder.view ?: return@FluentButton
                                        val range = searchMatches.getOrNull(activeMatchIndex) ?: return@FluentButton
                                        undoStack.record(view.currentTextString(), forceSnapshot = true)
                                        view.replaceRangeProgrammatically(range.first, range.last + 1, replaceQuery)
                                        val nextStr = view.currentTextString()
                                        undoStack.record(nextStr, forceSnapshot = true)
                                        undoVersion++
                                        charCount = nextStr.length
                                        totalLines = view.currentLineCount()
                                        isDirty = nextStr != savedBaselineText
                                        textRevision++
                                        statusNotice = "已替换 1 处"
                                    },
                                )
                                FluentButton(
                                    label = "全部替换",
                                    enabled = searchMatches.isNotEmpty(),
                                    onClick = {
                                        val view = editorHolder.view ?: return@FluentButton
                                        val current = view.currentTextString()
                                        scope.launch {
                                            val (replaced, count) = withContext(Dispatchers.Default) {
                                                TextDocumentStore.replaceAll(
                                                    text = current,
                                                    query = findQuery,
                                                    replacement = replaceQuery,
                                                    ignoreCase = !matchCase,
                                                )
                                            }
                                            if (count > 0) {
                                                applyProgrammaticDocumentUpdate(replaced, selectionStart = 0, forceUndoSnapshot = true)
                                                statusNotice = "已全部替换 $count 处"
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("editor_replace_all_btn"),
                                )
                            }
                        }
                    }
                }

                FluentHorizontalDivider()

                // 4. Main editor body backed by incremental DynamicLayout EditText
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .background(colors.layerContent),
                ) {
                    when {
                        isLoading -> {
                            BasicText(
                                text = "正在加载文档内容…",
                                style = typography.body.copy(color = colors.textSecondary),
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                        loadOutcome is TextLoadOutcome.TooLarge -> {
                            val tl = loadOutcome as TextLoadOutcome.TooLarge
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                BasicText(
                                    text = "文档体积 (${PathFormat.formatBytes(tl.actualBytes)}) 超过内置编辑上限 (${PathFormat.formatBytes(tl.maxBytes)})",
                                    style = typography.subtitle.copy(color = colors.textPrimary),
                                )
                                BasicText(
                                    text = "为避免平板内存占用过高，大文件请使用支持随机偏移的分页查看器浏览，或在设置中调大文本编辑上限。",
                                    style = typography.caption.copy(color = colors.textSecondary),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FluentButton(
                                        label = "使用只读分页查看器打开",
                                        variant = FluentButtonVariant.ACCENT,
                                        onClick = onSwitchToReadOnlyViewer,
                                    )
                                    if (onOpenExternal != null && backend == AccessBackend.ORDINARY) {
                                        FluentButton(label = "外部应用打开", onClick = onOpenExternal)
                                    }
                                }
                            }
                        }
                        loadOutcome is TextLoadOutcome.BinaryDetected -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                BasicText(
                                    text = "检测到二进制内容（包含 NUL 字节或非 UTF-8 编码）",
                                    style = typography.subtitle.copy(color = colors.dangerFg),
                                )
                                BasicText(
                                    text = "内置文本编辑器已自动拦截以防止损坏原文件，请改用 Hex 十六进制查看器检查。",
                                    style = typography.caption.copy(color = colors.textSecondary),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FluentButton(
                                        label = "以 Hex 查看器打开",
                                        variant = FluentButtonVariant.ACCENT,
                                        onClick = onSwitchToReadOnlyViewer,
                                    )
                                    if (onOpenExternal != null && backend == AccessBackend.ORDINARY) {
                                        FluentButton(label = "外部应用打开", onClick = onOpenExternal)
                                    }
                                }
                            }
                        }
                        loadOutcome is TextLoadOutcome.Error -> {
                            val err = loadOutcome as TextLoadOutcome.Error
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                BasicText(
                                    text = "无法打开文件: ${err.message}",
                                    style = typography.body.copy(color = colors.dangerFg),
                                )
                                FluentButton(
                                    label = "重试读取",
                                    onClick = { reloadSeq++ },
                                )
                            }
                        }
                        loadOutcome is TextLoadOutcome.Success -> {
                            AndroidView(
                                factory = { ctx ->
                                    FastCodeEditorView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        )
                                        applyThemeColors(
                                            textColorArgb = textColorArgb,
                                            backgroundColorArgb = contentBgArgb,
                                            gutterBgArgb = gutterBgArgb,
                                            gutterTextArgb = gutterTextArgb,
                                            gutterDividerArgb = gutterDividerArgb,
                                            selectionHighlightArgb = selectionBgArgb,
                                            accentArgb = accentArgb,
                                            isDarkTheme = isDarkTheme,
                                        )
                                        setEditorReadOnly(!isLoadedEditable)
                                        setWordWrapEnabled(wordWrap)
                                        setLineNumbersEnabled(showLineNumbers)
                                        onUserTextEdited = { len, lines ->
                                            charCount = len
                                            totalLines = lines
                                            isDirty = true
                                            textRevision++
                                        }
                                        onCursorMoved = { line, col ->
                                            cursorLine = line
                                            cursorCol = col
                                        }
                                        editorHolder.view = this
                                        if (!initialTextAppliedToView) {
                                            setDocumentTextProgrammatically(initialLoadedText, 0, 0)
                                            initialTextAppliedToView = true
                                            textRevision++
                                        }
                                    }
                                },
                                update = { view ->
                                    editorHolder.view = view
                                    view.applyThemeColors(
                                        textColorArgb = textColorArgb,
                                        backgroundColorArgb = contentBgArgb,
                                        gutterBgArgb = gutterBgArgb,
                                        gutterTextArgb = gutterTextArgb,
                                        gutterDividerArgb = gutterDividerArgb,
                                        selectionHighlightArgb = selectionBgArgb,
                                        accentArgb = accentArgb,
                                        isDarkTheme = isDarkTheme,
                                    )
                                    view.setEditorReadOnly(!isLoadedEditable)
                                    view.setWordWrapEnabled(wordWrap)
                                    view.setLineNumbersEnabled(showLineNumbers)
                                    if (!initialTextAppliedToView) {
                                        view.setDocumentTextProgrammatically(initialLoadedText, 0, 0)
                                        initialTextAppliedToView = true
                                        textRevision++
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("editor_text_field"),
                            )
                        }
                    }
                }

                FluentHorizontalDivider()

                // 5. Status bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BasicText(
                        text = "行 $cursorLine, 列 $cursorCol",
                        style = typography.monoCaption.copy(color = colors.textPrimary),
                    )
                    BasicText(
                        text = "$totalLines 行 · $charCount 字符 · ${PathFormat.formatBytes(lastByteSize)}",
                        style = typography.monoCaption.copy(color = colors.textSecondary),
                    )
                    BasicText(
                        text = if (hasUtf8Bom) "UTF-8 (BOM) · ${lineEnding.label}" else "UTF-8 · ${lineEnding.label}",
                        style = typography.monoCaption.copy(color = colors.textSecondary),
                    )
                    if (backend.isPrivileged && !isReadOnlyMount) {
                        BasicText(
                            text = "原地 FD 安全保存（保留权限与 SELinux）",
                            style = typography.micro.copy(color = colors.accent),
                        )
                    } else if (backend.isRemote && !isReadOnlyMount) {
                        BasicText(
                            text = "远程流式写回 (${backend.badgeLabel})",
                            style = typography.micro.copy(color = colors.remoteBadgeFg),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f, fill = false))
                    val notice = statusNotice ?: if (effectiveDirty) "存在未保存修改" else "已就绪"
                    BasicText(
                        text = notice,
                        style = typography.caption.copy(
                            color = when {
                                notice.startsWith("保存失败") || notice.startsWith("格式化失败") -> colors.dangerFg
                                notice.startsWith("已保存") || notice.startsWith("已格式化") -> colors.accent
                                effectiveDirty -> colors.accent
                                else -> colors.textSecondary
                            },
                        ),
                        modifier = Modifier.testTag("editor_status_text"),
                    )
                }
            }
        }
    }

    if (showUnsavedConfirm) {
        FluentDialog(
            title = "存在未保存的修改",
            onDismissRequest = { showUnsavedConfirm = false },
            confirmLabel = "保存并关闭",
            confirmVariant = FluentButtonVariant.ACCENT,
            dismissLabel = "继续编辑",
            onConfirm = { performSave(closeAfter = true) },
        ) {
            BasicText(
                text = "“${entry.name}”的修改尚未保存。你可以立即保存，或者放弃本次更改直接关闭。",
                style = typography.body.copy(color = colors.textPrimary),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                FluentButton(
                    label = "放弃修改并关闭",
                    variant = FluentButtonVariant.DANGER,
                    onClick = {
                        showUnsavedConfirm = false
                        onDismiss()
                    },
                    modifier = Modifier.testTag("editor_discard_close_btn"),
                )
            }
        }
    }
}
