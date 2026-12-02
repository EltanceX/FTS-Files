package io.github.eltancex.ftsfilemanager.privileged

import android.content.Intent
import android.os.IBinder
import com.topjohnwu.superuser.ipc.RootService

class RootFsService : RootService() {
    private var binder: PrivilegedFsBinder? = null

    override fun onBind(intent: Intent): IBinder {
        val instance = PrivilegedFsBinder(
            expectedCallerUid = applicationInfo.uid,
            requireRootUid = true,
        )
        binder = instance
        return instance
    }

    override fun onDestroy() {
        binder = null
        super.onDestroy()
    }
}
