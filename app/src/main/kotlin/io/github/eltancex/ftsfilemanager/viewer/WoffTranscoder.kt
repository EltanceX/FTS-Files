package io.github.eltancex.ftsfilemanager.viewer

import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater

/**
 * Pure-Kotlin transcoder converting WOFF 1.0 (`wOFF`) and WOFF 2.0 (`wOF2`, via MIT `org.brotli:dec`)
 * into standard OpenType/TrueType sfnt bytes loadable by Android's `Font.Builder` / `Typeface`
 * and inspectable by [FontInspector].
 *
 * Raw TTF / OTF / TTC / OTC inputs pass through unchanged.
 */
object WoffTranscoder {
    const val MAX_DECOMPRESSED_BYTES = 64 * 1024 * 1024 // 64 MiB safety cap

    private const val TAG_WOFF = 0x774F4646 // "wOFF"
    private const val TAG_WOF2 = 0x774F4632 // "wOF2"
    private const val TAG_TTCF = 0x74746366 // "ttcf"
    private const val TAG_GLYF = 0x676C7966 // "glyf"
    private const val TAG_LOCA = 0x6C6F6361 // "loca"
    private const val TAG_HMTX = 0x686D7478 // "hmtx"
    private const val TAG_HEAD = 0x68656164 // "head"
    private const val TAG_HHEA = 0x68686561 // "hhea"
    private const val TAG_MAXP = 0x6D617870 // "maxp"

    private val WOFF2_KNOWN_TAGS: Array<String> = arrayOf(
        "cmap", "head", "hhea", "hmtx", "maxp", "name", "OS/2", "post", "cvt ", "fpgm",
        "glyf", "loca", "prep", "CFF ", "VORG", "EBDT", "EBLC", "gasp", "hdmx", "kern",
        "LTSH", "PCLT", "VDMX", "vhea", "vmtx", "BASE", "GDEF", "GPOS", "GSUB", "EBSC",
        "JSTF", "MATH", "CBDT", "CBLC", "COLR", "CPAL", "SVG ", "sbix", "acnt", "avar",
        "bdat", "bloc", "bsln", "cvar", "fvar", "gvar", "hsty", "just", "lcar", "mort",
        "morx", "opbd", "prop", "trak", "Zapf", "Silf", "Glat", "Gloc", "Feat", "Sill",
    )

    data class TranscodeOutput(
        val sfntBytes: ByteArray,
        val wasTranscoded: Boolean,
        val sourceFormat: FontContainerFormat,
    )

    fun isWoff1(bytes: ByteArray): Boolean =
        bytes.size >= 44 && readU32(bytes, 0) == TAG_WOFF

    fun isWoff2(bytes: ByteArray): Boolean =
        bytes.size >= 48 && readU32(bytes, 0) == TAG_WOF2

    /**
     * Converts [bytes] to a standard sfnt/TTC byte array if it is WOFF1 or WOFF2,
     * or returns the original bytes untouched for native TTF/OTF/TTC/OTC.
     */
    fun transcodeToSfnt(bytes: ByteArray): TranscodeOutput {
        if (bytes.size < 12) {
            throw IOException("字体文件过小 (${bytes.size} B)，不是有效的字体文件")
        }
        return when (readU32(bytes, 0)) {
            TAG_WOFF -> TranscodeOutput(
                sfntBytes = decodeWoff1(bytes),
                wasTranscoded = true,
                sourceFormat = FontContainerFormat.WOFF,
            )
            TAG_WOF2 -> TranscodeOutput(
                sfntBytes = decodeWoff2(bytes),
                wasTranscoded = true,
                sourceFormat = FontContainerFormat.WOFF2,
            )
            else -> {
                val fmt = FontInspector.detectContainerFormat(bytes)
                    ?: throw IOException("未识别的字体容器魔数")
                TranscodeOutput(
                    sfntBytes = bytes,
                    wasTranscoded = false,
                    sourceFormat = fmt,
                )
            }
        }
    }

