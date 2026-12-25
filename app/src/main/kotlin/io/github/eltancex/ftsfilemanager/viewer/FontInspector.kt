package io.github.eltancex.ftsfilemanager.viewer

import java.io.IOException
import java.nio.charset.StandardCharsets

enum class FontContainerFormat(val badge: String, val label: String) {
    TTF("TTF", "TrueType 字体"),
    OTF("OTF", "OpenType (CFF) 字体"),
    TTC("TTC", "TrueType 字体合集"),
    OTC("OTC", "OpenType 字体合集"),
    WOFF("WOFF", "WOFF 1.0 网页字体"),
    WOFF2("WOFF2", "WOFF 2.0 网页字体"),
}

enum class FontScriptCoverage(val label: String) {
    CJK("中文 / CJK"),
    LATIN("拉丁字母"),
    DIGITS("数字"),
    HIRAGANA("平假名"),
    KATAKANA("片假名"),
    HANGUL("韩文"),
    CYRILLIC("西里尔文"),
    GREEK("希腊字母"),
    SYMBOLS("标点 / 符号"),
}

enum class GlyphSampleCategory(val label: String) {
    ALL("全部"),
    CJK("汉字"),
    LATIN("拉丁"),
    DIGITS_PUNCT("数字标点"),
    SYMBOLS("符号/假名"),
}

data class FontFaceMetadata(
    val faceIndex: Int,
    val familyName: String,
    val englishFamilyName: String?,
    val subfamilyName: String,
    val fullName: String,
    val postScriptName: String?,
    val versionString: String?,
    val copyright: String?,
    val designer: String?,
    val manufacturer: String?,
    val license: String?,
    val outlineType: String,
    val weightClass: Int?,
    val isItalic: Boolean,
    val isMonospace: Boolean,
    val unitsPerEm: Int?,
    val glyphCount: Int?,
    val tableTags: List<String>,
    val supportedScripts: Set<FontScriptCoverage>,
    val sampleCodePoints: List<Int>,
) {
    val weightLabel: String
        get() = when (val w = weightClass) {
            null -> subfamilyName.ifBlank { "常规" }
            in 0..149 -> "$w · Thin"
            in 150..249 -> "$w · ExtraLight"
            in 250..349 -> "$w · Light"
            in 350..449 -> "$w · Regular"
            in 450..549 -> "$w · Medium"
            in 550..649 -> "$w · SemiBold"
            in 650..749 -> "$w · Bold"
            in 750..849 -> "$w · ExtraBold"
            else -> "$w · Black"
        }

    val displayTitle: String
        get() = familyName.ifBlank { fullName.ifBlank { "未命名字体 #$faceIndex" } }
}

data class FontInspectResult(
    val containerFormat: FontContainerFormat,
    val fileSizeBytes: Long,
    val isCollection: Boolean,
    val isWoffTranscoded: Boolean,
    val faces: List<FontFaceMetadata>,
)

enum class FontSpecimenPreset(
    val key: String,
    val label: String,
    val text: String,
) {
    CHINESE(
        key = "chinese",
        label = "中文排版",
        text = "山重水复疑无路，柳暗花明又一村。\n" +
            "天地玄黄，宇宙洪荒。日月盈昃，辰宿列张。\n" +
            "敏捷的棕色狐狸跳过了懒狗 0123456789\n" +
            "FTS Files 字体排版预览 · AaBbCcDdEeFfGg\n" +
            "常用标点：，。！？；：“”‘’（）【】《》—…",
    ),
    ENGLISH(
        key = "english",
        label = "英文 Pangram",
        text = "The quick brown fox jumps over the lazy dog.\n" +
            "Sphinx of black quartz, judge my vow.\n" +
            "PACK MY BOX WITH FIVE DOZEN LIQUOR JUGS.\n" +
            "0123456789  !@#\$%^&*()_+-=[]{}|;':\",./<>?\n" +
            "fi fl ff ffi ffl — Typography & Kerning Preview",
    ),
    CODE(
        key = "code",
        label = "代码等宽",
        text = "fun inspectFont(bytes: ByteArray): Result<FontFace> {\n" +
            "    val magic = 0x00010000u // O0 Il1 | [] {} () <>\n" +
            "    return if (bytes.size >= 12 && magic != 0u) {\n" +
            "        Result.success(parseSfnt(bytes)) // != === => ->\n" +
            "    } else Result.failure(IllegalArgumentException())\n" +
            "}",
    ),
    CUSTOM(
        key = "custom",
        label = "自定义",
        text = "",
    ),
}

