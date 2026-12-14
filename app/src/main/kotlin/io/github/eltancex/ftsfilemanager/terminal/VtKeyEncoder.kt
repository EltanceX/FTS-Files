package io.github.eltancex.ftsfilemanager.terminal

import android.view.KeyCharacterMap
import android.view.KeyEvent
import java.nio.charset.StandardCharsets

enum class TerminalSpecialKey {
    ENTER,
    TAB,
    BACKSPACE,
    ESCAPE,
    UP,
    DOWN,
    LEFT,
    RIGHT,
    HOME,
    END,
    INSERT,
    DELETE,
    PAGE_UP,
    PAGE_DOWN,
    F1,
    F2,
    F3,
    F4,
    F5,
    F6,
    F7,
    F8,
    F9,
    F10,
    F11,
    F12,
}

/**
 * Encodes special keys, modifier combinations, Android hardware KeyEvents, and bracketed paste
 * into standard xterm-256color / VT220 byte sequences.
 */
object VtKeyEncoder {
    const val MOD_SHIFT = 1
    const val MOD_ALT = 2
    const val MOD_CTRL = 4

    fun encodeSpecialKey(
        key: TerminalSpecialKey,
        modifiers: Int = 0,
        applicationCursorKeys: Boolean = false,
    ): ByteArray {
        val xtermMod = xtermModifierParam(modifiers)
        val hasMod = xtermMod > 1

        return when (key) {
            TerminalSpecialKey.ENTER -> {
                if ((modifiers and MOD_ALT) != 0) byteArrayOf(0x1B, 0x0D) else byteArrayOf(0x0D)
            }
            TerminalSpecialKey.TAB -> {
                when {
                    (modifiers and MOD_SHIFT) != 0 -> "\u001B[Z".toByteArray(StandardCharsets.US_ASCII)
                    (modifiers and MOD_ALT) != 0 -> byteArrayOf(0x1B, 0x09)
                    else -> byteArrayOf(0x09)
                }
            }
            TerminalSpecialKey.BACKSPACE -> {
                when {
                    (modifiers and MOD_ALT) != 0 -> byteArrayOf(0x1B, 0x7F)
                    (modifiers and MOD_CTRL) != 0 -> byteArrayOf(0x08)
                    else -> byteArrayOf(0x7F)
                }
            }
            TerminalSpecialKey.ESCAPE -> byteArrayOf(0x1B)
            TerminalSpecialKey.UP -> encodeCursorKey('A', xtermMod, hasMod, applicationCursorKeys)
            TerminalSpecialKey.DOWN -> encodeCursorKey('B', xtermMod, hasMod, applicationCursorKeys)
            TerminalSpecialKey.RIGHT -> encodeCursorKey('C', xtermMod, hasMod, applicationCursorKeys)
            TerminalSpecialKey.LEFT -> encodeCursorKey('D', xtermMod, hasMod, applicationCursorKeys)
            TerminalSpecialKey.HOME -> encodeCursorKey('H', xtermMod, hasMod, applicationCursorKeys)
            TerminalSpecialKey.END -> encodeCursorKey('F', xtermMod, hasMod, applicationCursorKeys)
            TerminalSpecialKey.INSERT -> encodeTildeKey(2, xtermMod, hasMod)
            TerminalSpecialKey.DELETE -> encodeTildeKey(3, xtermMod, hasMod)
            TerminalSpecialKey.PAGE_UP -> encodeTildeKey(5, xtermMod, hasMod)
            TerminalSpecialKey.PAGE_DOWN -> encodeTildeKey(6, xtermMod, hasMod)
            TerminalSpecialKey.F1 -> encodeSs3FunctionKey('P', xtermMod, hasMod)
            TerminalSpecialKey.F2 -> encodeSs3FunctionKey('Q', xtermMod, hasMod)
            TerminalSpecialKey.F3 -> encodeSs3FunctionKey('R', xtermMod, hasMod)
            TerminalSpecialKey.F4 -> encodeSs3FunctionKey('S', xtermMod, hasMod)
            TerminalSpecialKey.F5 -> encodeTildeKey(15, xtermMod, hasMod)
            TerminalSpecialKey.F6 -> encodeTildeKey(17, xtermMod, hasMod)
            TerminalSpecialKey.F7 -> encodeTildeKey(18, xtermMod, hasMod)
            TerminalSpecialKey.F8 -> encodeTildeKey(19, xtermMod, hasMod)
            TerminalSpecialKey.F9 -> encodeTildeKey(20, xtermMod, hasMod)
            TerminalSpecialKey.F10 -> encodeTildeKey(21, xtermMod, hasMod)
            TerminalSpecialKey.F11 -> encodeTildeKey(23, xtermMod, hasMod)
            TerminalSpecialKey.F12 -> encodeTildeKey(24, xtermMod, hasMod)
        }
    }

