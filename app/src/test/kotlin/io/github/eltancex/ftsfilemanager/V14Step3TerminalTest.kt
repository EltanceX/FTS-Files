package io.github.eltancex.ftsfilemanager

import android.view.KeyEvent
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendKind
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendResolver
import io.github.eltancex.ftsfilemanager.terminal.TerminalColorPalette
import io.github.eltancex.ftsfilemanager.terminal.TerminalLineBuffer
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionSpec
import io.github.eltancex.ftsfilemanager.terminal.TerminalSpecialKey
import io.github.eltancex.ftsfilemanager.terminal.TerminalViewportFrame
import io.github.eltancex.ftsfilemanager.terminal.VtKeyEncoder
import io.github.eltancex.ftsfilemanager.terminal.VtTerminalEmulator
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyCommand
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyboardHandler
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class V14Step3TerminalTest {

    @Test
    fun backendResolverEnforcesOrdinaryFirstAndMapsSftpToSsh() {
        // 1. Ordinary local directory
        val ord = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = "/storage/emulated/0/Download",
            tabBackend = AccessBackend.ORDINARY,
            rootConnected = true,
            shizukuConnected = true,
        )
        assertEquals(TerminalBackendKind.LOCAL_ORDINARY, ord.backendKind)
        assertEquals("/storage/emulated/0/Download", ord.workingDirectory)
        assertNull(ord.remoteProfileId)

        // 2. Root tab when Root IS connected -> PRIVILEGED_ROOT
        val rootConn = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = "/data/local/tmp",
            tabBackend = AccessBackend.ROOT,
            rootConnected = true,
            shizukuConnected = false,
        )
        assertEquals(TerminalBackendKind.PRIVILEGED_ROOT, rootConn.backendKind)
        assertEquals("/data/local/tmp", rootConn.workingDirectory)

        // 3. Root tab when Root is NOT connected -> strictly falls back to LOCAL_ORDINARY (never auto-elevates)
        val rootDisconn = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = "/data/local/tmp",
            tabBackend = AccessBackend.ROOT,
            rootConnected = false,
            shizukuConnected = false,
        )
        assertEquals(TerminalBackendKind.LOCAL_ORDINARY, rootDisconn.backendKind)
        assertEquals("/storage/emulated/0", rootDisconn.workingDirectory)

        // 4. Shizuku tab connected vs disconnected
        val shizukuConn = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = "/storage/emulated/0/Android/data",
            tabBackend = AccessBackend.SHIZUKU,
            rootConnected = false,
            shizukuConnected = true,
        )
        assertEquals(TerminalBackendKind.PRIVILEGED_SHIZUKU, shizukuConn.backendKind)
        assertEquals("/storage/emulated/0/Android/data", shizukuConn.workingDirectory)

        val shizukuDisconn = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = "/storage/emulated/0/Android/data",
            tabBackend = AccessBackend.SHIZUKU,
            rootConnected = false,
            shizukuConnected = false,
        )
        assertEquals(TerminalBackendKind.LOCAL_ORDINARY, shizukuDisconn.backendKind)

        // 5. SFTP tab maps directly to REMOTE_SSH with extracted POSIX path
        val ssh = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = "sftp://prof-dev/home/alice/projects/app",
            tabBackend = AccessBackend.SFTP,
            rootConnected = false,
            shizukuConnected = false,
            remoteProfileName = "SFTPGo",
        )
        assertEquals(TerminalBackendKind.REMOTE_SSH, ssh.backendKind)
        assertEquals("prof-dev", ssh.remoteProfileId)
        assertEquals("/home/alice/projects/app", ssh.workingDirectory)
        assertEquals("SFTPGo", ssh.remoteDisplayName)

        // 6. SMB / FTP tabs safely use local ordinary fallback cwd
        val smb = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = "smb://nas-1/share/docs",
            tabBackend = AccessBackend.SMB,
            rootConnected = false,
            shizukuConnected = false,
        )
        assertEquals(TerminalBackendKind.LOCAL_ORDINARY, smb.backendKind)
        assertEquals("/storage/emulated/0", smb.workingDirectory)
    }

    @Test
    fun ansiStripperAndTitleFormattingAreClean() {
        val raw = "\u001B]0;title\u0007\u001B[1;32mhello\u001B[0m world\r\n"
        assertEquals("hello world\r\n", TerminalBackendResolver.stripAnsiForTranscript(raw))

        assertEquals("/", TerminalBackendResolver.extractSftpRemotePosixPath("sftp://p1/"))
        assertEquals("/var/log", TerminalBackendResolver.extractSftpRemotePosixPath("sftp://p1/var/log/"))

        val title1 = TerminalBackendResolver.buildSessionTitle(
            TerminalSessionSpec(TerminalBackendKind.LOCAL_ORDINARY, "/storage/emulated/0/Download"),
            index = 1,
        )
        assertEquals("SH · Download", title1)

        val title2 = TerminalBackendResolver.buildSessionTitle(
            TerminalSessionSpec(TerminalBackendKind.REMOTE_SSH, "/home", remoteProfileId = "p1", remoteDisplayName = "BuildBox"),
            index = 2,
        )
        assertEquals("SSH · BuildBox #2", title2)
    }

    @Test
    fun keyboardShortcutsResolveTerminalWithoutBreakingNewTab() {
        // Ctrl+` opens terminal
        assertEquals(
            ExplorerKeyCommand.OpenTerminal,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_GRAVE,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )

        // Ctrl+Shift+T opens terminal
        assertEquals(
            ExplorerKeyCommand.OpenTerminal,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_T,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )

        // Plain Ctrl+T still opens a new Explorer tab
        assertEquals(
            ExplorerKeyCommand.NewTab,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_T,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
    }

    @Test
    fun vtEmulatorParsesAnsi256TrueColorAltScreenUtf8AndPreservesBottomOnResize() {
        val responses = mutableListOf<String>()
        val em = VtTerminalEmulator(
            initialCols = 40,
            initialRows = 5,
            onSendResponse = { bytes -> responses.add(String(bytes, StandardCharsets.US_ASCII)) },
        )

        // 1. ANSI SGR bold + 256-color + TrueColor + split multi-byte UTF-8 CJK across chunks
        val utf8Sample = "\u001B[1;32mOK\u001B[38;5;196m!\u001B[38;2;10;20;30mX\u001B[0m 中文"
        val utf8Bytes = utf8Sample.toByteArray(StandardCharsets.UTF_8)
        // Feed split right in the middle of a 3-byte Chinese UTF-8 sequence
        val splitIdx = utf8Bytes.size - 2
        em.feed(utf8Bytes, 0, splitIdx)
        em.feed(utf8Bytes, splitIdx, utf8Bytes.size - splitIdx)

        val frame = TerminalViewportFrame()
        em.copyViewportInto(frame, scrollOffsetLines = 0)
        val line0 = frame.lines[0]
        assertEquals("OK!X 中文", line0.toPlainStringTrimmed())
        assertEquals(TerminalColorPalette.ANSI_256[10], line0.fgColors[0]) // bold green -> bright green
        assertEquals(TerminalColorPalette.ANSI_256[196], line0.fgColors[2]) // 256-color index 196
        assertEquals(0xFF0A141E.toInt(), line0.fgColors[3]) // TrueColor RGB(10,20,30)
        assertEquals(2.toByte(), line0.widths[5]) // '中' occupies 2 cells
        assertEquals(0.toByte(), line0.widths[6]) // continuation cell

        // 2. DSR cursor position report (CSI 6 n)
        em.feed("\u001B[6n".toByteArray(StandardCharsets.US_ASCII))
        assertTrue("Expected DSR response", responses.last().startsWith("\u001B[1;"))

        // 3. Alternate screen (?1049h -> top-like UI -> ?1049l restores primary screen)
        em.feed("\u001B[?1049h\u001B[2J\u001B[HALT_SCREEN_TOP".toByteArray(StandardCharsets.UTF_8))
        assertTrue(em.dumpVisibleScreenText().contains("ALT_SCREEN_TOP"))
        em.feed("\u001B[?1049l".toByteArray(StandardCharsets.UTF_8))
        assertTrue(em.dumpVisibleScreenText().contains("OK!X 中文"))
        assertFalse(em.dumpVisibleScreenText().contains("ALT_SCREEN_TOP"))

        // 4. Push 10 lines -> scrollback accumulates -> shrink resize keeps bottom prompt visible -> grow restores history
        val linesScript = (1..10).joinToString("") { "\r\nLINE_$it" }
        em.feed(linesScript.toByteArray(StandardCharsets.UTF_8))
        assertTrue(em.getScrollbackCount() >= 6)
        assertTrue(em.dumpVisibleScreenText().contains("LINE_10"))

        em.resize(40, 3)
        assertTrue("Bottom line must stay visible when keyboard shrinks viewport", em.dumpVisibleScreenText().contains("LINE_10"))
        val sbAfterShrink = em.getScrollbackCount()
        em.resize(40, 5)
        assertTrue("Growing viewport back should pull lines from scrollback", em.getScrollbackCount() < sbAfterShrink)
        assertTrue(em.dumpVisibleScreenText().contains("LINE_10"))

        // 5. Text extraction over scrollback + screen
        val extracted = em.extractSelectedText(0, 0, 0, 10)
        assertEquals("OK!X 中文", extracted)
        assertEquals(TerminalLineBuffer.SPACE_CP, ' '.code)
    }

    @Test
    fun vtKeyEncoderHandlesCtrlAltAppCursorAndBracketedPaste() {
        assertArrayEquals(byteArrayOf(0x03), VtKeyEncoder.encodeCodePoint('c'.code, VtKeyEncoder.MOD_CTRL))
        assertArrayEquals(byteArrayOf(0x1B, 'b'.code.toByte()), VtKeyEncoder.encodeCodePoint('b'.code, VtKeyEncoder.MOD_ALT))
        assertArrayEquals(
            "\u001B[A".toByteArray(StandardCharsets.US_ASCII),
            VtKeyEncoder.encodeSpecialKey(TerminalSpecialKey.UP, applicationCursorKeys = false),
        )
        assertArrayEquals(
            "\u001BOA".toByteArray(StandardCharsets.US_ASCII),
            VtKeyEncoder.encodeSpecialKey(TerminalSpecialKey.UP, applicationCursorKeys = true),
        )
        assertArrayEquals(
            "\u001B[200~ls -la\r\u001B[201~".toByteArray(StandardCharsets.UTF_8),
            VtKeyEncoder.encodePaste("ls -la\n", bracketedPasteMode = true),
        )
    }
}