    /**
     * Decodes a WOFF 1.0 container (`wOFF`, zlib-compressed tables) to standard sfnt bytes.
     */
    fun decodeWoff1(bytes: ByteArray): ByteArray {
        if (bytes.size < 44 || readU32(bytes, 0) != TAG_WOFF) {
            throw IOException("无效的 WOFF 1.0 文件头")
        }
        val flavor = readU32(bytes, 4)
        val numTables = readU16(bytes, 12)
        if (numTables <= 0 || numTables > 512) {
            throw IOException("WOFF 1.0 表数量异常: $numTables")
        }
        val dirEnd = 44 + numTables * 20
        if (dirEnd > bytes.size) {
            throw IOException("WOFF 1.0 表目录被截断")
        }

        val tables = ArrayList<SfntTable>(numTables)
        var totalDecoded = 0L
        for (i in 0 until numTables) {
            val base = 44 + i * 20
            val tag = readU32(bytes, base)
            val offset = readU32(bytes, base + 4)
            val compLength = readU32(bytes, base + 8)
            val origLength = readU32(bytes, base + 12)
            if (offset < 0 || compLength < 0 || origLength < 0 ||
                offset.toLong() + compLength.toLong() > bytes.size.toLong()
            ) {
                throw IOException("WOFF 1.0 表数据越界 (table #$i)")
            }
            totalDecoded += origLength.toLong()
            if (totalDecoded > MAX_DECOMPRESSED_BYTES) {
                throw IOException("WOFF 1.0 解压总大小超出安全限制 (64 MiB)")
            }
            val data = if (compLength == origLength) {
                bytes.copyOfRange(offset, offset + compLength)
            } else if (compLength < origLength) {
                inflateZlib(bytes, offset, compLength, origLength)
            } else {
                throw IOException("WOFF 1.0 表压缩长度大于原始长度")
            }
            tables += SfntTable(tag = tag, data = data)
        }
        return assembleSfnt(flavor, tables)
    }

    /**
     * Decodes a WOFF 2.0 container (`wOF2`, Brotli-compressed stream + glyf/loca/hmtx reconstruction)
     * to standard sfnt (or TTC) bytes.
     */
    fun decodeWoff2(bytes: ByteArray): ByteArray {
        if (bytes.size < 48 || readU32(bytes, 0) != TAG_WOF2) {
            throw IOException("无效的 WOFF 2.0 文件头")
        }
        val flavor = readU32(bytes, 4)
        val numTables = readU16(bytes, 12)
        val totalCompressedSize = readU32(bytes, 20)
        if (numTables <= 0 || numTables > 1024) {
            throw IOException("WOFF 2.0 表数量异常: $numTables")
        }
        if (totalCompressedSize <= 0 || totalCompressedSize > bytes.size) {
            throw IOException("WOFF 2.0 压缩流长度异常: $totalCompressedSize")
        }

        val reader = ByteCursor(bytes, 48)
        val dirEntries = ArrayList<Woff2DirEntry>(numTables)
        for (i in 0 until numTables) {
            val flags = reader.readU8()
            val knownIdx = flags and 0x3F
            val transformVersion = (flags ushr 6) and 0x03
            val tag = if (knownIdx == 63) {
                reader.readU32()
            } else if (knownIdx < WOFF2_KNOWN_TAGS.size) {
                tagFromAscii(WOFF2_KNOWN_TAGS[knownIdx])
            } else {
                throw IOException("WOFF 2.0 保留的表索引: $knownIdx")
            }
            val origLength = reader.readUIntBase128()
            val isTransformed = when (tag) {
                TAG_GLYF, TAG_LOCA -> transformVersion != 3
                TAG_HMTX -> transformVersion == 1
                else -> transformVersion != 0
            }
            val transformLength = if (isTransformed) reader.readUIntBase128() else origLength
            dirEntries += Woff2DirEntry(
                tag = tag,
                transformVersion = transformVersion,
                isTransformed = isTransformed,
                origLength = origLength,
                transformLength = transformLength,
            )
        }

        val collectionFonts: List<Woff2CollectionFont>? = if (flavor == TAG_TTCF) {
            val ttcVersion = reader.readU32()
            val numFonts = reader.read255UInt16()
            val list = ArrayList<Woff2CollectionFont>(numFonts)
            for (f in 0 until numFonts) {
                val fTables = reader.read255UInt16()
                val fFlavor = reader.readU32()
                val indices = IntArray(fTables) { reader.read255UInt16() }
                list += Woff2CollectionFont(ttcVersion, fFlavor, indices)
            }
            list
        } else {
            null
        }

        val compressedOffset = reader.pos
        if (compressedOffset + totalCompressedSize > bytes.size) {
            throw IOException("WOFF 2.0 压缩数据区被截断")
        }

        val decompressed = decompressBrotli(bytes, compressedOffset, totalCompressedSize)
        val streamCursor = ByteCursor(decompressed, 0)

        // Slice raw table payloads in directory order
        val rawSlices = Array<ByteArray>(numTables) { idx ->
            val entry = dirEntries[idx]
            val len = entry.transformLength
            if (len == 0) {
                ByteArray(0)
            } else {
                streamCursor.readBytes(len)
            }
        }

        // Reconstruct tables per font (single font or TTC collection)
        if (collectionFonts == null) {
            val rebuilt = reconstructSingleFontTables(dirEntries, rawSlices, (0 until numTables).toList())
            return assembleSfnt(flavor, rebuilt)
        } else {
            val fontsTables = ArrayList<Pair<Int, List<SfntTable>>>(collectionFonts.size)
            for (cf in collectionFonts) {
                val rebuilt = reconstructSingleFontTables(dirEntries, rawSlices, cf.tableIndices.toList())
                fontsTables += cf.flavor to rebuilt
            }
            return assembleTtc(collectionFonts.firstOrNull()?.ttcVersion ?: 0x00010000, fontsTables)
        }
    }

