package io.github.eltancex.ftsfilemanager.privileged

import android.content.Context
import androidx.annotation.Keep
import kotlin.system.exitProcess

/**
 * Shizuku UserService running under ADB shell (UID 2000) or Root context depending on Shizuku daemon.
 */
@Keep
class ShizukuFsService : PrivilegedFsBinder {
    @Keep
    constructor() : super(
        expectedCallerUid = null,
        requireRootUid = false,
        onDestroyRequested = { exitProcess(0) },
    )

    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super(
        expectedCallerUid = null,
        requireRootUid = false,
        onDestroyRequested = { exitProcess(0) },
    )
}
