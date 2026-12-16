package io.github.eltancex.ftsfilemanager.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ImpersonationLevel
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.NamedPipe
import com.hierynomus.smbj.share.PipeShare
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.EnumSet

/**
 * Pure-Kotlin DCE/RPC v5 (`srvsvc` Opnum 15 `NetrShareEnum`, Level 1) share enumerator over SMB `IPC$`.
 *
 * Avoids adding external RPC dependencies while supporting Windows 10/11, Samba, TrueNAS, Synology,
 * and QNAP SMB servers, including multi-fragment DCE/RPC responses and UTF-16LE Unicode share names.
 */
object SmbShareEnumerator {
    private const val DCE_RPC_VERSION_MAJOR: Byte = 5
    private const val DCE_RPC_VERSION_MINOR: Byte = 0
    private const val PTYPE_REQUEST: Int = 0
    private const val PTYPE_RESPONSE: Int = 2
    private const val PTYPE_FAULT: Int = 3
    private const val PTYPE_BIND: Int = 11
    private const val PTYPE_BIND_ACK: Int = 12
    private const val PTYPE_BIND_NAK: Int = 13

    private const val PFC_FIRST_FRAG: Int = 0x01
    private const val PFC_LAST_FRAG: Int = 0x02

    private const val OPNUM_NETR_SHARE_ENUM: Short = 15

    const val STYPE_DISKTREE: Int = 0x00000000
    const val STYPE_PRINTQ: Int = 0x00000001
    const val STYPE_DEVICE: Int = 0x00000002
    const val STYPE_IPC: Int = 0x00000003
    const val STYPE_TYPE_MASK: Int = 0x0FFFFFFF
    const val STYPE_SPECIAL_MASK: Int = Int.MIN_VALUE // 0x80000000

    /** srvsvc abstract syntax UUID: 4b324fc8-1670-01d3-1278-5a47bf6ee188 v3.0 */
    private val SRVSVC_UUID_BYTES = byteArrayOf(
        0xC8.toByte(), 0x4F, 0x32, 0x4B,
        0x70, 0x16,
        0xD3.toByte(), 0x01,
        0x12, 0x78, 0x5A, 0x47, 0xBF.toByte(), 0x6E, 0xE1.toByte(), 0x88.toByte(),
    )

    /** NDR 32-bit transfer syntax UUID: 8a885d04-1ceb-11c9-9fe8-08002b104860 v2.0 */
    private val NDR_UUID_BYTES = byteArrayOf(
        0x04, 0x5D, 0x88.toByte(), 0x8A.toByte(),
        0xEB.toByte(), 0x1C,
        0xC9.toByte(), 0x11,
        0x9F.toByte(), 0xE8.toByte(), 0x08, 0x00, 0x2B, 0x10, 0x48, 0x60,
    )

    data class ShareInfo(
        val name: String,
        val typeFlags: Int,
        val remark: String,
    ) {
        val baseType: Int get() = typeFlags and STYPE_TYPE_MASK
        val isDiskShare: Boolean get() = baseType == STYPE_DISKTREE
        val isSpecial: Boolean get() = (typeFlags and STYPE_SPECIAL_MASK) != 0 || name.endsWith('$')
    }

    /**
     * Connects to `IPC$` on an already-authenticated SMB [session] and enumerates shares via `srvsvc`.
     */
    fun enumerateShares(session: Session, serverHost: String): List<ShareInfo> {
        val rawShare = session.connectShare("IPC$")
        val ipcShare = rawShare as? PipeShare
            ?: run {
                runCatching { rawShare.close() }
                throw IOException("服务器未返回有效的 IPC$ 管道共享")
            }
        try {
            val pipe = openSrvSvcPipe(ipcShare)
            try {
                // 1. Bind to srvsvc v3.0 / NDR v2.0
                val bindPdu = buildBindPdu(callId = 1)
                val bindResp = transactSinglePdu(pipe, bindPdu)
                parseBindAck(bindResp)

                // 2. Call NetrShareEnum (Opnum 15, Level 1)
                val reqPdu = buildNetrShareEnumRequestPdu(serverHost = serverHost, callId = 2)
                val stubBytes = callRequestAndReassembleStub(pipe, reqPdu)
                return parseNetrShareEnumLevel1Response(stubBytes)
            } finally {
                runCatching { pipe.close() }
            }
        } finally {
            runCatching { ipcShare.close() }
        }
    }

