package im.hiroki.rfcardstudio.rfcard

/**
 * Order inside one band tuple, inferred from 133 SM8750/SM8850/SM8975 cards (PR #1). Compare a whole
 * column before the next one. Bandwidth only breaks ties introduced by combining different cards.
 * A firmware's original rows must stay in order. Use the old band key for a table that disagrees. NR-CA has its own search.
 */
internal class RouteOrder(
    private val endc: Boolean,
    private val variants: Boolean,
) {
    fun key(row: List<Int>, descriptors: List<ByteKey>, mappings: List<Pair<Int, Int>>): List<Int> {
        if (!variants) return if (endc) RfCardEndc.rowKey(row, descriptors, mappings) else rowBandKey(row, descriptors, mappings)
        val ds = row.dropLast(1).map { descriptors[mappings[it].first].bytes }
        return buildList {
            if (endc) add(ds.count { RfDescriptor.tech(it) == RfCardEndc.NR_TECH })
            ds.mapTo(this, RfDescriptor::band)
            if (!endc) {
                add(ds.count { RfDescriptor.ulClass(it) != 0 })
                ds.mapTo(this, RfDescriptor::ulClass)
            }
            ds.mapTo(this, RfDescriptor::dlClass)
            ds.mapTo(this, RfDescriptor::rxLayers)
            ds.mapTo(this, RfDescriptor::dlBandwidth)
            ds.mapTo(this, RfDescriptor::ulBandwidth)
        }
    }

    /** Verify every equal-key run, including original rows displaced by a later insertion. */
    fun checkTable(number: Int, rows: List<List<Int>>, descriptors: List<ByteKey>, mappings: List<Pair<Int, Int>>) {
        val keys = rows.map { key(it, descriptors, mappings) }
        check(RfCardEndc.inOrder(keys)) { "route field $number is out of order" }
        for (i in keys.indices) {
            if (i > 0 && keys[i] == keys[i - 1]) continue
            check(lowerBound(keys, keys[i]) == i) { "route field $number: search misses run at $i" }
        }
    }

    companion object {
        fun forTable(
            rows: List<List<Int>>,
            descriptors: List<ByteKey>,
            mappings: List<Pair<Int, Int>>,
            endc: Boolean,
            sortVariants: Boolean,
        ): RouteOrder {
            if (sortVariants && descriptors.firstOrNull()?.bytes?.size in RfDescriptor.SIZES) {
                val order = RouteOrder(endc, true)
                if (RfCardEndc.inOrder(rows.map { order.key(it, descriptors, mappings) })) return order
            }
            return RouteOrder(endc, false)
        }
    }
}
