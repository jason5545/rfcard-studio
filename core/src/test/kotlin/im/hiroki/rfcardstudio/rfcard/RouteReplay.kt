package im.hiroki.rfcardstudio.rfcard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * Independent lookup experiment for PR #1. A linear index gives the candidate routes for each
 * advertised record, including each choice of primary carrier. Can a lower bound followed by a
 * scan of equal keys actually visit those rows? Try progressively more selective comparators.
 * Never consult RouteOrder or its fallback: an unsorted input is precisely what we want to see.
 */
internal object RouteReplay {
    enum class Depth { BANDS, CLASSES, LAYERS, WIDTHS, WITHIN_BANDS }

    data class Carrier(val band: String, val dlClass: Int, val width: Int)

    data class Probe(
        val field: Int,
        val index: Int,
        val components: List<Carrier>,
        val records: List<Int>,
        val missed: Set<Depth>,
    ) {
        val bands get() = components.mapTo(mutableSetOf()) { it.band }

        // Preserve multiplicity and row order: a class C carrier group is not two independent A groups.
        fun fits(request: List<Carrier>): Boolean = components.size == request.size && request.indices.all { i ->
            val want = request[i]
            val have = components[i]
            have.band == want.band && have.dlClass == want.dlClass && have.width >= want.width
        }
    }

    private fun key(ds: List<ByteArray>, endc: Boolean, depth: Depth): List<Int> = buildList {
        if (endc) add(ds.count { RfDescriptor.tech(it) == RfCardEndc.NR_TECH })
        addAll(ds.map(RfDescriptor::band))
        if (depth >= Depth.CLASSES) {
            if (!endc) {
                val uplinks = ds.map(RfDescriptor::ulClass)
                add(uplinks.count { it > 0 })
                addAll(uplinks)
            }
            addAll(ds.map(RfDescriptor::dlClass))
        }
        if (depth >= Depth.LAYERS) addAll(ds.map(RfDescriptor::rxLayers))
        if (depth >= Depth.WIDTHS) {
            addAll(ds.map(RfDescriptor::dlBandwidth))
            addAll(ds.map(RfDescriptor::ulBandwidth))
        }
    }

    /** A split run must fail even if another row with the same key was found. */
    fun misses(keys: List<List<Int>>): Set<Int> = buildSet {
        for ((target, indices) in keys.indices.groupBy { keys[it] }) {
            var lo = 0
            var hi = keys.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compareBandKeys(keys[mid], target) < 0) lo = mid + 1 else hi = mid
            }
            var end = lo
            while (end < keys.size && keys[end] == target) end++
            for (i in indices) if (i !in lo until end) add(i)
        }
    }

    // Alternative model: first locate the equal-band range, then binary search only that range.
    fun withinBands(bands: List<List<Int>>, full: List<List<Int>>): Set<Int> = buildSet {
        addAll(misses(bands))
        var first = 0
        while (first < bands.size) {
            var end = first + 1
            while (end < bands.size && bands[first] == bands[end]) end++
            if (end > first + 1) for (i in misses(full.subList(first, end))) add(first + i)
            first = end
        }
    }

    /** Negative control. Applying the EN-DC variant order to stock NR-CA produces inversions. */
    fun nrControl(raw: ByteArray): Pair<Int, Int> {
        val card = RfCardEndc.Card(raw)
        var total = 0
        var inversions = 0
        for (number in RfCardEndc.NRCA_FIELDS) {
            val keys = card.rows[number].orEmpty().map { row ->
                key(row.dropLast(1).map { card.descriptors[card.mappings[it].first].bytes }, true, Depth.WIDTHS)
            }
            total += keys.size
            inversions += (1 until keys.size).count { compareBandKeys(keys[it - 1], keys[it]) > 0 }
        }
        return total to inversions
    }

    /** 直接讀取輸出的 12 位元組描述子。[includeBit2] 保留低三位假設作為對照。
     * 同一筆 RRC 紀錄可能有多列可用，漏掉其中一列也可能找得到其他列。 */
    fun nrMisses(card: RfCardEndc.Card, includeBit2: Boolean = false): List<Pair<Int, Int>> = buildList {
        if (card.descriptors.firstOrNull()?.bytes?.size != 12) return@buildList
        val mask = if (includeBit2) 7 else 3
        for (number in RfCardEndc.NRCA_FIELDS) {
            val keys = card.rows[number].orEmpty().map { row ->
                val ds = row.dropLast(1).map { card.descriptors[card.mappings[it].first].bytes }
                ds.map { u16le(it, 0) ushr 2 } + ds.map { it[3].toInt() and mask } +
                    ds.map { it[10].toInt() and 255 } + ds.map { it[11].toInt() and 255 } +
                    ds.map { (it[2].toInt() and 255) ushr 3 }
            }
            for (i in misses(keys)) add(number to i)
        }
    }

    /** Unmodelled stock records (e.g. class B) are not evidence for or against a search miss. */
    private fun witnesses(raw: ByteArray, card: RfCardEndc.Card): Map<Pair<Int, Int>, List<Int>> {
        val out = mutableMapOf<Pair<Int, Int>, MutableList<Int>>()
        val lte = routeIndex(raw)
        for ((i, record) in rrcRecords(raw).withIndex()) {
            val parts = components(record.bytes)
            val number = TABLE_FOR_COMPONENTS[parts.size] ?: continue
            val sig = try {
                parts.map(::componentSignature).sorted()
            } catch (_: UnsupportedMimoException) {
                continue
            } catch (_: UnsupportedClassException) {
                continue
            }
            val hits = if (parts.count { it.ulClass > 0 } > 1) lte.looseIndex[number to sig].orEmpty().map { it.first }
                else lte.index[number to sig].orEmpty()
            for (row in hits) out.getOrPut(number to row) { mutableListOf() }.add(i)
        }
        if (RfCardEndc.hasEndc(raw)) {
            val rrc = RfCardEndc.Rrc(field(protobufFields(raw), 7).valueBytes)
            val records = rrc.refs.indices.groupBy { i ->
                rrc.record(i).first.map { bg ->
                    RfCardEndc.bgSignature(bg) + listOf(RfCardEndc.bgGet(bg, "dl_bw_class"), RfCardEndc.bgGet(bg, "ul_bw_class"))
                }.sortedWith(::compareBandKeys)
            }
            for (number in RfCardEndc.ENDC_FIELDS) for ((i, row) in card.rows[number].orEmpty().withIndex()) {
                val sig = card.components(row).map { comp ->
                    val d = comp.descriptor.bytes
                    RfCardEndc.descriptorSignature(comp.descriptor) + listOf(RfDescriptor.dlClass(d), RfDescriptor.ulClass(d))
                }.sortedWith(::compareBandKeys)
                records[sig]?.let { out[number to i] = it.toMutableList() }
            }
        }
        return out
    }

    fun probe(raw: ByteArray, matchRecords: Boolean = true): List<Probe> {
        val card = RfCardEndc.Card(raw)
        val records = if (matchRecords) witnesses(raw, card) else emptyMap()
        return (RfCardEndc.LTE_FIELDS + RfCardEndc.ENDC_FIELDS).flatMap { number ->
            val rows = card.rows[number].orEmpty().map { row ->
                row.dropLast(1).map { card.descriptors[card.mappings[it].first].bytes }
            }
            val endc = number in RfCardEndc.ENDC_FIELDS
            val bands = rows.map { key(it, endc, Depth.BANDS) }
            val full = rows.map { key(it, endc, Depth.WIDTHS) }
            val misses = Depth.entries.associateWith { depth ->
                when (depth) {
                    Depth.BANDS -> misses(bands)
                    Depth.WIDTHS -> misses(full)
                    Depth.WITHIN_BANDS -> withinBands(bands, full)
                    else -> misses(rows.map { key(it, endc, depth) })
                }
            }
            rows.mapIndexed { i, ds ->
                val components = ds.map {
                    val band = (if (RfDescriptor.tech(it) == RfCardEndc.NR_TECH) "n" else "B") + RfDescriptor.band(it)
                    Carrier(band, RfDescriptor.dlClass(it), RfDescriptor.dlBandwidth(it))
                }
                Probe(number, i, components, records[number to i].orEmpty(), misses.filterValues { i in it }.keys)
            }
        }
    }
}

