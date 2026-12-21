package io.github.eltancex.ftsfilemanager.shortcut

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class ShortcutLaunchRequest(
    val path: String,
    val backend: AccessBackend,
    val isDirectory: Boolean,
    val autoOpenFile: Boolean,
    val nonce: Long = nextNonce(),
) {
    companion object {
        private val seq = AtomicLong(1L)
        fun nextNonce(): Long = seq.getAndIncrement()
    }
}

sealed interface ShortcutPinOutcome {
    data class Requested(
        val label: String,
        val showHyperOsPermissionHint: Boolean,
    ) : ShortcutPinOutcome

    data class Unsupported(val reason: String) : ShortcutPinOutcome
    data class Failed(val reason: String) : ShortcutPinOutcome
}

class DesktopShortcutPinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val label = intent?.getStringExtra(DesktopShortcutManager.EXTRA_PIN_CALLBACK_LABEL)
            ?.takeIf { it.isNotBlank() }
            ?: return
        DesktopShortcutManager.notifyPinnedConfirmed(label)
    }
}

/**
 * Manages Android Pinned Shortcuts (`ShortcutManagerCompat`) for files and folders while strictly
 * upholding FTS Files' Ordinary-First security boundary:
 * - Shortcuts ONLY store logical path + [AccessBackend] name + open mode inside an explicit
 *   in-app [MainActivity] intent; they NEVER leak `content://` URIs or privileged file descriptors
 *   to the system Launcher.
 * - Root / Shizuku / Remote targets re-enter FTS Files' explicit connection & authentication flow.
 */
object DesktopShortcutManager {
    const val ACTION_OPEN_SHORTCUT = "io.github.eltancex.ftsfilemanager.action.OPEN_SHORTCUT"
    const val EXTRA_SHORTCUT_PATH = "fts_shortcut_path"
    const val EXTRA_SHORTCUT_BACKEND = "fts_shortcut_backend"
    const val EXTRA_SHORTCUT_IS_DIRECTORY = "fts_shortcut_is_dir"
    const val EXTRA_SHORTCUT_AUTO_OPEN_FILE = "fts_shortcut_auto_open_file"
    const val EXTRA_PIN_CALLBACK_LABEL = "fts_shortcut_pin_callback_label"

    const val MAX_LABEL_LENGTH = 40

    @Volatile
    private var pinnedConfirmListener: ((String) -> Unit)? = null

    fun setPinnedConfirmListener(listener: ((String) -> Unit)?) {
        pinnedConfirmListener = listener
    }

    internal fun notifyPinnedConfirmed(label: String) {
        pinnedConfirmListener?.invoke(label)
    }

    fun sanitizeLabel(rawLabel: String, fallbackName: String): String {
        val cleaned = rawLabel
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace('\t', ' ')
            .trim()
        val chosen = if (cleaned.isNotEmpty()) cleaned else fallbackName.trim().ifEmpty { "FTS 快捷方式" }
        return if (chosen.length > MAX_LABEL_LENGTH) chosen.take(MAX_LABEL_LENGTH) else chosen
    }

    fun buildStableShortcutId(
        path: String,
        backend: AccessBackend,
        isDirectory: Boolean,
    ): String {
        val norm = PathFormat.normalizePosixPath(path)
        val kindTag = if (isDirectory) "dir" else "file"
        val raw = "${backend.name}|$kindTag|$norm"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = buildString(24) {
            for (i in 0 until 12) {
                val b = digest[i].toInt() and 0xFF
                append("0123456789abcdef"[b ushr 4])
                append("0123456789abcdef"[b and 0x0F])
            }
        }
        return "fts_sc_${kindTag}_$hex"
    }

    fun parseLaunchRequest(
        action: String?,
        rawPath: String?,
        rawBackend: String?,
        isDirectory: Boolean,
        autoOpenFile: Boolean,
    ): ShortcutLaunchRequest? {
        if (action != ACTION_OPEN_SHORTCUT) return null
        val trimmed = rawPath?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val normPath = PathFormat.normalizePosixPath(trimmed)
        val backend = rawBackend?.let { name ->
            AccessBackend.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        } ?: AccessBackend.ORDINARY
        return ShortcutLaunchRequest(
            path = normPath,
            backend = backend,
            isDirectory = isDirectory,
            autoOpenFile = if (isDirectory) false else autoOpenFile,
        )
    }