    private fun openSrvSvcPipe(ipcShare: PipeShare): NamedPipe {
        val accessCandidates = listOf(
            EnumSet.of(AccessMask.MAXIMUM_ALLOWED),
            EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
            EnumSet.of(AccessMask.FILE_READ_DATA, AccessMask.FILE_WRITE_DATA),
        )
        var lastErr: Exception? = null
        for (mask in accessCandidates) {
            try {
                return ipcShare.open(
                    "srvsvc",
                    SMB2ImpersonationLevel.Impersonation,
                    mask,
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
            } catch (err: Exception) {
                lastErr = err
            }
        }
        throw IOException("无法打开 SMB srvsvc 管道枚举共享: ${lastErr?.message ?: "权限不足"}", lastErr)
    }

    private fun transactSinglePdu(pipe: NamedPipe, requestPdu: ByteArray): ByteArray {
        val firstChunk = try {
            pipe.transact(requestPdu)
        } catch (_: Exception) {
            pipe.write(requestPdu)
            readPipeChunk(pipe)
        }
        if (firstChunk.size < 16) {
            throw IOException("DCE/RPC 响应头不完整 (${firstChunk.size} 字节)")
        }
        val fragLen = u16Le(firstChunk, 8)
        if (firstChunk.size >= fragLen) {
            return firstChunk.copyOf(fragLen)
        }
        val out = ByteArrayOutputStream(fragLen)
        out.write(firstChunk)
        while (out.size() < fragLen) {
            val more = readPipeChunk(pipe)
            if (more.isEmpty()) break
            out.write(more)
        }
        return out.toByteArray()
    }

    private fun callRequestAndReassembleStub(pipe: NamedPipe, requestPdu: ByteArray): ByteArray {
        pipe.write(requestPdu)
        val reassembledStub = ByteArrayOutputStream(4096)
        val pending = ByteArrayOutputStream(4096)
        var guardFrags = 0

        while (guardFrags < 256) {
            guardFrags++
            // Ensure at least 16-byte common header
            while (pending.size() < 16) {
                val chunk = readPipeChunk(pipe)
                if (chunk.isEmpty()) throw IOException("DCE/RPC 连接意外关闭")
                pending.write(chunk)
            }
            var raw = pending.toByteArray()
            val fragLen = u16Le(raw, 8)
            if (fragLen < 24) {
                throw IOException("无效的 DCE/RPC 响应分片长度: $fragLen")
            }
            while (pending.size() < fragLen) {
                val chunk = readPipeChunk(pipe)
                if (chunk.isEmpty()) throw IOException("DCE/RPC 分片数据截断 ($fragLen)")
                pending.write(chunk)
            }
            raw = pending.toByteArray()
            val ptype = raw[2].toInt() and 0xFF
            val flags = raw[3].toInt() and 0xFF
            val authLen = u16Le(raw, 10)

            if (ptype == PTYPE_FAULT) {
                val status = if (fragLen >= 28) u32Le(raw, 24) else 0
                throw IOException("SMB 服务器拒绝共享枚举 (DCE/RPC Fault 0x${status.toString(16)})")
            }
            if (ptype != PTYPE_RESPONSE) {
                throw IOException("意外的 DCE/RPC 响应类型: $ptype")
            }

            val stubEnd = (fragLen - authLen).coerceIn(24, fragLen)
            if (stubEnd > 24) {
                reassembledStub.write(raw, 24, stubEnd - 24)
            }

            // Preserve any leftover bytes belonging to the next fragment
            pending.reset()
            if (raw.size > fragLen) {
                pending.write(raw, fragLen, raw.size - fragLen)
            }

            if ((flags and PFC_LAST_FRAG) != 0) {
                return reassembledStub.toByteArray()
            }
        }
        throw IOException("DCE/RPC 共享列表分片数超过安全上限")
    }

    private fun readPipeChunk(pipe: NamedPipe): ByteArray {
        val buf = ByteArray(8192)
        val n = pipe.read(buf)
        if (n <= 0) return ByteArray(0)
        return if (n == buf.size) buf else buf.copyOf(n)
    }

    internal fun buildBindPdu(callId: Int = 1): ByteArray {
        val fragLen = 72
        val bb = ByteBuffer.allocate(fragLen).order(ByteOrder.LITTLE_ENDIAN)
        // Common header (16 bytes)
        bb.put(DCE_RPC_VERSION_MAJOR)
        bb.put(DCE_RPC_VERSION_MINOR)
        bb.put(PTYPE_BIND.toByte())
        bb.put((PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte())
        // Packed DREP: Little-Endian, ASCII, IEEE float
        bb.put(0x10.toByte()).put(0).put(0).put(0)
        bb.putShort(fragLen.toShort())
        bb.putShort(0) // auth_length
        bb.putInt(callId)
        // Bind body
        bb.putShort(4280.toShort()) // max_xmit_frag
        bb.putShort(4280.toShort()) // max_recv_frag
        bb.putInt(0) // assoc_group_id
        // p_context_elem (1 item)
        bb.put(1) // n_context_elem
        bb.put(0).putShort(0) // reserved
        bb.putShort(0) // p_cont_id
        bb.put(1) // n_transfer_syn
        bb.put(0) // reserved
        // Abstract syntax: srvsvc v3.0
        bb.put(SRVSVC_UUID_BYTES)
        bb.putShort(3) // version major = 3
        bb.putShort(0) // version minor = 0
        // Transfer syntax: NDR v2.0
        bb.put(NDR_UUID_BYTES)
        bb.putInt(2) // version = 2.0
        return bb.array()
    }

    internal fun parseBindAck(pdu: ByteArray) {
        if (pdu.size < 26) {
            throw IOException("DCE/RPC BindAck 过短 (${pdu.size} 字节)")
        }
        val ptype = pdu[2].toInt() and 0xFF
        if (ptype == PTYPE_BIND_NAK) {
            throw IOException("SMB 服务器拒绝绑定 srvsvc 协议 (BIND_NAK)")
        }
        if (ptype != PTYPE_BIND_ACK) {
            throw IOException("SMB srvsvc 绑定失败，响应类型=$ptype")
        }
        // Secondary address length at offset 24
        val secAddrLen = u16Le(pdu, 24)
        var pos = 26 + secAddrLen
        pos = align4(pos)
        if (pos + 8 > pdu.size) {
            throw IOException("DCE/RPC BindAck 上下文结果缺失")
        }
        val numResults = pdu[pos].toInt() and 0xFF
        pos += 4 // n_results + 3 reserved bytes
        if (numResults < 1 || pos + 4 > pdu.size) {
            throw IOException("DCE/RPC BindAck 未返回接受结果")
        }
        val result = u16Le(pdu, pos)
        if (result != 0) {
            val reason = u16Le(pdu, pos + 2)
            throw IOException("SMB 服务器拒绝 srvsvc 上下文 (result=$result reason=$reason)")
        }
    }

    internal fun buildNetrShareEnumRequestPdu(serverHost: String, callId: Int = 2): ByteArray {
        val stub = buildNetrShareEnumRequestStub(serverHost)
        val fragLen = 24 + stub.size
        val bb = ByteBuffer.allocate(fragLen).order(ByteOrder.LITTLE_ENDIAN)
        // Common header (16 bytes)
        bb.put(DCE_RPC_VERSION_MAJOR)
        bb.put(DCE_RPC_VERSION_MINOR)
        bb.put(PTYPE_REQUEST.toByte())
        bb.put((PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte())
        bb.put(0x10.toByte()).put(0).put(0).put(0)
        bb.putShort(fragLen.toShort())
        bb.putShort(0) // auth_length
        bb.putInt(callId)
        // Request header extension (8 bytes)
        bb.putInt(stub.size) // alloc_hint
        bb.putShort(0) // p_cont_id
        bb.putShort(OPNUM_NETR_SHARE_ENUM)
        bb.put(stub)
        return bb.array()
    }

    internal fun buildNetrShareEnumRequestStub(serverHost: String): ByteArray {
        val out = ByteArrayOutputStream(128)
        val cleanHost = serverHost.trim().trimStart('\\')
        val uncServer = "\\\\$cleanHost"

        // 1. ServerName ([in, string, unique] wchar_t*)
        writeU32Le(out, 0x00020000) // referent ID
        writeNdrConformantVaryingUtf16(out, uncServer)
        pad4(out)

        // 2. InfoStruct (LPSHARE_ENUM_STRUCT)
        writeU32Le(out, 1) // Level = 1
        writeU32Le(out, 1) // SwitchIs = 1 (union discriminant)
        writeU32Le(out, 0x00020004) // ShareInfo.Level1 pointer referent ID
        writeU32Le(out, 0) // EntriesRead = 0
        writeU32Le(out, 0) // Buffer = NULL

        // 3. PreferedMaximumLength = 0xFFFFFFFF (unlimited)
        writeU32Le(out, -1)

        // 4. ResumeHandle ([in, out, unique] DWORD*) -> pointer to 0
        writeU32Le(out, 0x00020008)
        writeU32Le(out, 0)

        return out.toByteArray()
    }

    /**
     * Decodes a NDR-encoded `NetrShareEnum` Level 1 response stub into a list of [ShareInfo].
     */
    internal fun parseNetrShareEnumLevel1Response(stub: ByteArray): List<ShareInfo> {
        val reader = NdrReader(stub)
        val level = reader.readU32()
        if (level != 1) {
            throw IOException("SMB NetrShareEnum 返回了非预期的级别: $level")
        }
        val switchIs = reader.readU32()
        if (switchIs != 1) {
            throw IOException("SMB NetrShareEnum 联合体分支不匹配: $switchIs")
        }
        val containerPtr = reader.readU32()
        if (containerPtr == 0) {
            return emptyList()
        }
        val entriesRead = reader.readU32()
        val bufferPtr = reader.readU32()
        if (entriesRead <= 0 || bufferPtr == 0) {
            return emptyList()
        }
        if (entriesRead > 4096) {
            throw IOException("SMB 返回的共享数量异常: $entriesRead")
        }

        // Conformant array maxCount
        val maxCount = reader.readU32()
        val count = minOf(entriesRead, maxCount).coerceAtLeast(0)

        // Inline SHARE_INFO_1 structs: (netnamePtr, typeFlags, remarkPtr)
        val namePtrs = IntArray(count)
        val typeFlags = IntArray(count)
        val remarkPtrs = IntArray(count)
        for (i in 0 until count) {
            namePtrs[i] = reader.readU32()
            typeFlags[i] = reader.readU32()
            remarkPtrs[i] = reader.readU32()
        }

        // Deferred conformant-varying UTF-16LE strings in exact struct order
        val result = ArrayList<ShareInfo>(count)
        for (i in 0 until count) {
            val shareName = if (namePtrs[i] != 0) reader.readConformantVaryingUtf16() else ""
            val remark = if (remarkPtrs[i] != 0) reader.readConformantVaryingUtf16() else ""
            if (shareName.isNotEmpty()) {
                result += ShareInfo(
                    name = shareName,
                    typeFlags = typeFlags[i],
                    remark = remark,
                )
            }
        }
        return result
    }

    /**
     * Filters raw shares down to browseable disk shares for default SMB server-root display.
     * Special/administrative shares (e.g. `C$`, `ADMIN$`, `IPC$`, `print$`) are excluded by default
     * matching Windows Explorer `\\server` semantics.
     */
    fun filterVisibleDiskShares(shares: List<ShareInfo>, includeSpecial: Boolean = false): List<ShareInfo> =
        shares.filter { share ->
            share.isDiskShare && (includeSpecial || !share.isSpecial)
        }

    private fun writeU32Le(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeNdrConformantVaryingUtf16(out: ByteArrayOutputStream, text: String) {
        val withNull = "$text\u0000"
        val charCount = withNull.length
        writeU32Le(out, charCount) // max_count
        writeU32Le(out, 0) // offset
        writeU32Le(out, charCount) // actual_count
        out.write(withNull.toByteArray(StandardCharsets.UTF_16LE))
    }

    private fun pad4(out: ByteArrayOutputStream) {
        val rem = out.size() and 3
        if (rem != 0) {
            repeat(4 - rem) { out.write(0) }
        }
    }

    private fun align4(pos: Int): Int = (pos + 3) and 3.inv()

    private fun u16Le(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)

    private fun u32Le(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)

    private class NdrReader(private val data: ByteArray) {
        var pos: Int = 0
            private set

        fun align4() {
            pos = (pos + 3) and 3.inv()
        }

        fun readU32(): Int {
            align4()
            if (pos + 4 > data.size) {
                throw IOException("NDR 数据意外截断 (pos=$pos size=${data.size})")
            }
            val v = (data[pos].toInt() and 0xFF) or
                ((data[pos + 1].toInt() and 0xFF) shl 8) or
                ((data[pos + 2].toInt() and 0xFF) shl 16) or
                ((data[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return v
        }

        fun readConformantVaryingUtf16(): String {
            val maxCount = readU32()
            val offset = readU32()
            val actualCount = readU32()
            if (maxCount < 0 || offset < 0 || actualCount < 0 || actualCount > 8192) {
                throw IOException("无效的 NDR 字符串长度 (max=$maxCount off=$offset actual=$actualCount)")
            }
            val byteLen = actualCount * 2
            if (pos + byteLen > data.size) {
                throw IOException("NDR UTF-16 字符串截断 (need=$byteLen remain=${data.size - pos})")
            }
            val str = String(data, pos, byteLen, StandardCharsets.UTF_16LE)
            pos += byteLen
            return str.trimEnd('\u0000')
        }
    }
}