    private fun reconstructSingleFontTables(
        dirEntries: List<Woff2DirEntry>,
        rawSlices: Array<ByteArray>,
        indices: List<Int>,
    ): List<SfntTable> {
        val byTag = LinkedHashMap<Int, Pair<Woff2DirEntry, ByteArray>>()
        for (idx in indices) {
            if (idx !in dirEntries.indices) throw IOException("WOFF 2.0 表索引越界: $idx")
            val entry = dirEntries[idx]
            byTag[entry.tag] = entry to rawSlices[idx]
        }

        var rebuiltGlyf: ByteArray? = null
        var rebuiltLoca: ByteArray? = null
        var glyphXmins: ShortArray? = null

        val glyfPair = byTag[TAG_GLYF]
        if (glyfPair != null && glyfPair.first.isTransformed) {
            val locaPair = byTag[TAG_LOCA]
            if (locaPair == null || !locaPair.first.isTransformed) {
                throw IOException("WOFF 2.0 缺少配对的变换 loca 表")
            }
            val result = reconstructGlyfAndLoca(glyfPair.second)
            rebuiltGlyf = result.glyfBytes
            rebuiltLoca = result.locaBytes
            glyphXmins = result.xMins

            // Patch head.indexToLocFormat (offset 50) to match reconstructed loca format
            val headPair = byTag[TAG_HEAD]
            if (headPair != null && headPair.second.size >= 52) {
                val headCopy = headPair.second.copyOf()
                writeU16(headCopy, 50, result.indexFormat)
                byTag[TAG_HEAD] = headPair.first to headCopy
            }
        }

        val hmtxPair = byTag[TAG_HMTX]
        val rebuiltHmtx: ByteArray? = if (hmtxPair != null && hmtxPair.first.isTransformed) {
            val hheaBytes = byTag[TAG_HHEA]?.second
                ?: throw IOException("WOFF 2.0 重建 hmtx 缺少 hhea 表")
            val maxpBytes = byTag[TAG_MAXP]?.second
                ?: throw IOException("WOFF 2.0 重建 hmtx 缺少 maxp 表")
            val xMins = glyphXmins
                ?: throw IOException("WOFF 2.0 重建 hmtx 缺少 glyf xMin 信息")
            reconstructHmtx(hmtxPair.second, hheaBytes, maxpBytes, xMins)
        } else {
            null
        }

        val out = ArrayList<SfntTable>(byTag.size)
        for ((tag, pair) in byTag) {
            val data = when (tag) {
                TAG_GLYF -> rebuiltGlyf ?: pair.second
                TAG_LOCA -> rebuiltLoca ?: pair.second
                TAG_HMTX -> rebuiltHmtx ?: pair.second
                else -> pair.second
            }
            out += SfntTable(tag = tag, data = data)
        }
        return out
    }

    private data class ReconstructedGlyf(
        val glyfBytes: ByteArray,
        val locaBytes: ByteArray,
        val indexFormat: Int,
        val xMins: ShortArray,
    )

