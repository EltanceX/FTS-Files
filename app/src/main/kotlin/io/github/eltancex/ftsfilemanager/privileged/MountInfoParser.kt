package io.github.eltancex.ftsfilemanager.privileged

data class MountPointEntry(
    val mountPoint: String,
    val fsType: String,
    val isReadOnly: Boolean,
    val source: String,
)

object MountInfoParser {
    private val IGNORED_FS_TYPES = setOf(
        "proc", "sysfs", "cgroup", "cgroup2", "devpts", "pstore", "bpf",
        "tracefs", "debugfs", "selinuxfs", "configfs", "binder", "functionfs",
        "mqueue", "hugetlbfs", "securityfs", "autofs", "pipefs", "sockfs",
        "binfmt_misc", "fusectl", "devtmpfs",
    )

    private val PRIORITY_MOUNTS = listOf(
        "/",
        "/data",
        "/data/data",
        "/data/media",
        "/storage/emulated",
        "/system",
        "/vendor",
        "/product",
        "/system_ext",
        "/odm",
        "/apex",
        "/mnt",
    )

    /**
     * Filters raw /proc/self/mountinfo text down to only user-relevant mount lines so streaming
     * over a pipe stays tiny even on Android 11/12 Magisk devices with hundreds of APEX/pseudo mounts.
     */
    fun filterRawMountInfoLines(raw: String): String {
        if (raw.isEmpty()) return ""
        val out = StringBuilder(minOf(raw.length, 16 * 1024))
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            val sepIdx = trimmed.indexOf(" - ")
            if (sepIdx <= 0) return@forEach
            val leftParts = trimmed.substring(0, sepIdx).split(' ').filter { it.isNotEmpty() }
            val rightParts = trimmed.substring(sepIdx + 3).split(' ').filter { it.isNotEmpty() }
            if (leftParts.size < 6 || rightParts.size < 2) return@forEach
            val mountPoint = unescapeMountField(leftParts[4])
            val fsType = rightParts[0]
            if (fsType in IGNORED_FS_TYPES) return@forEach
            if (mountPoint.startsWith("/apex/") || mountPoint.startsWith("/dev/") || mountPoint.startsWith("/proc/")) {
                return@forEach
            }
            if (out.isNotEmpty()) out.append('\n')
            out.append(trimmed)
        }
        return out.toString()
    }

    /**
     * Parses Linux /proc/self/mountinfo lines into curated MountPointEntry items,
     * preserving the last (top-most) mount for duplicate mount points.
     */
    fun parseMountInfo(raw: String): List<MountPointEntry> {
        val byPoint = LinkedHashMap<String, MountPointEntry>()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            val sepIdx = trimmed.indexOf(" - ")
            if (sepIdx <= 0) return@forEach
            val leftParts = trimmed.substring(0, sepIdx).split(' ').filter { it.isNotEmpty() }
            val rightParts = trimmed.substring(sepIdx + 3).split(' ').filter { it.isNotEmpty() }
            if (leftParts.size < 6 || rightParts.size < 2) return@forEach

            val mountPoint = unescapeMountField(leftParts[4])
            val mountOptions = leftParts[5].split(',')
            val fsType = rightParts[0]
            val source = unescapeMountField(rightParts[1])
            val superOptions = rightParts.getOrNull(2)?.split(',').orEmpty()

            if (fsType in IGNORED_FS_TYPES) return@forEach
            if (mountPoint.startsWith("/apex/") || mountPoint.startsWith("/dev/") || mountPoint.startsWith("/proc/")) {
                return@forEach
            }

            val isRo = "ro" in mountOptions || "ro" in superOptions
            byPoint[mountPoint] = MountPointEntry(
                mountPoint = mountPoint,
                fsType = fsType,
                isReadOnly = isRo,
                source = source,
            )
        }

        return byPoint.values.sortedWith(
            compareBy<MountPointEntry> { entry ->
                val exactIdx = PRIORITY_MOUNTS.indexOf(entry.mountPoint)
                if (exactIdx >= 0) exactIdx else PRIORITY_MOUNTS.size + 1
            }.thenBy { it.mountPoint },
        )
    }

    private fun unescapeMountField(raw: String): String =
        raw.replace("\\040", " ")
            .replace("\\011", "\t")
            .replace("\\012", "\n")
            .replace("\\134", "\\")

    fun parseOctalMode(input: String): Int? {
        val clean = input.trim().removePrefix("0o").removePrefix("0O")
        if (clean.isEmpty() || clean.length > 4) return null
        if (clean.any { it !in '0'..'7' }) return null
        return clean.toIntOrNull(8)?.takeIf { it in 0..0xFFF }
    }

    fun formatOctalMode(modeBits: Int): String =
        (modeBits and 0xFFF).toString(8).padStart(4, '0')

    fun parsePosixStringToModeBits(posixMode: String): Int {
        if (posixMode.length < 10) return 0b110_100_100 // 0644 fallback
        var bits = 0
        if (posixMode[1] == 'r') bits = bits or 0x100
        if (posixMode[2] == 'w') bits = bits or 0x080
        when (posixMode[3]) {
            'x' -> bits = bits or 0x040
            's' -> bits = bits or 0x840
            'S' -> bits = bits or 0x800
        }
        if (posixMode[4] == 'r') bits = bits or 0x020
        if (posixMode[5] == 'w') bits = bits or 0x010
        when (posixMode[6]) {
            'x' -> bits = bits or 0x008
            's' -> bits = bits or 0x408
            'S' -> bits = bits or 0x400
        }
        if (posixMode[7] == 'r') bits = bits or 0x004
        if (posixMode[8] == 'w') bits = bits or 0x002
        when (posixMode[9]) {
            'x' -> bits = bits or 0x001
            't' -> bits = bits or 0x201
            'T' -> bits = bits or 0x200
        }
        return bits
    }
}
