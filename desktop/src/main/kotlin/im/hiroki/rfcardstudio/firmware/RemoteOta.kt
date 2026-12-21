package im.hiroki.rfcardstudio.firmware

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.TreeMap

/**
 * A full A/B OTA zip on a web server, read with HTTP range requests (tools/verify/remote_payload.py): the zip's
 * central directory, then payload.bin's manifest, then only the operations of one partition that a reader asks for.
 * A partition image ([Partition]) fetches and unpacks an operation the first time something in it is read, so the
 * few MB of the RF card files come without the whole modem partition (237-350 MB) or the package (8 GB).
 */
class RemoteOta(url: String, private val headers: Map<String, String> = OtaServer.DOWNLOAD_HEADERS) {
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build()

    /** The bytes fetched so far. */
    @Volatile var fetched = 0L
        private set

    val url: String
    val size: Long

    init {
        val response = get(url, 0, 1)
        this.url = response.uri().toString()
        size = response.headers().firstValue("Content-Range").orElseThrow { OtaError("the server gives no Content-Range") }
            .substringAfterLast('/').toLong()
    }

    private fun get(at: String, offset: Long, count: Long): HttpResponse<ByteArray> {
        val request = HttpRequest.newBuilder(URI(at)).timeout(Duration.ofMinutes(5))
            .header("Range", "bytes=$offset-${offset + count - 1}")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .GET().build()
        var last: Exception? = null
        repeat(3) {
            try {
                val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
                if (response.statusCode() == 206) return response
                last = OtaError("HTTP ${response.statusCode()} for bytes $offset-${offset + count - 1}")
                if (response.statusCode() in 400..499) throw last!!
            } catch (failure: java.io.IOException) {
                last = failure
            }
        }
        throw OtaError("the download failed: ${last?.message}", last)
    }

    fun read(offset: Long, count: Int): ByteArray {
        if (count == 0) return ByteArray(0)
        val body = get(url, offset, count.toLong()).body()
        if (body.size != count) throw OtaError("asked for $count bytes at $offset, got ${body.size}")
        fetched += count
        return body
    }