    private fun reconstructGlyfAndLoca(data: ByteArray): ReconstructedGlyf {
        if (data.size < 36) throw IOException("WOFF 2.0 glyf 表头不完整")
        val hdr = ByteCursor(data, 0)
        hdr.readU16() // version (0)
        val optionFlags = hdr.readU16()
        val numGlyphs = hdr.readU16()
        val indexFormat = hdr.readU16() // 0 = short (offset/2), 1 = long (offset)
        val nContourSize = hdr.readU32()
        val nPointsSize = hdr.readU32()
        val flagSize = hdr.readU32()
        val glyphSize = hdr.readU32()
        val compositeSize = hdr.readU32()
        val bboxSize = hdr.readU32()
        val instructionSize = hdr.readU32()

        val hasOverlapBitmap = (optionFlags and 0x0001) != 0
        val overlapBitmapSize = if (hasOverlapBitmap) (numGlyphs + 7) / 8 else 0

        var off = 36
        fun subCursor(size: Int, label: String): ByteCursor {
            if (size < 0 || off + size > data.size) {
                throw IOException("WOFF 2.0 glyf 子流越界: $label ($size)")
            }
            val c = ByteCursor(data, off, off + size)
            off += size
            return c
        }

        val nContourStream = subCursor(nContourSize, "nContour")
        val nPointsStream = subCursor(nPointsSize, "nPoints")
        val flagStream = subCursor(flagSize, "flag")
        val glyphStream = subCursor(glyphSize, "glyph")
        val compositeStream = subCursor(compositeSize, "composite")
        val bboxStream = subCursor(bboxSize, "bbox")
        val instructionStream = subCursor(instructionSize, "instruction")
        val overlapBitmapOffset = off
        if (hasOverlapBitmap && overlapBitmapOffset + overlapBitmapSize > data.size) {
            throw IOException("WOFF 2.0 glyf overlapBitmap 越界")
        }

        val bboxBitmapLen = ((numGlyphs + 31) / 32) * 4
        if (bboxBitmapLen > bboxSize) {
            throw IOException("WOFF 2.0 bboxBitmap 越界")
        }
        val bboxBitmapStart = bboxStream.pos
        bboxStream.skip(bboxBitmapLen)

        val glyfOut = ByteArrayOutputStream(maxOf(1024, data.size * 2))
        val offsets = IntArray(numGlyphs + 1)
        val xMins = ShortArray(numGlyphs)

        for (g in 0 until numGlyphs) {
            offsets[g] = glyfOut.size()
            val nContours = nContourStream.readI16()
            val hasExplicitBbox = ((data[bboxBitmapStart + (g ushr 3)].toInt() and (0x80 ushr (g and 7))) != 0)

            if (nContours == 0) {
                // Empty glyph
                xMins[g] = 0
                if (hasExplicitBbox) {
                    bboxStream.skip(8)
                }
                continue
            }

            if (nContours > 0) {
                // Simple glyph
                val endPts = IntArray(nContours)
                var totalPoints = 0
                for (c in 0 until nContours) {
                    val pts = nPointsStream.read255UInt16()
                    totalPoints += pts
                    endPts[c] = totalPoints - 1
                }
                val onCurve = BooleanArray(totalPoints)
                val xs = IntArray(totalPoints)
                val ys = IntArray(totalPoints)
                var curX = 0
                var curY = 0
                var calcMinX = Int.MAX_VALUE
                var calcMaxX = Int.MIN_VALUE
                var calcMinY = Int.MAX_VALUE
                var calcMaxY = Int.MIN_VALUE

                for (p in 0 until totalPoints) {
                    val rawFlag = flagStream.readU8()
                    onCurve[p] = (rawFlag and 0x80) == 0
                    val f = rawFlag and 0x7F
                    val dx: Int
                    val dy: Int
                    when {
                        f < 10 -> {
                            val b0 = glyphStream.readU8()
                            val sign = if ((f and 1) == 0) -1 else 1
                            dx = 0
                            dy = sign * ((f ushr 1) * 256 + b0)
                        }
                        f < 20 -> {
                            val b0 = glyphStream.readU8()
                            val sign = if ((f and 1) == 0) -1 else 1
                            dx = sign * (((f - 10) ushr 1) * 256 + b0)
                            dy = 0
                        }
                        f < 84 -> {
                            val b0 = glyphStream.readU8()
                            val idx = f - 20
                            val dxSign = if ((idx and 1) == 0) -1 else 1
                            val dySign = if ((idx and 2) == 0) -1 else 1
                            val dxGroup = (idx ushr 4) and 3
                            val dyGroup = (idx ushr 2) and 3
                            dx = dxSign * (dxGroup * 16 + 1 + ((b0 ushr 4) and 0x0F))
                            dy = dySign * (dyGroup * 16 + 1 + (b0 and 0x0F))
                        }
                        f < 120 -> {
                            val b0 = glyphStream.readU8()
                            val b1 = glyphStream.readU8()
                            val idx = f - 84
                            val dxSign = if ((idx and 1) == 0) -1 else 1
                            val dySign = if ((idx and 2) == 0) -1 else 1
                            val group = idx ushr 2
                            val dxGroup = group / 3
                            val dyGroup = group % 3
                            dx = dxSign * (dxGroup * 256 + 1 + b0)
                            dy = dySign * (dyGroup * 256 + 1 + b1)
                        }
                        f < 124 -> {
                            val b0 = glyphStream.readU8()
                            val b1 = glyphStream.readU8()
                            val b2 = glyphStream.readU8()
                            val idx = f - 120
                            val dxSign = if ((idx and 1) == 0) -1 else 1
                            val dySign = if ((idx and 2) == 0) -1 else 1
                            val xVal = (b0 shl 4) or ((b1 ushr 4) and 0x0F)
                            val yVal = ((b1 and 0x0F) shl 8) or b2
                            dx = dxSign * xVal
                            dy = dySign * yVal
                        }
                        else -> {
                            val b0 = glyphStream.readU8()
                            val b1 = glyphStream.readU8()
                            val b2 = glyphStream.readU8()
                            val b3 = glyphStream.readU8()
                            val idx = f - 124
                            val dxSign = if ((idx and 1) == 0) -1 else 1
                            val dySign = if ((idx and 2) == 0) -1 else 1
                            dx = dxSign * ((b0 shl 8) or b1)
                            dy = dySign * ((b2 shl 8) or b3)
                        }
                    }
                    curX += dx
                    curY += dy
                    xs[p] = curX
                    ys[p] = curY
                    if (curX < calcMinX) calcMinX = curX
                    if (curX > calcMaxX) calcMaxX = curX
                    if (curY < calcMinY) calcMinY = curY
                    if (curY > calcMaxY) calcMaxY = curY
                }

                val instrLen = glyphStream.read255UInt16()
                val instrBytes = if (instrLen > 0) instructionStream.readBytes(instrLen) else ByteArray(0)

                val xMin: Int
                val yMin: Int
                val xMax: Int
                val yMax: Int
                if (hasExplicitBbox) {
                    xMin = bboxStream.readI16()
                    yMin = bboxStream.readI16()
                    xMax = bboxStream.readI16()
                    yMax = bboxStream.readI16()
                } else if (totalPoints > 0) {
                    xMin = calcMinX
                    yMin = calcMinY
                    xMax = calcMaxX
                    yMax = calcMaxY
                } else {
                    xMin = 0; yMin = 0; xMax = 0; yMax = 0
                }
                xMins[g] = xMin.toShort()

                val isOverlapSimple = hasOverlapBitmap &&
                    ((data[overlapBitmapOffset + (g ushr 3)].toInt() and (0x80 ushr (g and 7))) != 0)

                // Write standard TrueType simple glyph header + endPts + instructions + flags/coords
                writeBe16(glyfOut, nContours)
                writeBe16(glyfOut, xMin)
                writeBe16(glyfOut, yMin)
                writeBe16(glyfOut, xMax)
                writeBe16(glyfOut, yMax)
                for (c in 0 until nContours) {
                    writeBe16(glyfOut, endPts[c])
                }
                writeBe16(glyfOut, instrLen)
                if (instrLen > 0) glyfOut.write(instrBytes)

                val flagOut = ByteArray(totalPoints)
                val xOut = ByteArrayOutputStream(totalPoints * 2)
                val yOut = ByteArrayOutputStream(totalPoints * 2)
                var prevX = 0
                var prevY = 0
                for (p in 0 until totalPoints) {
                    var tf = if (onCurve[p]) 0x01 else 0x00
                    if (p == 0 && isOverlapSimple) tf = tf or 0x40
                    val dx = xs[p] - prevX
                    val dy = ys[p] - prevY
                    prevX = xs[p]
                    prevY = ys[p]

                    when {
                        dx == 0 -> tf = tf or 0x10 // X_IS_SAME
                        dx in -255..255 -> {
                            tf = tf or 0x02 // X_SHORT_VECTOR
                            if (dx > 0) tf = tf or 0x10 // POSITIVE_X_SHORT_VECTOR
                            xOut.write(kotlin.math.abs(dx))
                        }
                        else -> writeBe16(xOut, dx)
                    }
                    when {
                        dy == 0 -> tf = tf or 0x20 // Y_IS_SAME
                        dy in -255..255 -> {
                            tf = tf or 0x04 // Y_SHORT_VECTOR
                            if (dy > 0) tf = tf or 0x20 // POSITIVE_Y_SHORT_VECTOR
                            yOut.write(kotlin.math.abs(dy))
                        }
                        else -> writeBe16(yOut, dy)
                    }
                    flagOut[p] = tf.toByte()
                }
                glyfOut.write(flagOut)
                glyfOut.write(xOut.toByteArray())
                glyfOut.write(yOut.toByteArray())
                padTo4(glyfOut)
            } else if (nContours == -1) {
                // Composite glyph
                if (!hasExplicitBbox) {
                    throw IOException("WOFF 2.0 复合字形 #$g 缺少显式 bbox")
                }
                val xMin = bboxStream.readI16()
                val yMin = bboxStream.readI16()
                val xMax = bboxStream.readI16()
                val yMax = bboxStream.readI16()
                xMins[g] = xMin.toShort()

                val compBuf = ByteArrayOutputStream(64)
                var haveInstructions = false
                while (true) {
                    val compFlags = compositeStream.readU16()
                    val glyphIdx = compositeStream.readU16()
                    writeBe16(compBuf, compFlags)
                    writeBe16(compBuf, glyphIdx)
                    if ((compFlags and 0x0100) != 0) haveInstructions = true

                    val argBytes = if ((compFlags and 0x0001) != 0) 4 else 2
                    compBuf.write(compositeStream.readBytes(argBytes))

                    val scaleBytes = when {
                        (compFlags and 0x0008) != 0 -> 2 // WE_HAVE_A_SCALE
                        (compFlags and 0x0040) != 0 -> 4 // WE_HAVE_AN_X_AND_Y_SCALE
                        (compFlags and 0x0080) != 0 -> 8 // WE_HAVE_A_TWO_BY_TWO
                        else -> 0
                    }
                    if (scaleBytes > 0) {
                        compBuf.write(compositeStream.readBytes(scaleBytes))
                    }
                    if ((compFlags and 0x0020) == 0) break // MORE_COMPONENTS
                }

                writeBe16(glyfOut, -1)
                writeBe16(glyfOut, xMin)
                writeBe16(glyfOut, yMin)
                writeBe16(glyfOut, xMax)
                writeBe16(glyfOut, yMax)
                glyfOut.write(compBuf.toByteArray())
                if (haveInstructions) {
                    val instrLen = glyphStream.read255UInt16()
                    writeBe16(glyfOut, instrLen)
                    if (instrLen > 0) {
                        glyfOut.write(instructionStream.readBytes(instrLen))
                    }
                }
                padTo4(glyfOut)
            } else {
                throw IOException("WOFF 2.0 无效的 nContours 值: $nContours")
            }
        }
        offsets[numGlyphs] = glyfOut.size()

        val glyfBytes = glyfOut.toByteArray()
        // If short format overflows (max offset > 131070), promote safely to long format (indexFormat = 1)
        val effectiveIndexFormat = if (indexFormat == 0 && glyfBytes.size <= 0x1FFFE) 0 else 1
        val locaBytes = if (effectiveIndexFormat == 0) {
            ByteArray((numGlyphs + 1) * 2).also { out ->
                for (i in 0..numGlyphs) {
                    writeU16(out, i * 2, offsets[i] ushr 1)
                }
            }
        } else {
            ByteArray((numGlyphs + 1) * 4).also { out ->
                for (i in 0..numGlyphs) {
                    writeU32(out, i * 4, offsets[i])
                }
            }
        }

        return ReconstructedGlyf(
            glyfBytes = glyfBytes,
            locaBytes = locaBytes,
            indexFormat = effectiveIndexFormat,
            xMins = xMins,
        )
    }