object FontPreviewPresets {
    val WATERFALL_SIZES_SP: List<Int> = listOf(12, 18, 24, 36, 48, 60, 72)
    val PREVIEW_PANE_WATERFALL_SP: List<Int> = listOf(14, 20, 28, 38)

    fun defaultWaterfallLine(face: FontFaceMetadata?): String {
        val scripts = face?.supportedScripts.orEmpty()
        return when {
            FontScriptCoverage.CJK in scripts ->
                "敏捷的棕色狐狸跳过了懒狗 · 字体预览 AaBbCc 0123456789"
            FontScriptCoverage.HIRAGANA in scripts || FontScriptCoverage.KATAKANA in scripts ->
                "いろはにほへと ちりぬるを · The quick brown fox 0123456789"
            FontScriptCoverage.HANGUL in scripts ->
                "다람쥐 헌 쳇바퀴에 타고파 · The quick brown fox 0123456789"
            FontScriptCoverage.LATIN in scripts ->
                "The quick brown fox jumps over the lazy dog. 0123456789"
            else ->
                "AaBbCcDdEeFf 0123456789 +-=*/()[]{} αβγδε"
        }
    }

    fun defaultSpecimenPreset(face: FontFaceMetadata?): FontSpecimenPreset {
        if (face == null) return FontSpecimenPreset.CHINESE
        return when {
            face.isMonospace -> FontSpecimenPreset.CODE
            FontScriptCoverage.CJK in face.supportedScripts -> FontSpecimenPreset.CHINESE
            else -> FontSpecimenPreset.ENGLISH
        }
    }

    fun filterSampleGlyphs(codePoints: List<Int>, category: GlyphSampleCategory): List<Int> {
        if (category == GlyphSampleCategory.ALL) return codePoints
        return codePoints.filter { cp ->
            when (category) {
                GlyphSampleCategory.ALL -> true
                GlyphSampleCategory.CJK -> cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF
                GlyphSampleCategory.LATIN ->
                    (cp in 'A'.code..'Z'.code) || (cp in 'a'.code..'z'.code) || (cp in 0x00C0..0x024F)
                GlyphSampleCategory.DIGITS_PUNCT ->
                    (cp in '0'.code..'9'.code) || cp in 0x0021..0x002F || cp in 0x003A..0x0040 ||
                        cp in 0x005B..0x0060 || cp in 0x007B..0x007E || cp in 0x3000..0x303F ||
                        cp in 0xFF01..0xFF5E
                GlyphSampleCategory.SYMBOLS ->
                    cp in 0x0370..0x03FF || cp in 0x0400..0x04FF || cp in 0x2000..0x2BFF ||
                        cp in 0x3040..0x30FF || cp in 0xAC00..0xD7AF
            }
        }
    }
}

/**
 * Pure-Kotlin OpenType / TrueType / TTC / WOFF / WOFF2 metadata inspector.
 * Parses `name`, `head`, `OS/2`, `maxp`, `post`, and `cmap` tables with zero Android framework dependency.
 */
object FontInspector {
    private const val TAG_OTTO = 0x4F54544F // "OTTO"
    private const val TAG_TRUE = 0x74727565 // "true"
    private const val TAG_TTF1 = 0x00010000
    private const val TAG_TTCF = 0x74746366 // "ttcf"
    private const val TAG_WOFF = 0x774F4646 // "wOFF"
    private const val TAG_WOF2 = 0x774F4632 // "wOF2"

