package im.hiroki.rfcardstudio.rfcard

/**
 * Order inside one band tuple, inferred from 123 SM8750/SM8850 cards (PR #1). Compare a whole
 * column before the next one. Bandwidth only breaks ties introduced by combining different cards.
 * A firmware's original rows must stay in order. Use the old band key for a table that disagrees
 * or where the descriptor layout hasn't been checked. NR-CA has its own search.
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
                // Byte 10 is the UL class, also for UL CA components without the active TX path.
                add(ds.count { it[10].toInt() != 0 })
                ds.mapTo(this) { it[10].toInt() and 255 }
            }
            ds.mapTo(this, RfDescriptor::dlClass)
            ds.mapTo(this, RfDescriptor::rxLayers)
            ds.mapTo(this, RfDescriptor::dlBandwidth)
            ds.mapTo(this, RfDescriptor::ulBandwidth)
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
            if (sortVariants && descriptors.firstOrNull()?.bytes?.size == RfDescriptor.LEGACY_SIZE) {
                val order = RouteOrder(endc, true)
                if (RfCardEndc.inOrder(rows.map { order.key(it, descriptors, mappings) })) return order
            }
            return RouteOrder(endc, false)
        }
    }
}