    private fun reconstructHmtx(
        transformedHmtx: ByteArray,
        hheaBytes: ByteArray,
        maxpBytes: ByteArray,
        glyphXmins: ShortArray,
    ): ByteArray {
        if (hheaBytes.size < 36 || maxpBytes.size < 6 || transformedHmtx.isEmpty()) {
            throw IOException("WOFF 2.0 hmtx 重建元数据不足")
        }
        val numHMetrics = readU16(hheaBytes, 34)
        val numGlyphs = readU16(maxpBytes, 4)
        if (numHMetrics <= 0 || numHMetrics > numGlyphs) {
            throw IOException("WOFF 2.0 hhea.numberOfHMetrics 异常: $numHMetrics / $numGlyphs")
        }
        val c = ByteCursor(transformedHmtx, 0)
        val flags = c.readU8()
        val proportionalLsbOmitted = (flags and 0x01) != 0
        val monoLsbOmitted = (flags and 0x02) != 0

        val advances = IntArray(numHMetrics) { c.readU16() }
        val lsbs = ShortArray(numGlyphs)
        for (i in 0 until numHMetrics) {
            lsbs[i] = if (proportionalLsbOmitted) {
                glyphXmins.getOrElse(i) { 0 }
            } else {
                c.readI16().toShort()
            }
        }
        for (i in numHMetrics until numGlyphs) {
            lsbs[i] = if (monoLsbOmitted) {
                glyphXmins.getOrElse(i) { 0 }
            } else {
                c.readI16().toShort()
            }
        }

        val out = ByteArray(numHMetrics * 4 + (numGlyphs - numHMetrics) * 2)
        var pos = 0
        for (i in 0 until numHMetrics) {
            writeU16(out, pos, advances[i])
            writeU16(out, pos + 2, lsbs[i].toInt() and 0xFFFF)
            pos += 4
        }
        for (i in numHMetrics until numGlyphs) {
            writeU16(out, pos, lsbs[i].toInt() and 0xFFFF)
            pos += 2
        }
        return out
    }