    private const val MAX_SAMPLE_GLYPHS = 240

    private val CJK_PROBE_CHARS: IntArray = (
        "永和九年岁在癸丑暮春之初会于会稽山阴之兰亭修禊事也" +
            "天地玄黄宇宙洪荒日月盈昃辰宿列张" +
            "中文排版字体预览设计美工开发界面图标按钮窗口文件目录" +
            "春夏秋冬风云雨雪山水花鸟鱼虫龙凤书画琴棋诗酒茶"
        ).codePoints().toArray()

    private val SYMBOL_PROBE_CHARS: IntArray = (
        "αβγδεζηθλμπσφωΔΣΩ±×÷≠≈≤≥∞√∫∑∏→←↑↓↔⇒⇔★☆♠♣♥♦♪♫☀☁☂✓✕•…—–©®™€£¥¢§°‰"
        ).codePoints().toArray()

    private val HIRAGANA_PROBE_CHARS: IntArray =
        "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをん".codePoints().toArray()

    private val KATAKANA_PROBE_CHARS: IntArray =
        "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワヲン".codePoints().toArray()

    fun detectContainerFormat(bytes: ByteArray): FontContainerFormat? {
        if (bytes.size < 12) return null
        return when (readU32(bytes, 0)) {
            TAG_WOF2 -> FontContainerFormat.WOFF2
            TAG_WOFF -> FontContainerFormat.WOFF
            TAG_OTTO -> FontContainerFormat.OTF
            TAG_TTCF -> {
                val major = readU16(bytes, 4)
                if (major != 1 && major != 2) return null
                // Check first font's sfnt version to distinguish OTC vs TTC
                if (bytes.size >= 16) {
                    val numFonts = readU32(bytes, 8)
                    if (numFonts > 0 && bytes.size >= 16) {
                        val firstOff = readU32(bytes, 12)
                        if (firstOff in 12..(bytes.size - 4) && readU32(bytes, firstOff) == TAG_OTTO) {
                            return FontContainerFormat.OTC
                        }
                    }
                }
                FontContainerFormat.TTC
            }
            TAG_TTF1, TAG_TRUE -> {
                val numTables = readU16(bytes, 4)
                if (numTables in 4..512) FontContainerFormat.TTF else null
            }
            else -> null
        }
    }

    /**
     * Inspects raw font bytes (TTF / OTF / TTC / OTC / WOFF / WOFF2), transparently transcoding
     * WOFF/WOFF2 if needed.
     */
    fun inspect(bytes: ByteArray, fallbackFileName: String = ""): FontInspectResult {
        val transcoded = WoffTranscoder.transcodeToSfnt(bytes)
        return inspectSfnt(
            sfntBytes = transcoded.sfntBytes,
            containerFormat = transcoded.sourceFormat,
            originalFileSizeBytes = bytes.size.toLong(),
            isWoffTranscoded = transcoded.wasTranscoded,
            fallbackFileName = fallbackFileName,
        )
    }

