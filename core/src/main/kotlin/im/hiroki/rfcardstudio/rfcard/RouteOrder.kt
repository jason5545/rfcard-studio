package im.hiroki.rfcardstudio.rfcard

/**
 * 同一組頻段內，逐欄比較所有載波，詳見 docs/route-replay.md。
 * 原廠表的列序若不符合這套規則，該表只按原來的頻段鍵插入，保留原廠列的相對順序。
 */
internal class RouteOrder private constructor(
    private val number: Int,
    private val variants: Boolean,
) {
    private val endc = number in RfCardEndc.ENDC_FIELDS
    private val nrca = number in RfCardEndc.NRCA_FIELDS

    fun key(row: List<Int>, descriptors: List<ByteKey>, mappings: List<Pair<Int, Int>>): List<Int> {
        if (!variants) return if (endc) RfCardEndc.rowKey(row, descriptors, mappings) else rowBandKey(row, descriptors, mappings)
        val ds = row.dropLast(1).map { descriptors[mappings[it].first].bytes }
        return buildList {
            if (endc) add(ds.count { RfDescriptor.tech(it) == RfCardEndc.NR_TECH })
            ds.mapTo(this, RfDescriptor::band)
            if (nrca) {
                // 12 位元組格式只比位移 3 的低兩位。PLR110 的 0x0c 和 0x08 同級，再依後續欄位排序。
                ds.mapTo(this) { it[3].toInt() and 3 }
                ds.mapTo(this, RfDescriptor::ulClass)
            } else if (!endc) {
                add(ds.count { RfDescriptor.ulClass(it) != 0 })
                ds.mapTo(this, RfDescriptor::ulClass)
            }
            ds.mapTo(this, RfDescriptor::dlClass)
            ds.mapTo(this, RfDescriptor::rxLayers)
            if (!nrca) {
                ds.mapTo(this, RfDescriptor::dlBandwidth)
                ds.mapTo(this, RfDescriptor::ulBandwidth)
            }
        }
    }

    /** Verify every equal-key run, including original rows displaced by a later insertion. */
    fun checkTable(rows: List<List<Int>>, descriptors: List<ByteKey>, mappings: List<Pair<Int, Int>>) {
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
            number: Int,
            sortVariants: Boolean,
        ): RouteOrder {
            val size = descriptors.firstOrNull()?.bytes?.size
            // 10 位元組格式在位移 3 的欄位定義不同。
            val supported = if (number in RfCardEndc.NRCA_FIELDS) size == RfDescriptor.LEGACY_SIZE else size in RfDescriptor.SIZES
            if (sortVariants && supported) {
                val order = RouteOrder(number, true)
                if (RfCardEndc.inOrder(rows.map { order.key(it, descriptors, mappings) })) return order
            }
            return RouteOrder(number, false)
        }
    }
}