    private fun assembleSfnt(flavor: Int, rawTables: List<SfntTable>): ByteArray {
        val sorted = rawTables.sortedBy { it.tag.toLong() and 0xFFFFFFFFL }
        val numTables = sorted.size
        val (searchRange, entrySelector, rangeShift) = sfntSearchParams(numTables)

        val headerSize = 12 + numTables * 16
        var totalSize = headerSize
        val tableOffsets = IntArray(numTables)
        for (i in 0 until numTables) {
            tableOffsets[i] = totalSize
            totalSize += align4(sorted[i].data.size)
        }

        val out = ByteArray(totalSize)
        writeU32(out, 0, flavor)
        writeU16(out, 4, numTables)
        writeU16(out, 6, searchRange)
        writeU16(out, 8, entrySelector)
        writeU16(out, 10, rangeShift)

        var headOffset = -1
        for (i in 0 until numTables) {
            val t = sorted[i]
            val off = tableOffsets[i]
            val dataCopy = if (t.tag == TAG_HEAD && t.data.size >= 12) {
                headOffset = off
                t.data.copyOf().also { writeU32(it, 8, 0) }
            } else {
                t.data
            }
            System.arraycopy(dataCopy, 0, out, off, dataCopy.size)
            val recPos = 12 + i * 16
            writeU32(out, recPos, t.tag)
            writeU32(out, recPos + 4, computeSfntChecksum(dataCopy))
            writeU32(out, recPos + 8, off)
            writeU32(out, recPos + 12, dataCopy.size)
        }

        if (headOffset >= 0 && headOffset + 12 <= out.size) {
            val wholeChecksum = computeSfntChecksum(out)
            val adjustment = (0xB1B0AFBAL - (wholeChecksum.toLong() and 0xFFFFFFFFL)).toInt()
            writeU32(out, headOffset + 8, adjustment)
        }
        return out
    }

