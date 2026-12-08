package io.github.eltancex.ftsfilemanager.privileged

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.devtools.ApkInspector
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream

@RunWith(AndroidJUnit4::class)
class V12Step2ApkInstallDeviceTest {

    private fun ensureRootConnected(mgr: PrivilegedBackendManager) {
        if (!mgr.state.value.root.isConnected) {
            mgr.connectRoot()
            val deadline = SystemClock.elapsedRealtime() + 15_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                val phase = mgr.state.value.root.phase
                if (phase == ConnectionPhase.CONNECTED) break
                if (phase == ConnectionPhase.ERROR) {
                    error("Root connect failed: ${mgr.state.value.root.message}")
                }
                SystemClock.sleep(100)
            }
        }
        assertTrue("Root must be connected for Step 2 device test", mgr.state.value.root.isConnected)
    }

    @Test
    fun rootPrivilegedApkInspectAndStreamingInstallPipeWorkFromRestrictedTmpPath() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val mgr = PrivilegedBackendManager.getShared(ctx)
        ensureRootConnected(mgr)

        val rootOps = BackendAwareOpsProvider(mgr).resolveAdapter(AccessBackend.ROOT, AccessBackend.ROOT)
        val selfApkPath = ctx.applicationInfo.sourceDir
        assertTrue("Self APK must exist at $selfApkPath", File(selfApkPath).isFile)

        // 1. Copy own APK into /data/local/tmp (restricted directory) via Root FD pipe and inspect via inspectViaOps!
        val restrictedCopy = "/data/local/tmp/fts_step2_inspect_probe.apk"
        val invalidApk = "/data/local/tmp/fts_step2_invalid_probe.apk"
        try {
            FileInputStream(selfApkPath).use { input ->
                rootOps.openOutputStream(restrictedCopy).use { out ->
                    input.copyTo(out, 64 * 1024)
                }
            }
            val deepInfo = ApkInspector.inspectViaOps(
                context = ctx,
                apkPath = restrictedCopy,
                sizeBytes = rootOps.fileSizeNoFollow(restrictedCopy),
                backend = AccessBackend.ROOT,
                ops = rootOps,
            )
            assertNotNull("ApkInspector.inspectViaOps must parse privileged APK", deepInfo)
            assertEquals(ctx.packageName, deepInfo!!.packageName)
            assertTrue("Must detect arm64-v8a ABI", deepInfo.nativeAbis.contains("arm64-v8a"))
            assertNotNull("Must detect signing SHA-256", deepInfo.signingSha256)

            // 2. Stream a dummy APK from /data/local/tmp through AIDL installApkToPipe -> cmd package install -S <size>
            //    and confirm PackageInstaller receives the stream (returns INSTALL_PARSE_FAILED / Failure, NOT Permission Denial!)
            rootOps.openOutputStream(invalidApk).use { out ->
                out.write(ByteArray(4096) { 0x5A })
            }
            val stages = mutableListOf<ApkInstallStage>()
            val result = mgr.installApkViaBackend(
                backend = AccessBackend.ROOT,
                apkPath = invalidApk,
                options = ApkInstallOptions(replaceExisting = true, allowTest = true),
                onProgress = { snap -> stages += snap.stage },
            )
            assertFalse("Invalid dummy APK must fail cleanly", result.success)
            assertTrue("Must emit STREAMING stage: $stages", ApkInstallStage.STREAMING in stages)
            assertTrue("Must emit COMMITTING stage: $stages", ApkInstallStage.COMMITTING in stages)
            assertFalse(
                "Must NOT fail due to SELinux/Permission Denial on /data/local/tmp: ${result.rawOutput}",
                result.rawOutput.contains("Permission Denial", ignoreCase = true) ||
                    result.rawOutput.contains("No such file", ignoreCase = true),
            )
        } finally {
            rootOps.unlinkSingle(restrictedCopy)
            rootOps.unlinkSingle(invalidApk)
        }
    }
}
