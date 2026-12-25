package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.BuiltInTargetCompatibility
import io.github.eltancex.ftsfilemanager.open.DetectedContentKind
import io.github.eltancex.ftsfilemanager.open.FileContentInspector
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.ui.explorer.PreviewContentKind
import io.github.eltancex.ftsfilemanager.ui.explorer.PreviewPaneLogic
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.viewer.FontContainerFormat
import io.github.eltancex.ftsfilemanager.viewer.FontInspector
import io.github.eltancex.ftsfilemanager.viewer.FontPreviewPresets
import io.github.eltancex.ftsfilemanager.viewer.FontScriptCoverage
import io.github.eltancex.ftsfilemanager.viewer.FontSpecimenPreset
import io.github.eltancex.ftsfilemanager.viewer.GlyphSampleCategory
import io.github.eltancex.ftsfilemanager.viewer.WoffTranscoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater

class V18Step4FontViewerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesSyntheticTrueTypeOpenTypeTablesAndCmapCoverage() {
        val ttf = buildSyntheticSfnt(
            flavor = 0x00010000,
            zhFamily = "思源测试黑体",
            enFamily = "Test Sans",
            subfamily = "Bold",
            weightClass = 700,
            unitsPerEm = 1000,
            glyphCount = 512,
            isMonospace = false,
            includeCjk = true,
        )

        val result = FontInspector.inspect(ttf, "fallback.ttf")
        assertEquals(FontContainerFormat.TTF, result.containerFormat)
        assertFalse(result.isCollection)
        assertFalse(result.isWoffTranscoded)
        assertEquals(1, result.faces.size)