    private fun assembleTtc(ttcVersion: Int, fonts: List<Pair<Int, List<SfntTable>>>): ByteArray {
        val numFonts = fonts.size
        val ttcHeaderSize = 12 + numFonts * 4
        val sfntBlobs = fonts.map { (flavor, tables) -> assembleSfnt(flavor, tables) }
        var totalSize = ttcHeaderSize
        val fontOffsets = IntArray(numFonts)
        for (i in 0 until numFonts) {
            fontOffsets[i] = totalSize
            totalSize += align4(sfntBlobs[i].size)
        }

        val out = ByteArray(totalSize)
        writeU32(out, 0, TAG_TTCF)
        writeU32(out, 4, if (ttcVersion == 0x00020000) 0x00010000 else ttcVersion)
        writeU32(out, 8, numFonts)
        for (i in 0 until numFonts) {
            val baseOff = fontOffsets[i]
            writeU32(out, 12 + i * 4, baseOff)
            val blob = sfntBlobs[i]
            System.arraycopy(blob, 0, out, baseOff, blob.size)
            // Adjust each table record's offset inside the embedded sfnt to be TTC-relative
            val nTables = readU16(blob, 4)
            for (t in 0 until nTables) {
                val recOffPos = baseOff + 12 + t * 16 + 8
                val localTableOff = readU32(out, recOffPos)
                writeU32(out, recOffPos, localTableOff + baseOff)
            }
        }
        return out
    }