// 單獨還原 NR-CA 列序，讓 LTE／EN-DC 回歸測試仍可對照 1.4.14 的雜湊。
internal fun restoreRouteOrder(before: ByteArray, after: ByteArray, fields: List<Int>): ByteArray {
    val a = RfCardEndc.Card(before)
    val b = RfCardEndc.Card(after)
    assertEquals(a.rows.keys, b.rows.keys)
    val replacements = mutableMapOf<Int, Any>()
    for (number in fields) {
        val rows = a.rows[number] ?: continue
        assertEquals("field $number", rows.groupingBy { it }.eachCount(), b.rows.getValue(number).groupingBy { it }.eachCount())
        replacements[number] = field(protobufFields(a.field5), number).valueBytes
    }
    return replaceFields(after, mapOf(5 to replaceFields(b.field5, replacements)))
}

// 每一列的內容和出現次數相同，還原順序後再比對整份 RES。
internal fun assertOnlyRouteOrderChanged(before: ByteArray, after: ByteArray) {
    val fields = RfCardEndc.LTE_FIELDS + RfCardEndc.ENDC_FIELDS + RfCardEndc.NRCA_FIELDS
    assertArrayEquals(before, restoreRouteOrder(before, after, fields))
}

/** 允許 5.68 插入配對的第二列。後續來源卡的描述子和對應表索引會平移，逐列展開後再比。 */
internal fun assertOnlySinglePairsAdded(before: ByteArray, after: ByteArray) {
    assertArrayEquals(field(protobufFields(before), 7).valueBytes, field(protobufFields(after), 7).valueBytes)
    val a = RfCardEndc.Card(before)
    val b = RfCardEndc.Card(after)
    assertEquals(a.rows.keys, b.rows.keys)
    fun expanded(card: RfCardEndc.Card, number: Int) = card.rows.getValue(number).map { row ->
        card.components(row).map { it.descriptor to it.resources } to row.last()
    }
    for (number in a.rows.keys) {
        val old = expanded(a, number)
        val current = expanded(b, number)
        if (number != 68) {
            assertEquals("field $number", old, current)
            continue
        }
        val added = current.filterNot { it in old }
        assertEquals(old, current.filterNot { it in added })
        val descriptors = current.map { it.first.single().first }
        for ((components, _) in added) {
            val d = components.single().first
            assertEquals(12, d.bytes.size)
            assertEquals(10, d.bytes[3].toInt())
            assertEquals(1, descriptors.count { it == d })
            assertTrue(ByteKey(d.bytes.copyOf().also { it[3] = 9 }) in descriptors)
        }
    }
}

/** Retain the historical Python hash and row indices, and verify the current output against it. */
internal fun referenceBuild(build: (Boolean) -> RfCardGenerator.Result): RfCardGenerator.Result {
    val previous = build(false)
    val current = build(true)
    assertOnlyRouteOrderChanged(previous.raw!!, current.raw!!)
    assertTrue(RouteReplay.probe(current.raw, matchRecords = false).none { it.missed.isNotEmpty() })
    return previous
}