    private fun le(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    class Entry(val method: Int, val compressed: Long, val size: Long, val localOffset: Long)

    /** The zip's entries by name (ZIP64 too). */
    fun entries(): Map<String, Entry> {
        val tailSize = minOf(size, 65_557L).toInt()
        val tail = read(size - tailSize, tailSize)
        val eocd = lastIndexOf(tail, byteArrayOf(0x50, 0x4b, 0x05, 0x06))
        if (eocd < 0) throw OtaError("not a zip: no end of central directory")
        val t = le(tail)
        var count = (t.getShort(eocd + 10).toInt() and 0xFFFF).toLong()
        var cdSize = t.getInt(eocd + 12).toLong() and 0xFFFFFFFFL
        var cdOffset = t.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
        if (cdOffset == 0xFFFFFFFFL || count == 0xFFFFL) {
            val locator = lastIndexOf(tail, byteArrayOf(0x50, 0x4b, 0x06, 0x07))
            if (locator < 0) throw OtaError("ZIP64 without its locator")
            val z = le(read(t.getLong(locator + 8), 56))
            count = z.getLong(32)
            cdSize = z.getLong(40)
            cdOffset = z.getLong(48)
        }
        val cd = read(cdOffset, cdSize.toInt())
        val c = le(cd)
        val out = LinkedHashMap<String, Entry>()
        var p = 0
        while (p + 46 <= cd.size && c.getInt(p) == 0x02014b50) {
            val method = c.getShort(p + 10).toInt() and 0xFFFF
            var csize = c.getInt(p + 20).toLong() and 0xFFFFFFFFL
            var usize = c.getInt(p + 24).toLong() and 0xFFFFFFFFL
            val nlen = c.getShort(p + 28).toInt() and 0xFFFF
            val elen = c.getShort(p + 30).toInt() and 0xFFFF
            val clen = c.getShort(p + 32).toInt() and 0xFFFF
            var loff = c.getInt(p + 42).toLong() and 0xFFFFFFFFL
            val name = String(cd, p + 46, nlen, Charsets.UTF_8)
            var q = p + 46 + nlen
            val end = q + elen
            while (q + 4 <= end) {
                val id = c.getShort(q).toInt() and 0xFFFF
                val len = c.getShort(q + 2).toInt() and 0xFFFF
                if (id == 1) {
                    var r = q + 4
                    if (usize == 0xFFFFFFFFL) { usize = c.getLong(r); r += 8 }
                    if (csize == 0xFFFFFFFFL) { csize = c.getLong(r); r += 8 }
                    if (loff == 0xFFFFFFFFL) { loff = c.getLong(r) }
                }
                q += 4 + len
            }
            out[name] = Entry(method, csize, usize, loff)
            p = end + clen
        }
        if (out.size.toLong() != count) throw OtaError("the central directory lists ${out.size} entries of $count")
        return out
    }

    /** Where an entry's data begins (after its local header). */
    fun dataOffset(entry: Entry): Long {
        val h = le(read(entry.localOffset, 30))
        if (h.getInt(0) != 0x04034b50) throw OtaError("no local header at ${entry.localOffset}")
        return entry.localOffset + 30 + (h.getShort(26).toInt() and 0xFFFF) + (h.getShort(28).toInt() and 0xFFFF)
    }

    /** One install operation: its type, where its data is in the payload's blob, and the blocks it writes. */
    class Operation(val type: Int, val offset: Long, val length: Long, val extents: List<Pair<Long, Long>>)

    class PartitionInfo(val name: String, val size: Long, val operations: List<Operation>)

    /** payload.bin's partitions, and what the image of one needs to be read. */
    inner class Payload(base: Long) {
        val blockSize: Int
        val blob: Long
        val partitions: Map<String, PartitionInfo>

        init {
            val h = read(base, 24)
            if (String(h, 0, 4, Charsets.US_ASCII) != "CrAU") throw OtaError("payload.bin does not begin with CrAU")
            val b = ByteBuffer.wrap(h)
            val manifestSize = b.getLong(12)
            val signatureSize = b.getInt(20).toLong() and 0xFFFFFFFFL
            val manifest = read(base + 24, manifestSize.toInt())
            var block = 4096
            val parts = LinkedHashMap<String, PartitionInfo>()
            for ((field, value) in Protobuf.fields(manifest)) {
                if (field == 3) block = (value as Long).toInt()
                if (field != 13) continue
                var name = ""
                var size = 0L
                val ops = ArrayList<Operation>()
                for ((g, w) in Protobuf.fields(value as ByteArray)) {
                    when (g) {
                        1 -> name = (w as ByteArray).decodeToString()
                        7 -> size = Protobuf.fields(w as ByteArray).firstOrNull { it.first == 1 }?.second as? Long ?: 0
                        8 -> {
                            var type = 0
                            var off = 0L
                            var len = 0L
                            val dst = ArrayList<Pair<Long, Long>>()
                            for ((k, x) in Protobuf.fields(w as ByteArray)) {
                                when (k) {
                                    1 -> type = (x as Long).toInt()
                                    2 -> off = x as Long
                                    3 -> len = x as Long
                                    6 -> {
                                        val e = Protobuf.fields(x as ByteArray).toMap()
                                        dst.add((e[1] as? Long ?: 0) to (e[2] as? Long ?: 0))
                                    }
                                }
                            }
                            ops.add(Operation(type, off, len, dst))
                        }
                    }
                }
                parts[name] = PartitionInfo(name, size, ops)
            }
            blockSize = block
            blob = base + 24 + manifestSize + signatureSize
            partitions = parts
        }

        fun partition(name: String): Partition = Partition(partitions[name] ?: throw OtaError("the package has no $name partition"))

        /**
         * A partition image read on demand. Full OTAs only: REPLACE, REPLACE_BZ, REPLACE_XZ, ZERO and DISCARD (the
         * OnePlus 13's and Ace 6T's modem use the first four).
         */
        inner class Partition(val info: PartitionInfo) {
            val size: Long get() = info.size

            /** First block → (operation, its block in the operation's output, blocks). */
            private val segments = TreeMap<Long, Triple<Int, Long, Long>>()
            private val unpacked = object : LinkedHashMap<Int, ByteArray>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>) = size > 8
            }

            init {
                for ((i, op) in info.operations.withIndex()) {
                    var within = 0L
                    for ((start, count) in op.extents) {
                        segments[start] = Triple(i, within, count)
                        within += count
                    }
                }
            }

            private fun output(index: Int): ByteArray? = unpacked[index] ?: run {
                val op = info.operations[index]
                if (op.type == 6 || op.type == 7) return null // ZERO, DISCARD
                val raw = this@RemoteOta.read(blob + op.offset, op.length.toInt())
                val data = when (op.type) {
                    0 -> raw
                    1 -> BZip2CompressorInputStream(ByteArrayInputStream(raw)).use { it.readBytes() }
                    8 -> XZInputStream(ByteArrayInputStream(raw)).use { it.readBytes() }
                    else -> throw OtaError("${info.name}: operation type ${op.type} is not handled (not a full OTA, or ZSTD)")
                }
                data.also { unpacked[index] = it }
            }

            /** [count] bytes from [offset]; what no operation writes reads as zeros. */
            fun read(offset: Long, count: Int): ByteArray {
                val out = ByteArray(count)
                var at = offset
                val end = offset + count
                val bs = blockSize.toLong()
                while (at < end) {
                    val block = at / bs
                    val seg = segments.floorEntry(block)
                    val (index, within, blocks) = seg?.value ?: Triple(-1, 0L, 0L)
                    val segStart = seg?.key ?: 0L
                    if (seg == null || block >= segStart + blocks) {
                        // A gap: zeros up to the next segment.
                        val next = segments.higherKey(block)?.times(bs) ?: end
                        at = minOf(end, maxOf(next, at + 1))
                        continue
                    }
                    val segEnd = (segStart + blocks) * bs
                    val take = (minOf(end, segEnd) - at).toInt()
                    val data = output(index)
                    if (data != null) {
                        val from = ((within + block - segStart) * bs + at % bs).toInt()
                        System.arraycopy(data, from, out, (at - offset).toInt(), minOf(take, data.size - from))
                    }
                    at += take
                }
                return out
            }
        }
    }

    /** payload.bin of this package (stored, not compressed). */
    fun payload(): Payload {
        val entry = entries()["payload.bin"] ?: throw OtaError("the package has no payload.bin")
        if (entry.method != 0) throw OtaError("payload.bin is compressed in the zip")
        return Payload(dataOffset(entry))
    }

    private fun lastIndexOf(data: ByteArray, what: ByteArray): Int {
        outer@ for (i in data.size - what.size downTo 0) {
            for (j in what.indices) if (data[i + j] != what[j]) continue@outer
            return i
        }
        return -1
    }
}

/** Protobuf fields as (number, value): Long for varints, ByteArray for the rest. */
internal object Protobuf {
    fun fields(b: ByteArray): List<Pair<Int, Any>> {
        val out = ArrayList<Pair<Int, Any>>()
        var p = 0
        fun varint(): Long {
            var v = 0L
            var s = 0
            while (true) {
                val c = b[p++].toInt() and 0xFF
                v = v or ((c and 0x7F).toLong() shl s)
                s += 7
                if (c < 0x80) return v
            }
        }
        while (p < b.size) {
            val key = varint()
            val f = (key shr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> out.add(f to varint())
                2 -> {
                    val n = varint().toInt()
                    out.add(f to b.copyOfRange(p, p + n))
                    p += n
                }
                1 -> { out.add(f to b.copyOfRange(p, p + 8)); p += 8 }
                5 -> { out.add(f to b.copyOfRange(p, p + 4)); p += 4 }
                else -> throw OtaError("protobuf wire type ${key and 7} in the manifest")
            }
        }
        return out
    }
}