    private fun inflateZlib(src: ByteArray, offset: Int, compLen: Int, origLen: Int): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(src, offset, compLen)
            val out = ByteArray(origLen)
            var written = 0
            while (written < origLen && !inflater.finished()) {
                val n = inflater.inflate(out, written, origLen - written)
                if (n <= 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    written += n
                }
            }
            if (written != origLen) {
                throw IOException("WOFF 1.0 zlib 解压长度不匹配 ($written != $origLen)")
            }
            out
        } catch (err: Exception) {
            if (err is IOException) throw err
            throw IOException("WOFF 1.0 zlib 解压失败: ${err.message}", err)
        } finally {
            inflater.end()
        }
    }

    private fun decompressBrotli(src: ByteArray, offset: Int, length: Int): ByteArray {
        return try {
            BrotliInputStream(ByteArrayInputStream(src, offset, length)).use { bis ->
                val out = ByteArrayOutputStream(minOf(length * 3, 4 * 1024 * 1024))
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = bis.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_DECOMPRESSED_BYTES) {
                        throw IOException("WOFF 2.0 Brotli 解压超出安全限制 (64 MiB)")
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (err: Exception) {
            if (err is IOException) throw err
            throw IOException("WOFF 2.0 Brotli 解压失败: ${err.message}", err)
        }
    }

    private fun sfntSearchParams(numTables: Int): Triple<Int, Int, Int> {
        var maxPow2 = 1
        var entrySelector = 0
        while ((maxPow2 shl 1) <= numTables) {
            maxPow2 = maxPow2 shl 1
            entrySelector++
        }
        val searchRange = maxPow2 * 16
        val rangeShift = numTables * 16 - searchRange
        return Triple(searchRange, entrySelector, rangeShift)
    }

    private fun computeSfntChecksum(data: ByteArray): Int {
        var sum = 0L
        var i = 0
        val n = data.size
        while (i + 3 < n) {
            val word = ((data[i].toInt() and 0xFF) shl 24) or
                ((data[i + 1].toInt() and 0xFF) shl 16) or
                ((data[i + 2].toInt() and 0xFF) shl 8) or
                (data[i + 3].toInt() and 0xFF)
            sum = (sum + (word.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            i += 4
        }
        if (i < n) {
            var tail = 0
            var shift = 24
            while (i < n) {
                tail = tail or ((data[i].toInt() and 0xFF) shl shift)
                shift -= 8
                i++
            }
            sum = (sum + (tail.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        }
        return sum.toInt()
    }

    private fun align4(value: Int): Int = (value + 3) and 3.inv()

    private fun padTo4(out: ByteArrayOutputStream) {
        val rem = out.size() and 3
        if (rem != 0) {
            repeat(4 - rem) { out.write(0) }
        }
    }

    private fun writeBe16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun tagFromAscii(tag: String): Int {
        val b = tag.toByteArray(StandardCharsets.US_ASCII)
        return ((b[0].toInt() and 0xFF) shl 24) or
            ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or
            (b[3].toInt() and 0xFF)
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readU32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun writeU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeU32(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 24) and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 3] = (value and 0xFF).toByte()
    }

    private data class SfntTable(val tag: Int, val data: ByteArray)

    private data class Woff2DirEntry(
        val tag: Int,
        val transformVersion: Int,
        val isTransformed: Boolean,
        val origLength: Int,
        val transformLength: Int,
    )

    private data class Woff2CollectionFont(
        val ttcVersion: Int,
        val flavor: Int,
        val tableIndices: IntArray,
    )

    private class ByteCursor(
        private val data: ByteArray,
        var pos: Int,
        private val limit: Int = data.size,
    ) {
        private fun ensure(count: Int) {
            if (count < 0 || pos + count > limit) {
                throw IOException("WOFF 2.0 数据流意外结束 (need $count at $pos/$limit)")
            }
        }

        fun skip(count: Int) {
            ensure(count)
            pos += count
        }

        fun readU8(): Int {
            ensure(1)
            return data[pos++].toInt() and 0xFF
        }

        fun readU16(): Int {
            ensure(2)
            val v = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2
            return v
        }

        fun readI16(): Int = readU16().toShort().toInt()

        fun readU32(): Int {
            ensure(4)
            val v = ((data[pos].toInt() and 0xFF) shl 24) or
                ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            pos += 4
            return v
        }

        fun readBytes(count: Int): ByteArray {
            ensure(count)
            val out = data.copyOfRange(pos, pos + count)
            pos += count
            return out
        }

        fun read255UInt16(): Int {
            val code = readU8()
            return when (code) {
                253 -> readU16()
                255 -> 253 + readU8()
                254 -> 506 + readU8()
                else -> code
            }
        }

        fun readUIntBase128(): Int {
            var accum = 0L
            for (i in 0 until 5) {
                val b = readU8()
                if (i == 0 && b == 0x80) {
                    throw IOException("WOFF 2.0 UIntBase128 包含非法前导零")
                }
                if ((accum and 0xFE000000L) != 0L) {
                    throw IOException("WOFF 2.0 UIntBase128 溢出")
                }
                accum = (accum shl 7) or (b and 0x7F).toLong()
                if ((b and 0x80) == 0) {
                    if (accum > Int.MAX_VALUE) {
                        throw IOException("WOFF 2.0 UIntBase128 超出范围")
                    }
                    return accum.toInt()
                }
            }
            throw IOException("WOFF 2.0 UIntBase128 超过 5 字节")
        }
    }
}