    fun encodeCodePoint(codePoint: Int, modifiers: Int = 0): ByteArray {
        val ctrl = (modifiers and MOD_CTRL) != 0
        val alt = (modifiers and MOD_ALT) != 0

        val baseBytes: ByteArray = if (ctrl) {
            val ctrlByte = mapCtrlByte(codePoint)
            if (ctrlByte != null) {
                byteArrayOf(ctrlByte)
            } else {
                String(Character.toChars(codePoint)).toByteArray(StandardCharsets.UTF_8)
            }
        } else {
            String(Character.toChars(codePoint)).toByteArray(StandardCharsets.UTF_8)
        }

        if (!alt) return baseBytes
        return ByteArray(baseBytes.size + 1).apply {
            this[0] = 0x1B
            System.arraycopy(baseBytes, 0, this, 1, baseBytes.size)
        }
    }

    fun encodeCommittedText(text: String, stickyModifiers: Int = 0): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        if (stickyModifiers == 0) {
            return text.replace("\r\n", "\r").replace('\n', '\r')
                .toByteArray(StandardCharsets.UTF_8)
        }
        // Apply sticky Ctrl/Alt to the first code point, then emit remaining characters verbatim.
        val firstCp = text.codePointAt(0)
        val firstLen = Character.charCount(firstCp)
        val firstBytes = encodeCodePoint(firstCp, stickyModifiers)
        if (firstLen >= text.length) return firstBytes
        val restBytes = text.substring(firstLen)
            .replace("\r\n", "\r")
            .replace('\n', '\r')
            .toByteArray(StandardCharsets.UTF_8)
        return ByteArray(firstBytes.size + restBytes.size).apply {
            System.arraycopy(firstBytes, 0, this, 0, firstBytes.size)
            System.arraycopy(restBytes, 0, this, firstBytes.size, restBytes.size)
        }
    }

    fun encodePaste(text: String, bracketedPasteMode: Boolean): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        val normalized = text.replace("\r\n", "\r").replace('\n', '\r')
        val body = normalized.toByteArray(StandardCharsets.UTF_8)
        if (!bracketedPasteMode) return body
        val prefix = "\u001B[200~".toByteArray(StandardCharsets.US_ASCII)
        val suffix = "\u001B[201~".toByteArray(StandardCharsets.US_ASCII)
        return ByteArray(prefix.size + body.size + suffix.size).apply {
            System.arraycopy(prefix, 0, this, 0, prefix.size)
            System.arraycopy(body, 0, this, prefix.size, body.size)
            System.arraycopy(suffix, 0, this, prefix.size + body.size, suffix.size)
        }
    }

    fun encodeAndroidKeyEvent(
        event: KeyEvent,
        stickyModifiers: Int = 0,
        applicationCursorKeys: Boolean = false,
    ): ByteArray? {
        var mods = stickyModifiers
        if (event.isShiftPressed) mods = mods or MOD_SHIFT
        if (event.isAltPressed) mods = mods or MOD_ALT
        if (event.isCtrlPressed) mods = mods or MOD_CTRL

        val special = when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> TerminalSpecialKey.ENTER
            KeyEvent.KEYCODE_TAB -> TerminalSpecialKey.TAB
            KeyEvent.KEYCODE_DEL -> TerminalSpecialKey.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> TerminalSpecialKey.DELETE
            KeyEvent.KEYCODE_ESCAPE -> TerminalSpecialKey.ESCAPE
            KeyEvent.KEYCODE_DPAD_UP -> TerminalSpecialKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> TerminalSpecialKey.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> TerminalSpecialKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> TerminalSpecialKey.RIGHT
            KeyEvent.KEYCODE_MOVE_HOME -> TerminalSpecialKey.HOME
            KeyEvent.KEYCODE_MOVE_END -> TerminalSpecialKey.END
            KeyEvent.KEYCODE_INSERT -> TerminalSpecialKey.INSERT
            KeyEvent.KEYCODE_PAGE_UP -> TerminalSpecialKey.PAGE_UP
            KeyEvent.KEYCODE_PAGE_DOWN -> TerminalSpecialKey.PAGE_DOWN
            KeyEvent.KEYCODE_F1 -> TerminalSpecialKey.F1
            KeyEvent.KEYCODE_F2 -> TerminalSpecialKey.F2
            KeyEvent.KEYCODE_F3 -> TerminalSpecialKey.F3
            KeyEvent.KEYCODE_F4 -> TerminalSpecialKey.F4
            KeyEvent.KEYCODE_F5 -> TerminalSpecialKey.F5
            KeyEvent.KEYCODE_F6 -> TerminalSpecialKey.F6
            KeyEvent.KEYCODE_F7 -> TerminalSpecialKey.F7
            KeyEvent.KEYCODE_F8 -> TerminalSpecialKey.F8
            KeyEvent.KEYCODE_F9 -> TerminalSpecialKey.F9
            KeyEvent.KEYCODE_F10 -> TerminalSpecialKey.F10
            KeyEvent.KEYCODE_F11 -> TerminalSpecialKey.F11
            KeyEvent.KEYCODE_F12 -> TerminalSpecialKey.F12
            else -> null
        }
        if (special != null) {
            return encodeSpecialKey(special, mods, applicationCursorKeys)
        }

        // Ignore pure modifier presses
        if (KeyEvent.isModifierKey(event.keyCode)) return null

        // Strip Ctrl/Alt meta bits when retrieving base Unicode character so Ctrl+C yields 'c'
        val metaWithoutCtrlAlt = event.metaState and
            (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv()
        val unicode = event.getUnicodeChar(metaWithoutCtrlAlt)
        if (unicode != 0 && (unicode and KeyCharacterMap.COMBINING_ACCENT) == 0) {
            val cp = unicode and KeyCharacterMap.COMBINING_ACCENT_MASK
            if (cp > 0) {
                return encodeCodePoint(cp, mods)
            }
        }
        return null
    }

    private fun mapCtrlByte(codePoint: Int): Byte? {
        return when {
            codePoint in 'a'.code..'z'.code -> (codePoint - 'a'.code + 1).toByte()
            codePoint in 'A'.code..'Z'.code -> (codePoint - 'A'.code + 1).toByte()
            codePoint == ' '.code || codePoint == '@'.code || codePoint == '2'.code -> 0x00.toByte()
            codePoint == '['.code || codePoint == '3'.code -> 0x1B.toByte()
            codePoint == '\\'.code || codePoint == '4'.code -> 0x1C.toByte()
            codePoint == ']'.code || codePoint == '5'.code -> 0x1D.toByte()
            codePoint == '^'.code || codePoint == '6'.code -> 0x1E.toByte()
            codePoint == '_'.code || codePoint == '/'.code || codePoint == '7'.code -> 0x1F.toByte()
            codePoint == '?'.code || codePoint == '8'.code -> 0x7F.toByte()
            else -> null
        }
    }

    private fun xtermModifierParam(modifiers: Int): Int {
        var param = 1
        if ((modifiers and MOD_SHIFT) != 0) param += 1
        if ((modifiers and MOD_ALT) != 0) param += 2
        if ((modifiers and MOD_CTRL) != 0) param += 4
        return param
    }

    private fun encodeCursorKey(
        finalChar: Char,
        xtermMod: Int,
        hasMod: Boolean,
        appCursor: Boolean,
    ): ByteArray {
        val seq = when {
            hasMod -> "\u001B[1;$xtermMod$finalChar"
            appCursor -> "\u001BO$finalChar"
            else -> "\u001B[$finalChar"
        }
        return seq.toByteArray(StandardCharsets.US_ASCII)
    }

    private fun encodeSs3FunctionKey(finalChar: Char, xtermMod: Int, hasMod: Boolean): ByteArray {
        val seq = if (hasMod) "\u001B[1;$xtermMod$finalChar" else "\u001BO$finalChar"
        return seq.toByteArray(StandardCharsets.US_ASCII)
    }

    private fun encodeTildeKey(code: Int, xtermMod: Int, hasMod: Boolean): ByteArray {
        val seq = if (hasMod) "\u001B[$code;$xtermMod~" else "\u001B[$code~"
        return seq.toByteArray(StandardCharsets.US_ASCII)
    }
}
