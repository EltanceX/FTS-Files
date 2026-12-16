package io.github.eltancex.ftsfilemanager.open

import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerDialogState
import io.github.eltancex.ftsfilemanager.ui.explorer.PaneId
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.VfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class V12Step3OpenWithDefaultsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun fakeFile(name: String, sizeBytes: Long = 1024L): FsEntry = FsEntry(
        path = "/storage/emulated/0/$name",
        name = name,
        kind = FsEntryKind.FILE,
        sizeBytes = sizeBytes,
        modifiedEpochMs = 1_700_000_000_000L,
        modifiedLabel = "2026-12-08 20:00",
        typeLabel = "文件",
        posixMode = "-rw-r--r--",
        owner = "10234:10234",
        selinuxContext = "u:object_r:fuse:s0",
    )

    @Test
    fun fileTypeRuleKeyNormalizesCompoundExtensionsAndRejectsExtensionless() {
        assertEquals("pdf", BuiltInFileRouter.fileTypeRuleKey("Report.PDF"))
        assertEquals("md", BuiltInFileRouter.fileTypeRuleKey("README.md"))
        assertEquals("tar.gz", BuiltInFileRouter.fileTypeRuleKey("backup.2026.TAR.GZ"))
        assertEquals("tar.xz", BuiltInFileRouter.fileTypeRuleKey("rootfs.tar.xz"))
        assertNull(BuiltInFileRouter.fileTypeRuleKey("Makefile"))
        assertNull(BuiltInFileRouter.fileTypeRuleKey(".bashrc"))
        assertNull(BuiltInFileRouter.fileTypeRuleKey("trailingdot."))
        assertEquals(".pdf", BuiltInFileRouter.formatRuleKeyLabel("PDF"))
        assertEquals(".tar.gz", BuiltInFileRouter.formatRuleKeyLabel(".tar.gz"))
    }

    @Test
    fun defaultOpenRulesPersistReloadAndSkipMalformedEntries() {
        val dir = tmp.newFolder("open_rules_store")
        val repo1 = AppSettingsRepository(dir)
        val extRule = DefaultOpenTarget.ExternalApp(
            packageName = "com.example.reader",
            activityName = "com.example.reader.PdfActivity",
            appLabel = "Example PDF Reader",
            mimeOverride = "application/pdf",
        )
        val builtInRule = DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.READ_ONLY_VIEWER)

        repo1.update {
            it.copy(
                defaultOpenRules = mapOf(
                    "PDF" to extRule,
                    ".md" to builtInRule,
                ),
            )
        }

        val repo2 = AppSettingsRepository(dir)
        val rules = repo2.current.defaultOpenRules
        assertEquals(2, rules.size)
        assertEquals(extRule, rules["pdf"])
        assertEquals(builtInRule, rules["md"])

        // Corrupt one rule entry inside JSON and verify valid entries still load cleanly
        val settingsFile = File(dir, "fts_settings.json")
        settingsFile.writeText(
            """{"themePreference":"dark","defaultOpenRules":{"pdf":{"kind":"external","packageName":"com.a","activityName":"com.a.Main","appLabel":"App A"},"bad":{"kind":"unknown"},"emptyExt":{"kind":"external","packageName":""}}}""",
        )
        val repo3 = AppSettingsRepository(dir)
        assertEquals(1, repo3.current.defaultOpenRules.size)
        assertEquals("App A", (repo3.current.defaultOpenRules["pdf"] as DefaultOpenTarget.ExternalApp).appLabel)
    }

    @Test
    fun perTypeDefaultRuleOverridesGlobalSettingsAndPreservesSizeSafety() {
        val extMdApp = DefaultOpenTarget.ExternalApp(
            packageName = "md.obsidian",
            activityName = "md.obsidian.MainActivity",
            appLabel = "Obsidian",
        )
        // Even though global openTextWithBuiltInEditor=true, per-type rule for .md wins on Ordinary
        val settingsExt = AppSettings(
            openTextWithBuiltInEditor = true,
            defaultOpenRules = mapOf("md" to extMdApp),
        )
        val decisionExt = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("notes.md", 2048L),
            backend = AccessBackend.ORDINARY,
            settings = settingsExt,
        )
        assertEquals(FileOpenAction.EXTERNAL_COMPONENT, decisionExt.action)
        assertEquals(extMdApp, decisionExt.externalTarget)
        assertEquals("md", decisionExt.matchedRuleKey)

        // Built-in rule overrides global openTextWithBuiltInEditor=false
        val settingsBuiltIn = AppSettings(
            openTextWithBuiltInEditor = false,
            maxInlineTextEditBytes = 1024L,
            defaultOpenRules = mapOf("txt" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.TEXT_EDITOR)),
        )
        val smallDecision = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("todo.txt", 512L),
            backend = AccessBackend.ORDINARY,
            settings = settingsBuiltIn,
        )
        assertEquals(FileOpenAction.TEXT_EDITOR, smallDecision.action)

        // Oversized text file still safely degrades to READ_ONLY_VIEWER
        val hugeDecision = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("huge.txt", 8192L),
            backend = AccessBackend.ORDINARY,
            settings = settingsBuiltIn,
        )
        assertEquals(FileOpenAction.READ_ONLY_VIEWER, hugeDecision.action)
        assertNotNull(hugeDecision.notice)
    }

    @Test
    fun externalAppDefaultRuleNeverLeaksOnPrivilegedBackends() {
        val extRule = DefaultOpenTarget.ExternalApp(
            packageName = "com.example.viewer",
            activityName = "com.example.viewer.OpenActivity",
            appLabel = "Viewer",
        )
        val settings = AppSettings(
            defaultOpenRules = mapOf(
                "apk" to extRule,
                "png" to extRule,
                "conf" to extRule,
                "bin" to extRule,
            ),
        )

        // Ordinary uses direct external component
        assertEquals(
            FileOpenAction.EXTERNAL_COMPONENT,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("test.bin"), AccessBackend.ORDINARY, settings).action,
        )

        // ROOT & SHIZUKU MUST NEVER return EXTERNAL or EXTERNAL_COMPONENT
        val rootApk = BuiltInFileRouter.resolveDefaultOpen(fakeFile("app.apk"), AccessBackend.ROOT, settings)
        assertEquals(FileOpenAction.PRIVILEGED_APK_INSTALL, rootApk.action)
        assertNotNull(rootApk.notice)

        val shizukuPng = BuiltInFileRouter.resolveDefaultOpen(fakeFile("shot.png"), AccessBackend.SHIZUKU, settings)
        assertEquals(FileOpenAction.IMAGE_VIEWER, shizukuPng.action)
        assertNotNull(shizukuPng.notice)

        val rootConf = BuiltInFileRouter.resolveDefaultOpen(fakeFile("hosts.conf"), AccessBackend.ROOT, settings)
        assertEquals(FileOpenAction.TEXT_EDITOR, rootConf.action)
        assertNotNull(rootConf.notice)

        val rootBin = BuiltInFileRouter.resolveDefaultOpen(fakeFile("dump.bin"), AccessBackend.ROOT, settings)
        assertEquals(FileOpenAction.READ_ONLY_VIEWER, rootBin.action)
        assertNotNull(rootBin.notice)
    }

    @Test
    fun controllerOpensBuiltInChooserAndDispatchesExternalComponent() {
        val delegate = MockVfsRepository()
        val realLikeRepo = object : VfsRepository by delegate {
            override val isRealFileSystem: Boolean = true
        }
        val controller = ExplorerController(repository = realLikeRepo)
        val docEntry = fakeFile("spec.docx", 4096L)

        // Without saved rule + useBuiltInOpenWithChooser=true -> opens FluentOpenWithDialog
        controller.openEntry(
            entry = docEntry,
            pane = PaneId.PRIMARY,
            settings = AppSettings(),
            useBuiltInOpenWithChooser = true,
        )
        val dialog = controller.state.activeDialog
        assertTrue(dialog is ExplorerDialogState.OpenWith)
        assertEquals(docEntry.path, (dialog as ExplorerDialogState.OpenWith).targetEntry.path)

        // With saved external rule -> invokes onExternalComponentOpen directly (even overriding built-in PDF default)
        val pdfEntry = fakeFile("spec.pdf", 4096L)
        val extTarget = DefaultOpenTarget.ExternalApp("com.pdf.app", "com.pdf.app.Main", "PDF App")
        var capturedTarget: DefaultOpenTarget.ExternalApp? = null
        var capturedRuleKey: String? = null
        controller.dismissDialog()
        controller.openEntry(
            entry = pdfEntry,
            pane = PaneId.PRIMARY,
            settings = AppSettings(defaultOpenRules = mapOf("pdf" to extTarget)),
            onExternalComponentOpen = { _, target, ruleKey, _ ->
                capturedTarget = target
                capturedRuleKey = ruleKey
            },
            useBuiltInOpenWithChooser = true,
        )
        assertNull(controller.state.activeDialog)
        assertEquals(extTarget, capturedTarget)
        assertEquals("pdf", capturedRuleKey)
    }
}