    /**
     * Inspects already-standard sfnt or TTC bytes directly (zero transcode cost).
     */
    fun inspectSfnt(
        sfntBytes: ByteArray,
        containerFormat: FontContainerFormat,
        originalFileSizeBytes: Long,
        isWoffTranscoded: Boolean,
        fallbackFileName: String = "",
    ): FontInspectResult {
        if (sfntBytes.size < 12) {
            throw IOException("字体数据不完整 (${sfntBytes.size} B)")
        }
        val tag = readU32(sfntBytes, 0)
        val fallbackName = fallbackFileName.substringBeforeLast('.').ifBlank { "未知字体" }

        if (tag == TAG_TTCF) {
            val numFonts = readU32(sfntBytes, 8)
            if (numFonts <= 0 || numFonts > 256 || 12 + numFonts * 4 > sfntBytes.size) {
                throw IOException("字体合集 (TTC) 头部损坏: numFonts=$numFonts")
            }
            val faces = ArrayList<FontFaceMetadata>(numFonts)
            for (i in 0 until numFonts) {
                val faceOffset = readU32(sfntBytes, 12 + i * 4)
                if (faceOffset < 0 || faceOffset + 12 > sfntBytes.size) {
                    throw IOException("TTC 子字体 #$i 偏移越界")
                }
                faces += parseSingleSfntFace(sfntBytes, faceOffset, i, "$fallbackName #${i + 1}")
            }
            return FontInspectResult(
                containerFormat = containerFormat,
                fileSizeBytes = originalFileSizeBytes,
                isCollection = true,
                isWoffTranscoded = isWoffTranscoded,
                faces = faces,
            )
        }

        val face = parseSingleSfntFace(sfntBytes, 0, 0, fallbackName)
        return FontInspectResult(
            containerFormat = containerFormat,
            fileSizeBytes = originalFileSizeBytes,
            isCollection = false,
            isWoffTranscoded = isWoffTranscoded,
            faces = listOf(face),
        )
    }

    private data class TableSlice(val offset: Int, val length: Int)

    private fun parseSingleSfntFace(
        bytes: ByteArray,
        sfntOffset: Int,
        faceIndex: Int,
        fallbackName: String,
    ): FontFaceMetadata {
        val sfntVersion = readU32(bytes, sfntOffset)
        val numTables = readU16(bytes, sfntOffset + 4)
        if (numTables <= 0 || numTables > 512 || sfntOffset + 12 + numTables * 16 > bytes.size) {
            throw IOException("无效的 OpenType 表目录 (numTables=$numTables)")
        }

        val tables = LinkedHashMap<String, TableSlice>(numTables)
        for (i in 0 until numTables) {
            val rec = sfntOffset + 12 + i * 16
            val tag = String(bytes, rec, 4, StandardCharsets.US_ASCII)
            val off = readU32(bytes, rec + 8)
            val len = readU32(bytes, rec + 12)
            if (off >= 0 && len >= 0 && off.toLong() + len.toLong() <= bytes.size.toLong()) {
                tables[tag] = TableSlice(off, len)
            }
        }

        val outlineType = when {
            sfntVersion == TAG_OTTO || tables.containsKey("CFF ") || tables.containsKey("CFF2") ->
                "OpenType CFF (OTF)"
            else -> "TrueType (glyf)"
        }

        val names = tables["name"]?.let { parseNameTable(bytes, it) } ?: ParsedNames()
        val unitsPerEm = tables["head"]?.let { slice ->
            if (slice.length >= 20) readU16(bytes, slice.offset + 18) else null
        }
        val glyphCount = tables["maxp"]?.let { slice ->
            if (slice.length >= 6) readU16(bytes, slice.offset + 4) else null
        }

        var weightClass: Int? = null
        var isItalic = false
        tables["OS/2"]?.let { slice ->
            if (slice.length >= 64) {
                weightClass = readU16(bytes, slice.offset + 4)
                val fsSelection = readU16(bytes, slice.offset + 62)
                isItalic = (fsSelection and 0x0001) != 0 || (fsSelection and 0x0200) != 0
            }
        }

        var isMonospace = false
        tables["post"]?.let { slice ->
            if (slice.length >= 16) {
                val isFixedPitch = readU32(bytes, slice.offset + 12)
                isMonospace = isFixedPitch != 0
            }
        }
        if (!isMonospace) {
            val lowerFamily = (names.preferredFamily ?: names.englishFamily ?: fallbackName).lowercase()
            if ("mono" in lowerFamily || "code" in lowerFamily || "consola" in lowerFamily || "courier" in lowerFamily) {
                isMonospace = true
            }
        }

        val (scripts, samples) = tables["cmap"]?.let { parseCmapCoverage(bytes, it) }
            ?: (emptySet<FontScriptCoverage>() to emptyList())

        val family = names.preferredFamily?.takeIf { it.isNotBlank() }
            ?: names.englishFamily?.takeIf { it.isNotBlank() }
            ?: fallbackName
        val subfamily = names.subfamily?.takeIf { it.isNotBlank() } ?: "Regular"
        val fullName = names.fullName?.takeIf { it.isNotBlank() }
            ?: if (subfamily.equals("Regular", ignoreCase = true)) family else "$family $subfamily"

        return FontFaceMetadata(
            faceIndex = faceIndex,
            familyName = family,
            englishFamilyName = names.englishFamily?.takeIf { it.isNotBlank() && it != family },
            subfamilyName = subfamily,
            fullName = fullName,
            postScriptName = names.postScriptName?.takeIf { it.isNotBlank() },
            versionString = names.version?.takeIf { it.isNotBlank() },
            copyright = names.copyright?.takeIf { it.isNotBlank() },
            designer = names.designer?.takeIf { it.isNotBlank() },
            manufacturer = names.manufacturer?.takeIf { it.isNotBlank() },
            license = names.license?.takeIf { it.isNotBlank() },
            outlineType = outlineType,
            weightClass = weightClass,
            isItalic = isItalic,
            isMonospace = isMonospace,
            unitsPerEm = unitsPerEm,
            glyphCount = glyphCount,
            tableTags = tables.keys.toList(),
            supportedScripts = scripts,
            sampleCodePoints = samples,
        )
    }

