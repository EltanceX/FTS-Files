package io.github.eltancex.ftsfilemanager.nativebridge

import android.content.Context
import android.os.Build
import android.os.Environment

data class CapabilitySnapshot(
    val sdkInt: Int,
    val release: String,
    val primaryAbi: String,
    val allFilesAccessGranted: Boolean,
    val nativeProbeSummary: String,
    val appFilesDir: String,
)

object NativeProbe {
    private val loadResult: Result<Unit> = runCatching {
        System.loadLibrary("fts_native_core")
    }

    private external fun probeSummaryNative(): String

    fun collect(context: Context): CapabilitySnapshot {
        val allFilesGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        val nativeSummary = loadResult.fold(
            onSuccess = {
                runCatching { probeSummaryNative() }.getOrElse { "jni-error: ${it.message}" }
            },
            onFailure = { "load-failed: ${it.message}" },
        )
        return CapabilitySnapshot(
            sdkInt = Build.VERSION.SDK_INT,
            release = Build.VERSION.RELEASE ?: "unknown",
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            allFilesAccessGranted = allFilesGranted,
            nativeProbeSummary = nativeSummary,
            appFilesDir = context.filesDir.absolutePath,
        )
    }
}
