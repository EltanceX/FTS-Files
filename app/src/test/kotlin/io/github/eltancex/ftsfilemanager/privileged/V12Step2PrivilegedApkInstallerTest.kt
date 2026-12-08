package io.github.eltancex.ftsfilemanager.privileged

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V12Step2PrivilegedApkInstallerTest {

    @Test
    fun buildInstallCommand_respectsFlagsAndUsesDirectCmdArray() {
        val defaultCmd = PrivilegedApkInstaller.buildInstallCommand(
            sizeBytes = 4_096_000L,
            options = ApkInstallOptions(),
        )
        assertEquals(
            listOf("/system/bin/cmd", "package", "install", "-r", "-t", "-S", "4096000"),
            defaultCmd,
        )

        val allFlagsCmd = PrivilegedApkInstaller.buildInstallCommand(
            sizeBytes = 1024L,
            options = ApkInstallOptions(
                replaceExisting = true,
                allowTest = true,
                allowDowngrade = true,
                grantPermissions = true,
            ),
        )
        assertEquals(
            listOf("/system/bin/cmd", "package", "install", "-r", "-t", "-d", "-g", "-S", "1024"),
            allFlagsCmd,
        )

        val pmFallback = PrivilegedApkInstaller.buildInstallCommand(
            sizeBytes = 512L,
            options = ApkInstallOptions(replaceExisting = false, allowTest = false),
            usePmFallback = true,
        )
        assertEquals(
            listOf("/system/bin/pm", "install", "-S", "512"),
            pmFallback,
        )
    }

    @Test
    fun parseInstallResult_handlesSuccessAndTranslatesKnownFailures() {
        val ok = PrivilegedApkInstaller.parseInstallResult(0, "Success\n")
        assertTrue(ok.success)
        assertEquals(0, ok.exitCode)
        assertEquals("安装成功", ok.summary)

        val sigConflict = PrivilegedApkInstaller.parseInstallResult(
            1,
            "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package signatures do not match newer version]",
        )
        assertFalse(sigConflict.success)
        assertTrue(sigConflict.summary.contains("签名冲突"))

        val downgrade = PrivilegedApkInstaller.parseInstallResult(
            1,
            "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]",
        )
        assertFalse(downgrade.success)
        assertTrue(downgrade.summary.contains("降级"))

        val testOnly = PrivilegedApkInstaller.parseInstallResult(
            1,
            "Failure [INSTALL_FAILED_TEST_ONLY]",
        )
        assertFalse(testOnly.success)
        assertTrue(testOnly.summary.contains("测试"))

        val parseErr = PrivilegedApkInstaller.parseInstallResult(
            1,
            "Failure [INSTALL_PARSE_FAILED_NO_CERTIFICATES: Failed collecting certificates]",
        )
        assertFalse(parseErr.success)
        assertTrue(parseErr.summary.contains("APK 解析失败"))
    }

    @Test
    fun reducePipeLine_tracksStreamingStagesLogsAndFinalResult() {
        var progress = ApkInstallProgress(stage = ApkInstallStage.PREPARING)
        progress = PrivilegedApkInstaller.reducePipeLine(progress, "STAGE:STREAMING")
        assertEquals(ApkInstallStage.STREAMING, progress.stage)

        progress = PrivilegedApkInstaller.reducePipeLine(progress, "PROGRESS:65536:131072")
        assertEquals(65536L, progress.bytesWritten)
        assertEquals(131072L, progress.totalBytes)

        progress = PrivilegedApkInstaller.reducePipeLine(progress, "STAGE:COMMITTING")
        assertEquals(ApkInstallStage.COMMITTING, progress.stage)

        progress = PrivilegedApkInstaller.reducePipeLine(progress, "LOG:Success")
        assertEquals(listOf("Success"), progress.logLines)

        progress = PrivilegedApkInstaller.reducePipeLine(progress, "RESULT:0:安装成功")
        assertEquals(ApkInstallStage.SUCCEEDED, progress.stage)
        val finalRes = progress.result
        assertNotNull(finalRes)
        assertTrue(finalRes!!.success)
        assertEquals("Success", finalRes.rawOutput)
    }

    @Test
    fun router_routesApkToPrivilegedInstallerOnlyInPrivilegedBackends() {
        val apkEntry = FsEntry(
            path = "/data/local/tmp/demo.apk",
            name = "demo.apk",
            kind = FsEntryKind.FILE,
            sizeBytes = 2_000_000L,
            modifiedLabel = "2026-12-08 19:00",
            modifiedEpochMs = 1_765_000_000_000L,
            typeLabel = "APK 安装包",
            posixMode = "-rw-r--r--",
            owner = "shell:shell",
            selinuxContext = "u:object_r:shell_data_file:s0",
        )
        assertTrue(BuiltInFileRouter.isApkFileName("Demo.APK"))
        assertFalse(BuiltInFileRouter.isApkFileName("demo.apks"))

        assertEquals(
            FileOpenAction.PRIVILEGED_APK_INSTALL,
            BuiltInFileRouter.resolveDefaultOpen(apkEntry, AccessBackend.ROOT, AppSettings()).action,
        )
        assertEquals(
            FileOpenAction.PRIVILEGED_APK_INSTALL,
            BuiltInFileRouter.resolveDefaultOpen(apkEntry, AccessBackend.SHIZUKU, AppSettings()).action,
        )
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(apkEntry, AccessBackend.ORDINARY, AppSettings()).action,
        )
    }
}