        val face = result.faces.first()
        assertEquals("思源测试黑体", face.familyName)
        assertEquals("Test Sans", face.englishFamilyName)
        assertEquals("Bold", face.subfamilyName)
        assertEquals(700, face.weightClass)
        assertEquals(1000, face.unitsPerEm)
        assertEquals(512, face.glyphCount)
        assertEquals("TrueType (glyf)", face.outlineType)
        assertTrue(FontScriptCoverage.LATIN in face.supportedScripts)
        assertTrue(FontScriptCoverage.DIGITS in face.supportedScripts)
        assertTrue(FontScriptCoverage.CJK in face.supportedScripts)
        assertEquals(FontSpecimenPreset.CHINESE, FontPreviewPresets.defaultSpecimenPreset(face))
        assertTrue(FontPreviewPresets.filterSampleGlyphs(face.sampleCodePoints, GlyphSampleCategory.CJK).isNotEmpty())
        assertTrue(FontPreviewPresets.filterSampleGlyphs(face.sampleCodePoints, GlyphSampleCategory.LATIN).size >= 26)
    }

    @Test
    fun parsesSyntheticOtfAndTtcCollectionWithMultipleFaces() {
        val face0 = buildSyntheticSfnt(
            flavor = 0x00010000,
            zhFamily = null,
            enFamily = "Cambria",
            subfamily = "Regular",
            weightClass = 400,
            unitsPerEm = 2048,
            glyphCount = 1200,
            isMonospace = false,
            includeCjk = false,
        )
        val face1 = buildSyntheticSfnt(
            flavor = 0x00010000,
            zhFamily = null,
            enFamily = "Cambria Math",
            subfamily = "Regular",
            weightClass = 400,
            unitsPerEm = 2048,
            glyphCount = 2400,
            isMonospace = true,
            includeCjk = false,
        )

        val ttc = buildSyntheticTtc(listOf(face0, face1))
        val res = FontInspector.inspect(ttc, "cambria.ttc")
        assertEquals(FontContainerFormat.TTC, res.containerFormat)
        assertTrue(res.isCollection)
        assertEquals(2, res.faces.size)
        assertEquals("Cambria", res.faces[0].familyName)
        assertEquals("Cambria Math", res.faces[1].familyName)
        assertTrue(res.faces[1].isMonospace)
        assertEquals(FontSpecimenPreset.CODE, FontPreviewPresets.defaultSpecimenPreset(res.faces[1]))

        val otf = buildSyntheticSfnt(
            flavor = 0x4F54544F, // "OTTO"
            zhFamily = null,
            enFamily = "Pixel OTF",
            subfamily = "Regular",
            weightClass = 400,
            unitsPerEm = 1000,
            glyphCount = 128,
            isMonospace = false,
            includeCjk = false,
        )
        val otfRes = FontInspector.inspect(otf, "pixel.otf")
        assertEquals(FontContainerFormat.OTF, otfRes.containerFormat)
        assertEquals("OpenType CFF (OTF)", otfRes.faces.first().outlineType)
    }

    @Test
    fun transcodesWoff1ZlibContainerBackToValidSfnt() {
        val originalTtf = buildSyntheticSfnt(
            flavor = 0x00010000,
            zhFamily = "WOFF测试体",
            enFamily = "Woff Test",
            subfamily = "Medium",
            weightClass = 500,
            unitsPerEm = 1024,
            glyphCount = 300,
            isMonospace = false,
            includeCjk = true,
        )
        val woff1 = wrapSfntAsWoff1(originalTtf)
        assertTrue(WoffTranscoder.isWoff1(woff1))

        val result = FontInspector.inspect(woff1, "demo.woff")
        assertEquals(FontContainerFormat.WOFF, result.containerFormat)
        assertTrue(result.isWoffTranscoded)
        val face = result.faces.first()
        assertEquals("WOFF测试体", face.familyName)
        assertEquals(500, face.weightClass)
        assertEquals(300, face.glyphCount)
        assertTrue(FontScriptCoverage.CJK in face.supportedScripts)
    }

    @Test
    fun routerSettingsContentInspectorAndPreviewPaneIntegrateFontViewer() {
        assertTrue(BuiltInFileRouter.isFontFileName("wicker.ttf"))
        assertTrue(BuiltInFileRouter.isFontFileName("OFFSYMSL.TTF"))
        assertTrue(BuiltInFileRouter.isFontFileName("KaTeX_Script-Regular.woff2"))
        assertTrue(BuiltInFileRouter.isFontFileName("cambria.ttc"))
        assertTrue(BuiltInFileRouter.isFontFileName("NotoSansCJK.otc"))
        assertTrue(BuiltInFileRouter.isFontFileName("Minecraft.otf"))
        assertFalse(BuiltInFileRouter.isFontFileName("readme.txt"))

        val fontEntry = FsEntry(
            path = "/storage/emulated/0/tmp/Fonts/wicker.ttf",
            name = "wicker.ttf",
            kind = FsEntryKind.FILE,
            sizeBytes = 20480L,
            modifiedLabel = "2026-12-25",
            modifiedEpochMs = 0L,
            typeLabel = "TTF 文件",
            posixMode = "-rw-r--r--",
            owner = "u0_a1",
            selinuxContext = "u:object_r:fuse:s0",
        )
        assertEquals(FileIconCategory.FONT, fontEntry.iconCategory)
        assertEquals(PreviewContentKind.FONT, PreviewPaneLogic.classifySelection(listOf(fontEntry)))

        // Default opens in built-in font viewer when enabled
        val decisionOn = BuiltInFileRouter.resolveDefaultOpen(fontEntry, AccessBackend.ORDINARY, AppSettings())
        assertEquals(FileOpenAction.FONT_VIEWER, decisionOn.action)

        // External when disabled on ordinary storage, still built-in on privileged Root
        val settingsOff = AppSettings(openFontsWithBuiltInViewer = false)
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(fontEntry, AccessBackend.ORDINARY, settingsOff).action,
        )
        assertEquals(
            FileOpenAction.FONT_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(fontEntry, AccessBackend.ROOT, settingsOff).action,
        )

        // Content inspector recommends FONT_VIEWER first and rejects non-font payloads
        val woff2Probe = FileContentInspector.inspectBytes(
            "wOF2\u0000\u0001\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1),
            "mystery_font",
        )
        assertEquals(DetectedContentKind.FONT, woff2Probe.kind)
        assertEquals(BuiltInOpenTarget.FONT_VIEWER, woff2Probe.recommendedTargets.first())
        assertEquals(
            BuiltInTargetCompatibility.Supported,
            FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.FONT_VIEWER, woff2Probe),
        )

        val pdfProbe = FileContentInspector.inspectBytes("%PDF-1.7\n".toByteArray(), "fake.ttf")
        val mismatch = FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.FONT_VIEWER, pdfProbe)
        assertTrue(mismatch is BuiltInTargetCompatibility.Unsupported)
        assertEquals(BuiltInOpenTarget.PDF_VIEWER, (mismatch as BuiltInTargetCompatibility.Unsupported).suggestedTarget)

        // AppSettingsRepository round-trips openFontsWithBuiltInViewer and BuiltInOpenTarget.FONT_VIEWER rule
        val dir = tempFolder.newFolder("settings_font")
        val repo1 = AppSettingsRepository(dir)
        repo1.update {
            it.copy(
                openFontsWithBuiltInViewer = false,
                defaultOpenRules = it.defaultOpenRules + ("woff2" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.FONT_VIEWER)),
            )
        }
        val repo2 = AppSettingsRepository(dir)
        assertFalse(repo2.current.openFontsWithBuiltInViewer)
        val savedRule = repo2.current.defaultOpenRules["woff2"] as? DefaultOpenTarget.BuiltIn
        assertNotNull(savedRule)
        assertEquals(BuiltInOpenTarget.FONT_VIEWER, savedRule?.target)
    }

    // ---- Synthetic OpenType/WOFF1 builders for pure JVM verification ----

    private fun buildSyntheticSfnt(
        flavor: Int,
        zhFamily: String?,
        enFamily: String,
        subfamily: String,
        weightClass: Int,
        unitsPerEm: Int,
        glyphCount: Int,
        isMonospace: Boolean,
        includeCjk: Boolean,
    ): ByteArray {
        val tables = LinkedHashMap<String, ByteArray>()
        tables["head"] = ByteArray(54).also {
            writeU16(it, 18, unitsPerEm)
        }
        tables["maxp"] = ByteArray(6).also {
            writeU32(it, 0, 0x00010000)
            writeU16(it, 4, glyphCount)
        }
        tables["OS/2"] = ByteArray(78).also {
            writeU16(it, 0, 4)
            writeU16(it, 4, weightClass)
            writeU16(it, 62, 0x0040) // REGULAR
        }
        tables["post"] = ByteArray(32).also {
            writeU32(it, 0, 0x00030000)
            writeU32(it, 12, if (isMonospace) 1 else 0)
        }
        tables["name"] = buildNameTable(zhFamily, enFamily, subfamily)
        tables["cmap"] = buildCmapFormat4Table(includeCjk)
        if (flavor == 0x4F54544F) {
            tables["CFF "] = byteArrayOf(1, 0, 4, 1)
        }

        val sorted = tables.entries.sortedBy { it.key }
        val numTables = sorted.size
        var maxPow2 = 1
        var entrySelector = 0
        while ((maxPow2 shl 1) <= numTables) {
            maxPow2 = maxPow2 shl 1
            entrySelector++
        }
        val searchRange = maxPow2 * 16
        val rangeShift = numTables * 16 - searchRange

        val headerSize = 12 + numTables * 16
        var offset = headerSize
        val offsets = IntArray(numTables)
        sorted.forEachIndexed { idx, (_, data) ->
            offsets[idx] = offset
            offset += (data.size + 3) and 3.inv()
        }

        val out = ByteArray(offset)
        writeU32(out, 0, flavor)
        writeU16(out, 4, numTables)
        writeU16(out, 6, searchRange)
        writeU16(out, 8, entrySelector)
        writeU16(out, 10, rangeShift)
        sorted.forEachIndexed { idx, (tag, data) ->
            val rec = 12 + idx * 16
            tag.toByteArray(StandardCharsets.US_ASCII).copyInto(out, rec)
            writeU32(out, rec + 8, offsets[idx])
            writeU32(out, rec + 12, data.size)
            data.copyInto(out, offsets[idx])
        }
        return out
    }

    private fun buildNameTable(zhFamily: String?, enFamily: String, subfamily: String): ByteArray {
        val records = mutableListOf<Triple<Int, Int, ByteArray>>() // (langId, nameId, utf16be)
        records += Triple(0x0409, 1, enFamily.toByteArray(StandardCharsets.UTF_16BE))
        records += Triple(0x0409, 2, subfamily.toByteArray(StandardCharsets.UTF_16BE))
        records += Triple(0x0409, 4, "$enFamily $subfamily".toByteArray(StandardCharsets.UTF_16BE))
        records += Triple(0x0409, 5, "Version 1.000".toByteArray(StandardCharsets.UTF_16BE))
        if (zhFamily != null) {
            records += Triple(0x0804, 1, zhFamily.toByteArray(StandardCharsets.UTF_16BE))
            records += Triple(0x0804, 4, "$zhFamily $subfamily".toByteArray(StandardCharsets.UTF_16BE))
        }
        val stringOffset = 6 + records.size * 12
        val strBuf = ByteArrayOutputStream()
        val recBuf = ByteArrayOutputStream()
        for ((langId, nameId, raw) in records) {
            val off = strBuf.size()
            strBuf.write(raw)
            writeBe16(recBuf, 3) // platform Windows
            writeBe16(recBuf, 1) // encoding Unicode BMP
            writeBe16(recBuf, langId)
            writeBe16(recBuf, nameId)
            writeBe16(recBuf, raw.size)
            writeBe16(recBuf, off)
        }
        val out = ByteArrayOutputStream()
        writeBe16(out, 0)
        writeBe16(out, records.size)
        writeBe16(out, stringOffset)
        out.write(recBuf.toByteArray())
        out.write(strBuf.toByteArray())
        return out.toByteArray()
    }

    private fun buildCmapFormat4Table(includeCjk: Boolean): ByteArray {
        val ranges = mutableListOf(
            0x0021 to 0x007E, // ASCII digits, Latin, punctuation
        )
        if (includeCjk) {
            ranges += (0x4E00 to 0x9FA5) // CJK unified ideographs
        }
        ranges += (0xFFFF to 0xFFFF) // terminator segment

        val segCount = ranges.size
        val segCountX2 = segCount * 2
        val subLen = 14 + segCountX2 * 4 + 2

        val out = ByteArrayOutputStream()
        // cmap header (4B) + 1 encoding record (8B) = 12B
        writeBe16(out, 0)
        writeBe16(out, 1)
        writeBe16(out, 3) // Windows
        writeBe16(out, 1) // Unicode BMP
        writeBe32(out, 12) // subtable offset

        // format 4 header
        writeBe16(out, 4)
        writeBe16(out, subLen)
        writeBe16(out, 0)
        writeBe16(out, segCountX2)
        writeBe16(out, 2)
        writeBe16(out, 0)
        writeBe16(out, segCountX2 - 2)

        ranges.forEach { (_, end) -> writeBe16(out, end) }
        writeBe16(out, 0) // reservedPad
        ranges.forEach { (start, _) -> writeBe16(out, start) }
        ranges.forEachIndexed { idx, (start, _) ->
            val delta = if (idx == ranges.lastIndex) 1 else (1 - start) and 0xFFFF
            writeBe16(out, delta)
        }
        repeat(segCount) { writeBe16(out, 0) } // idRangeOffset = 0
        return out.toByteArray()
    }

    private fun buildSyntheticTtc(sfnts: List<ByteArray>): ByteArray {
        val headerSize = 12 + sfnts.size * 4
        var total = headerSize
        val baseOffsets = IntArray(sfnts.size)
        sfnts.forEachIndexed { idx, blob ->
            baseOffsets[idx] = total
            total += (blob.size + 3) and 3.inv()
        }
        val out = ByteArray(total)
        "ttcf".toByteArray(StandardCharsets.US_ASCII).copyInto(out, 0)
        writeU32(out, 4, 0x00010000)
        writeU32(out, 8, sfnts.size)
        sfnts.forEachIndexed { idx, blob ->
            val base = baseOffsets[idx]
            writeU32(out, 12 + idx * 4, base)
            blob.copyInto(out, base)
            val numTables = ((blob[4].toInt() and 0xFF) shl 8) or (blob[5].toInt() and 0xFF)
            for (t in 0 until numTables) {
                val offPos = base + 12 + t * 16 + 8
                val localOff = ((out[offPos].toInt() and 0xFF) shl 24) or
                    ((out[offPos + 1].toInt() and 0xFF) shl 16) or
                    ((out[offPos + 2].toInt() and 0xFF) shl 8) or
                    (out[offPos + 3].toInt() and 0xFF)
                writeU32(out, offPos, localOff + base)
            }
        }
        return out
    }

    private fun wrapSfntAsWoff1(sfnt: ByteArray): ByteArray {
        val flavor = ((sfnt[0].toInt() and 0xFF) shl 24) or
            ((sfnt[1].toInt() and 0xFF) shl 16) or
            ((sfnt[2].toInt() and 0xFF) shl 8) or
            (sfnt[3].toInt() and 0xFF)
        val numTables = ((sfnt[4].toInt() and 0xFF) shl 8) or (sfnt[5].toInt() and 0xFF)

        val entries = ArrayList<Triple<ByteArray, ByteArray, Int>>(numTables)
        for (i in 0 until numTables) {
            val rec = 12 + i * 16
            val tag = sfnt.copyOfRange(rec, rec + 4)
            val off = ((sfnt[rec + 8].toInt() and 0xFF) shl 24) or
                ((sfnt[rec + 9].toInt() and 0xFF) shl 16) or
                ((sfnt[rec + 10].toInt() and 0xFF) shl 8) or
                (sfnt[rec + 11].toInt() and 0xFF)
            val len = ((sfnt[rec + 12].toInt() and 0xFF) shl 24) or
                ((sfnt[rec + 13].toInt() and 0xFF) shl 16) or
                ((sfnt[rec + 14].toInt() and 0xFF) shl 8) or
                (sfnt[rec + 15].toInt() and 0xFF)
            val raw = sfnt.copyOfRange(off, off + len)
            val deflated = deflateZlib(raw)
            val stored = if (deflated.size < raw.size) deflated else raw
            entries += Triple(tag, stored, len)
        }

        val dataStart = 44 + numTables * 20
        val out = ByteArrayOutputStream()
        out.write("wOFF".toByteArray(StandardCharsets.US_ASCII))
        writeBe32(out, flavor)
        writeBe32(out, 0) // length placeholder
        writeBe16(out, numTables)
        writeBe16(out, 0)
        writeBe32(out, sfnt.size)
        writeBe16(out, 1); writeBe16(out, 0)
        repeat(5) { writeBe32(out, 0) } // meta/priv

        var curOff = dataStart
        val payloads = ByteArrayOutputStream()
        for ((tag, stored, origLen) in entries) {
            out.write(tag)
            writeBe32(out, curOff)
            writeBe32(out, stored.size)
            writeBe32(out, origLen)
            writeBe32(out, 0)
            payloads.write(stored)
            val pad = (4 - (stored.size and 3)) and 3
            repeat(pad) { payloads.write(0) }
            curOff += stored.size + pad
        }
        out.write(payloads.toByteArray())
        val bytes = out.toByteArray()
        writeU32(bytes, 8, bytes.size)
        return bytes
    }

    private fun deflateZlib(input: ByteArray): ByteArray {
        val deflater = Deflater()
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun writeBe16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeBe32(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeU16(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v ushr 8) and 0xFF).toByte()
        b[off + 1] = (v and 0xFF).toByte()
    }

    private fun writeU32(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v ushr 24) and 0xFF).toByte()
        b[off + 1] = ((v ushr 16) and 0xFF).toByte()
        b[off + 2] = ((v ushr 8) and 0xFF).toByte()
        b[off + 3] = (v and 0xFF).toByte()
    }
}