    fun extractLaunchRequest(intent: Intent?): ShortcutLaunchRequest? {
        if (intent == null) return null
        return parseLaunchRequest(
            action = intent.action,
            rawPath = intent.getStringExtra(EXTRA_SHORTCUT_PATH),
            rawBackend = intent.getStringExtra(EXTRA_SHORTCUT_BACKEND),
            isDirectory = intent.getBooleanExtra(EXTRA_SHORTCUT_IS_DIRECTORY, false),
            autoOpenFile = intent.getBooleanExtra(EXTRA_SHORTCUT_AUTO_OPEN_FILE, true),
        )
    }

    fun buildShortcutLaunchIntent(
        context: Context,
        path: String,
        backend: AccessBackend,
        isDirectory: Boolean,
        autoOpenFile: Boolean,
    ): Intent {
        val norm = PathFormat.normalizePosixPath(path)
        return Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_SHORTCUT
            putExtra(EXTRA_SHORTCUT_PATH, norm)
            putExtra(EXTRA_SHORTCUT_BACKEND, backend.name)
            putExtra(EXTRA_SHORTCUT_IS_DIRECTORY, isDirectory)
            putExtra(EXTRA_SHORTCUT_AUTO_OPEN_FILE, if (isDirectory) false else autoOpenFile)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }

    fun isXiaomiOrHyperOs(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
    ): Boolean {
        val combined = "$manufacturer $brand".lowercase(Locale.ROOT)
        return "xiaomi" in combined || "redmi" in combined || "poco" in combined
    }

    fun isPinShortcutSupported(context: Context): Boolean =
        runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(context) }.getOrDefault(false)

    fun requestPinShortcut(
        context: Context,
        entry: FsEntry,
        backend: AccessBackend,
        customLabel: String,
        autoOpenFile: Boolean,
        iconBitmap: Bitmap,
    ): ShortcutPinOutcome {
        if (!isPinShortcutSupported(context)) {
            return ShortcutPinOutcome.Unsupported("当前系统桌面不支持固定应用快捷方式")
        }
        val label = sanitizeLabel(customLabel, entry.name)
        val shortcutId = buildStableShortcutId(entry.path, backend, entry.isDirectory)
        val launchIntent = buildShortcutLaunchIntent(
            context = context,
            path = entry.path,
            backend = backend,
            isDirectory = entry.isDirectory,
            autoOpenFile = autoOpenFile,
        )

        val shortcutInfo = ShortcutInfoCompat.Builder(context, shortcutId)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(IconCompat.createWithAdaptiveBitmap(iconBitmap))
            .setIntent(launchIntent)
            .build()

        val callbackIntent = Intent(context, DesktopShortcutPinnedReceiver::class.java).apply {
            putExtra(EXTRA_PIN_CALLBACK_LABEL, label)
        }
        val callbackPendingIntent = PendingIntent.getBroadcast(
            context,
            shortcutId.hashCode(),
            callbackIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val accepted = runCatching {
            ShortcutManagerCompat.requestPinShortcut(
                context,
                shortcutInfo,
                callbackPendingIntent.intentSender,
            )
        }.getOrElse { err ->
            return ShortcutPinOutcome.Failed(err.message ?: "无法请求创建桌面快捷方式")
        }

        return if (accepted) {
            ShortcutPinOutcome.Requested(
                label = label,
                showHyperOsPermissionHint = isXiaomiOrHyperOs(),
            )
        } else {
            ShortcutPinOutcome.Failed("系统桌面拒绝了固定快捷方式请求，请检查应用「桌面快捷方式」权限")
        }
    }

    /**
     * Opens Xiaomi/HyperOS permission editor (where "桌面快捷方式" lives) if available,
     * falling back cleanly to standard Android Application Details settings.
     */
    fun openShortcutPermissionSettings(context: Context): Boolean {
        val pkg = context.packageName
        if (isXiaomiOrHyperOs()) {
            val miuiIntent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                putExtra("extra_pkgname", pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(miuiIntent) }.isSuccess) {
                return true
            }
        }
        val appDetails = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", pkg, null),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(appDetails) }.isSuccess
    }
}
