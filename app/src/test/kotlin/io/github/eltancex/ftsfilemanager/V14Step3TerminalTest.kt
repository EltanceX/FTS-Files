package io.github.eltancex.ftsfilemanager

import android.view.KeyEvent
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendKind
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendResolver
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionSpec
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyCommand
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyboardHandler
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
}
