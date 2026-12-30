package im.hiroki.rfcardstudio.firmware

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 韌體更新包或數據機映像檔無法讀取。 */
class OtaError(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A FAT12 / FAT16 / FAT32 file system read through [read] (offset, count → bytes), with long file names: the modem
 * partition's NON-HLOS image, where the RF cards are image/modem_pr/mcfg/configs/mcfg_ddr/rf/rf_config_*.mbn. Read
 * only; it reads what a path and its files take, nothing else.
 */
class FatImage(private val read: (Long, Int) -> ByteArray) {
    class Entry(val name: String, val directory: Boolean, val cluster: Long, val size: Long)

    private val bytesPerSector: Int
    private val clusterBytes: Int
    private val fatOffset: Long
    private val rootOffset: Long
    private val rootBytes: Int
    private val dataOffset: Long
    private val type: Int
    private val rootCluster: Long
    private val fat: ByteArray

    init {
        val b = ByteBuffer.wrap(read(0, 512)).order(ByteOrder.LITTLE_ENDIAN)
        if ((b.get(510).toInt() and 0xFF) != 0x55 || (b.get(511).toInt() and 0xFF) != 0xAA) throw OtaError("the modem image is not a FAT file system")
        bytesPerSector = b.getShort(11).toInt() and 0xFFFF
        val sectorsPerCluster = b.get(13).toInt() and 0xFF
        val reserved = b.getShort(14).toInt() and 0xFFFF
        val fats = b.get(16).toInt() and 0xFF
        val rootEntries = b.getShort(17).toInt() and 0xFFFF
        val total = (b.getShort(19).toInt() and 0xFFFF).toLong().takeIf { it != 0L } ?: (b.getInt(32).toLong() and 0xFFFFFFFFL)
        val perFat = (b.getShort(22).toInt() and 0xFFFF).toLong().takeIf { it != 0L } ?: (b.getInt(36).toLong() and 0xFFFFFFFFL)
        if (bytesPerSector !in setOf(512, 1024, 2048, 4096) || sectorsPerCluster == 0 || fats == 0) throw OtaError("the FAT boot sector does not read")
        clusterBytes = bytesPerSector * sectorsPerCluster
        fatOffset = reserved.toLong() * bytesPerSector
        rootOffset = fatOffset + fats * perFat * bytesPerSector
        rootBytes = rootEntries * 32
        val rootSectors = (rootBytes + bytesPerSector - 1) / bytesPerSector
        dataOffset = rootOffset + rootSectors.toLong() * bytesPerSector
        val clusters = (total - reserved - fats * perFat - rootSectors) / sectorsPerCluster
        type = when {
            clusters < 4085 -> 12
            clusters < 65525 -> 16
            else -> 32
        }
        rootCluster = if (type == 32) b.getInt(44).toLong() and 0xFFFFFFFFL else 0
        fat = read(fatOffset, (perFat * bytesPerSector).toInt())
    }

    private fun next(cluster: Long): Long {
        val c = cluster.toInt()
        return when (type) {
            12 -> {
                val at = c + c / 2
                val v = (fat[at].toInt() and 0xFF) or ((fat[at + 1].toInt() and 0xFF) shl 8)
                (if (c % 2 == 0) v and 0xFFF else v ushr 4).toLong()
            }
            16 -> ((fat[2 * c].toInt() and 0xFF) or ((fat[2 * c + 1].toInt() and 0xFF) shl 8)).toLong()
            else -> ByteBuffer.wrap(fat, 4 * c, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0x0FFFFFFFL
        }
    }

    private fun end(cluster: Long) = cluster < 2 || when (type) {
        12 -> cluster >= 0xFF7
        16 -> cluster >= 0xFFF7
        else -> cluster >= 0x0FFFFFF7
    }

    private fun chain(first: Long): List<Long> {
        val out = ArrayList<Long>()
        val seen = HashSet<Long>()
        var c = first
        while (!end(c)) {
            if (!seen.add(c)) throw OtaError("a FAT cluster chain loops")
            if ((out.size + 1L) * clusterBytes > 16L * 1024 * 1024) throw OtaError("oversized FAT directory or RF card")
            out.add(c)
            c = next(c)
        }
        return out
    }

    private fun clusters(first: Long, limit: Long = Long.MAX_VALUE): ByteArray {
        val list = chain(first)
        val bytes = minOf(limit, list.size.toLong() * clusterBytes).toInt()
        val out = ByteArray(bytes)
        var at = 0
        // Contiguous clusters in one read.
        var i = 0
        while (i < list.size && at < bytes) {
            var j = i
            while (j + 1 < list.size && list[j + 1] == list[j] + 1) j++
            val n = minOf(((j - i + 1).toLong() * clusterBytes).toInt(), bytes - at)
            System.arraycopy(read(dataOffset + (list[i] - 2) * clusterBytes, n), 0, out, at, n)
            at += n
            i = j + 1
        }
        return out
    }

    private fun directory(cluster: Long): List<Entry> {
        val raw = if (cluster == 0L && type != 32) read(rootOffset, rootBytes) else clusters(if (cluster == 0L) rootCluster else cluster)
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val out = ArrayList<Entry>()
        val long = ArrayList<Pair<Int, String>>()
        var p = 0
        while (p + 32 <= raw.size) {
            val first = raw[p].toInt() and 0xFF
            if (first == 0) break
            val attr = raw[p + 11].toInt() and 0xFF
            if (first == 0xE5) {
                long.clear()
            } else if (attr == 0x0F) {
                val chars = StringBuilder()
                for ((from, n) in listOf(1 to 5, 14 to 6, 28 to 2)) for (k in 0 until n) chars.append(b.getChar(p + from + 2 * k))
                long.add((first and 0x1F) to chars.toString())
            } else {
                if (attr and 0x08 == 0) {
                    val lfn = long.sortedBy { it.first }.joinToString("") { it.second }.substringBefore('\u0000')
                    val base = String(raw, p, 8, Charsets.ISO_8859_1).trimEnd()
                    val ext = String(raw, p + 8, 3, Charsets.ISO_8859_1).trimEnd()
                    val case = raw[p + 12].toInt()
                    val short = (if (case and 0x08 != 0) base.lowercase() else base) +
                        if (ext.isEmpty()) "" else "." + if (case and 0x10 != 0) ext.lowercase() else ext
                    val cluster = ((b.getShort(p + 20).toLong() and 0xFFFF) shl 16) or (b.getShort(p + 26).toLong() and 0xFFFF)
                    out.add(Entry(lfn.ifEmpty { short }, attr and 0x10 != 0, if (type == 32) cluster else cluster and 0xFFFF, b.getInt(p + 28).toLong() and 0xFFFFFFFFL))
                }
                long.clear()
            }
            p += 32
        }
        return out.filter { it.name != "." && it.name != ".." }
    }

    /** The entries of the folder at [path] ("image/modem_pr", letters in any case); null when there is none. */
    fun list(path: String): List<Entry>? {
        var entries = directory(0)
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            val dir = entries.firstOrNull { it.directory && it.name.equals(part, ignoreCase = true) } ?: return null
            entries = directory(dir.cluster)
        }
        return entries
    }

    fun readFile(entry: Entry): ByteArray {
        if (entry.size == 0L) return ByteArray(0)
        val bytes = clusters(entry.cluster, entry.size)
        if (bytes.size.toLong() != entry.size) throw OtaError("truncated FAT file")
        return bytes
    }
}