    private data class ParsedNames(
        val preferredFamily: String? = null,
        val englishFamily: String? = null,
        val subfamily: String? = null,
        val fullName: String? = null,
        val postScriptName: String? = null,
        val version: String? = null,
        val copyright: String? = null,
        val designer: String? = null,
        val manufacturer: String? = null,
        val license: String? = null,
    )

    private data class NameCandidate(
        val score: Int,
        val isEnglish: Boolean,
        val text: String,
    )

    private fun parseNameTable(bytes: ByteArray, slice: TableSlice): ParsedNames {
        if (slice.length < 6) return ParsedNames()
        val count = readU16(bytes, slice.offset + 2)
        val stringOffset = readU16(bytes, slice.offset + 4)
        val storageBase = slice.offset + stringOffset
        val tableEnd = slice.offset + slice.length
        if (storageBase > tableEnd) return ParsedNames()

        val bestById = HashMap<Int, NameCandidate>()
        val bestEnById = HashMap<Int, NameCandidate>()

        for (i in 0 until count) {
            val rec = slice.offset + 6 + i * 12
            if (rec + 12 > tableEnd) break
            val platformId = readU16(bytes, rec)
            val encodingId = readU16(bytes, rec + 2)
            val languageId = readU16(bytes, rec + 4)
            val nameId = readU16(bytes, rec + 6)
            val strLen = readU16(bytes, rec + 8)
            val strOff = readU16(bytes, rec + 10)
            if (nameId !in setOf(0, 1, 2, 4, 5, 6, 8, 9, 13, 16, 17)) continue
            val absStart = storageBase + strOff
            if (strLen <= 0 || absStart < slice.offset || absStart + strLen > tableEnd) continue

            val decoded = decodeNameString(bytes, absStart, strLen, platformId, encodingId)
                ?.replace("\u0000", "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: continue

            val (score, isEnglish) = scoreNameRecord(platformId, encodingId, languageId)
            val cand = NameCandidate(score, isEnglish, decoded)
            val prev = bestById[nameId]
            if (prev == null || cand.score > prev.score) {
                bestById[nameId] = cand
            }
            if (isEnglish) {
                val prevEn = bestEnById[nameId]
                if (prevEn == null || cand.score > prevEn.score) {
                    bestEnById[nameId] = cand
                }
            }
        }

        fun pick(primaryId: Int, fallbackId: Int? = null): String? =
            bestById[primaryId]?.text ?: fallbackId?.let { bestById[it]?.text }

        fun pickEn(primaryId: Int, fallbackId: Int? = null): String? =
            bestEnById[primaryId]?.text ?: fallbackId?.let { bestEnById[it]?.text }

        return ParsedNames(
            preferredFamily = pick(16, 1),
            englishFamily = pickEn(16, 1),
            subfamily = pick(17, 2),
            fullName = pick(4),
            postScriptName = pick(6),
            version = pick(5),
            copyright = pick(0),
            designer = pick(9),
            manufacturer = pick(8),
            license = pick(13),
        )
    }

    private fun decodeNameString(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        platformId: Int,
        encodingId: Int,
    ): String? {
        return when (platformId) {
            0 -> String(bytes, offset, length, StandardCharsets.UTF_16BE) // Unicode
            3 -> when (encodingId) {
                0, 1, 10 -> String(bytes, offset, length, StandardCharsets.UTF_16BE)
                else -> String(bytes, offset, length, StandardCharsets.UTF_16BE)
            }
            1 -> if (encodingId == 0) {
                // Mac Roman (ASCII subset maps cleanly via ISO-8859-1)
                String(bytes, offset, length, StandardCharsets.ISO_8859_1)
            } else {
                null
            }
            else -> null
        }
    }

    private fun scoreNameRecord(platformId: Int, encodingId: Int, languageId: Int): Pair<Int, Boolean> {
        val isZhCn = platformId == 3 && (languageId == 0x0804 || languageId == 0x1004)
        val isZhTwHk = platformId == 3 && (languageId == 0x0404 || languageId == 0x0C04)
        val isEnUs = (platformId == 3 && languageId == 0x0409) ||
            (platformId == 1 && languageId == 0) ||
            platformId == 0
        val isAnyEn = isEnUs || (platformId == 3 && (languageId and 0xFF) == 0x09)
        val score = when {
            isZhCn -> 100
            isZhTwHk -> 90
            platformId == 3 && languageId == 0x0409 -> 75
            platformId == 0 -> 70
            isAnyEn -> 65
            platformId == 3 && (encodingId == 1 || encodingId == 10) -> 55
            platformId == 1 && encodingId == 0 -> 45
            else -> 20
        }
        return score to isAnyEn
    }

    /**
     * Parses `cmap` format 4 / format 12 Unicode subtables to determine real script coverage
     * and collect genuinely supported glyph codepoints for the specimen grid.
     */
    private fun parseCmapCoverage(
        bytes: ByteArray,
        slice: TableSlice,
    ): Pair<Set<FontScriptCoverage>, List<Int>> {
        if (slice.length < 4) return emptySet<FontScriptCoverage>() to emptyList()
        val tableEnd = slice.offset + slice.length
        val numSubtables = readU16(bytes, slice.offset + 2)

        var bestOffset = -1
        var bestPriority = -1

        for (i in 0 until numSubtables) {
            val rec = slice.offset + 4 + i * 8
            if (rec + 8 > tableEnd) break
            val platformId = readU16(bytes, rec)
            val encodingId = readU16(bytes, rec + 2)
            val relOff = readU32(bytes, rec + 4)
            val absOff = slice.offset + relOff
            if (absOff < slice.offset || absOff + 4 > tableEnd) continue
            val format = readU16(bytes, absOff)
            val priority = when {
                (platformId == 3 && encodingId == 10 && format == 12) -> 100
                (platformId == 0 && (encodingId == 4 || encodingId == 6) && format == 12) -> 95
                (platformId == 3 && encodingId == 1 && format == 4) -> 85
                (platformId == 0 && encodingId == 3 && format == 4) -> 80
                (platformId == 0 && format == 4) -> 70
                (platformId == 3 && encodingId == 0 && format == 4) -> 50 // Symbol font
                else -> -1
            }
            if (priority > bestPriority) {
                bestPriority = priority
                bestOffset = absOff
            }
        }

        if (bestOffset < 0) return emptySet<FontScriptCoverage>() to emptyList()
        val format = readU16(bytes, bestOffset)
        val checker: ((Int) -> Boolean)? = when (format) {
            4 -> buildCmapFormat4Checker(bytes, bestOffset, tableEnd)
            12 -> buildCmapFormat12Checker(bytes, bestOffset, tableEnd)
            else -> null
        }
        if (checker == null) return emptySet<FontScriptCoverage>() to emptyList()

        val scripts = LinkedHashSet<FontScriptCoverage>()
        val samples = LinkedHashSet<Int>()

        // 1. Check Latin & collect
        var latinHits = 0
        for (cp in 'A'.code..'Z'.code) {
            if (checker(cp)) { latinHits++; samples += cp }
        }
        for (cp in 'a'.code..'z'.code) {
            if (checker(cp)) { latinHits++; samples += cp }
        }
        if (latinHits >= 12) scripts += FontScriptCoverage.LATIN

        // 2. Check Digits
        var digitHits = 0
        for (cp in '0'.code..'9'.code) {
            if (checker(cp)) { digitHits++; samples += cp }
        }
        if (digitHits >= 6) scripts += FontScriptCoverage.DIGITS

        // 3. Check ASCII punctuation
        var symHits = 0
        for (cp in "!@#\$%&*()_+-=[]{}|;:'\",.<>?/".codePoints().toArray()) {
            if (checker(cp)) { symHits++; samples += cp }
        }

        // 4. Check CJK
        var cjkHits = 0
        for (cp in CJK_PROBE_CHARS) {
            if (checker(cp)) {
                cjkHits++
                if (samples.size < MAX_SAMPLE_GLYPHS) samples += cp
            }
        }
        if (cjkHits < 5) {
            // Secondary sparse probe across common CJK block in case of subset fonts
            var cp = 0x4E00
            while (cp <= 0x9FA5 && cjkHits < 24) {
                if (checker(cp)) {
                    cjkHits++
                    if (samples.size < MAX_SAMPLE_GLYPHS) samples += cp
                }
                cp += 197
            }
        }
        if (cjkHits >= 5) scripts += FontScriptCoverage.CJK

        // 5. Hiragana / Katakana
        var hiraHits = 0
        for (cp in HIRAGANA_PROBE_CHARS) {
            if (checker(cp)) {
                hiraHits++
                if (samples.size < MAX_SAMPLE_GLYPHS && hiraHits <= 20) samples += cp
            }
        }
        if (hiraHits >= 10) scripts += FontScriptCoverage.HIRAGANA

        var kataHits = 0
        for (cp in KATAKANA_PROBE_CHARS) {
            if (checker(cp)) {
                kataHits++
                if (samples.size < MAX_SAMPLE_GLYPHS && kataHits <= 20) samples += cp
            }
        }
        if (kataHits >= 10) scripts += FontScriptCoverage.KATAKANA

        // 6. Hangul
        var hangulHits = 0
        for (cp in intArrayOf(0xAC00, 0xB098, 0xB2E4, 0xB77C, 0xB9C8, 0xBC14, 0xC0AC, 0xC544, 0xD55C, 0xAE00)) {
            if (checker(cp)) {
                hangulHits++
                if (samples.size < MAX_SAMPLE_GLYPHS) samples += cp
            }
        }
        if (hangulHits >= 5) scripts += FontScriptCoverage.HANGUL

        // 7. Greek & Cyrillic
        var greekHits = 0
        for (cp in 0x03B1..0x03C9) {
            if (checker(cp)) greekHits++
        }
        if (greekHits >= 8) scripts += FontScriptCoverage.GREEK

        var cyrHits = 0
        for (cp in 0x0410..0x042F) {
            if (checker(cp)) cyrHits++
        }
        if (cyrHits >= 10) scripts += FontScriptCoverage.CYRILLIC

        // 8. Technical & math symbols
        for (cp in SYMBOL_PROBE_CHARS) {
            if (checker(cp)) {
                symHits++
                if (samples.size < MAX_SAMPLE_GLYPHS) samples += cp
            }
        }
        if (symHits >= 6) scripts += FontScriptCoverage.SYMBOLS

        // Fallback for symbol/PUA-only fonts (e.g. OFFSYMSL.TTF or icon fonts): scan BMP ranges for any mapped glyphs
        if (samples.size < 24) {
            val scanRanges = listOf(0x0021..0x007E, 0x00A1..0x024F, 0x2000..0x27BF, 0xE000..0xE200, 0xF021..0xF0FF)
            for (range in scanRanges) {
                for (cp in range) {
                    if (samples.size >= 96) break
                    if (checker(cp)) samples += cp
                }
            }
        }

        return scripts to samples.take(MAX_SAMPLE_GLYPHS)
    }

    private fun buildCmapFormat4Checker(
        bytes: ByteArray,
        subOffset: Int,
        tableEnd: Int,
    ): ((Int) -> Boolean)? {
        if (subOffset + 14 > tableEnd) return null
        val segCountX2 = readU16(bytes, subOffset + 6)
        val segCount = segCountX2 / 2
        if (segCount <= 0) return null
        val endCodeStart = subOffset + 14
        val startCodeStart = endCodeStart + segCountX2 + 2
        val idDeltaStart = startCodeStart + segCountX2
        val idRangeOffsetStart = idDeltaStart + segCountX2
        if (idRangeOffsetStart + segCountX2 > tableEnd) return null

        val endCodes = IntArray(segCount) { i -> readU16(bytes, endCodeStart + i * 2) }
        val startCodes = IntArray(segCount) { i -> readU16(bytes, startCodeStart + i * 2) }
        val idDeltas = IntArray(segCount) { i -> readU16(bytes, idDeltaStart + i * 2).toShort().toInt() }
        val idRangeOffsets = IntArray(segCount) { i -> readU16(bytes, idRangeOffsetStart + i * 2) }

        return fun(cp: Int): Boolean {
            if (cp !in 0..0xFFFE) return false
            var lo = 0
            var hi = segCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                when {
                    cp > endCodes[mid] -> lo = mid + 1
                    cp < startCodes[mid] -> hi = mid - 1
                    else -> {
                        val rangeOff = idRangeOffsets[mid]
                        if (rangeOff == 0) {
                            val glyphId = (cp + idDeltas[mid]) and 0xFFFF
                            return glyphId != 0
                        }
                        val addr = idRangeOffsetStart + mid * 2 + rangeOff + (cp - startCodes[mid]) * 2
                        if (addr < subOffset || addr + 2 > tableEnd) return false
                        val rawGlyph = readU16(bytes, addr)
                        if (rawGlyph == 0) return false
                        return ((rawGlyph + idDeltas[mid]) and 0xFFFF) != 0
                    }
                }
            }
            return false
        }
    }

    private fun buildCmapFormat12Checker(
        bytes: ByteArray,
        subOffset: Int,
        tableEnd: Int,
    ): ((Int) -> Boolean)? {
        if (subOffset + 16 > tableEnd) return null
        val numGroups = readU32(bytes, subOffset + 12)
        if (numGroups <= 0 || numGroups > 1_000_000) return null
        val groupsStart = subOffset + 16
        if (groupsStart.toLong() + numGroups.toLong() * 12L > tableEnd.toLong()) return null

        val starts = IntArray(numGroups)
        val ends = IntArray(numGroups)
        for (i in 0 until numGroups) {
            val g = groupsStart + i * 12
            starts[i] = readU32(bytes, g)
            ends[i] = readU32(bytes, g + 4)
        }
        return fun(cp: Int): Boolean {
            var lo = 0
            var hi = numGroups - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                when {
                    cp > ends[mid] -> lo = mid + 1
                    cp < starts[mid] -> hi = mid - 1
                    else -> return true
                }
            }
            return false
        }
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readU32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
}
