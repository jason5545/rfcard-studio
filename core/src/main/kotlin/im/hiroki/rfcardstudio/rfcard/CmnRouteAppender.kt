package im.hiroki.rfcardstudio.rfcard

/**
 * 合併完成後，僅在 RES 補入 CMN 實驗選路。既有映射和資源索引不動，
 * 第 38 表按手機原有的查找順序插入，最後再用 RRC 描述子重查。
 */
internal class CmnRouteAppender(
    private val raw: ByteArray,
    stockRows: List<List<Int>>,
    sortVariants: Boolean,
) {
    private val original = RfCardEndc.Card(raw)
    private val descriptors = original.descriptors.toMutableList()
    private val mappings = original.mappings.toMutableList()
    private val radios = original.r31.toMutableList()
    private val records = rrcRecords(raw).toMutableList()
    private val table = original.rows[38].orEmpty().toMutableList()
    private val indices = table.indices.toMutableList()
    private val order = RouteOrder.forTable(stockRows, descriptors, mappings, 38, sortVariants)
    private val keys = table.map { order.key(it, descriptors, mappings) }.toMutableList()
    private val flags = stockRows.map { it.last() }.filter { it == 0x1fff || it == 0x3fff }.toSet()
    private val occupied = table.mapTo(hashSetOf()) { row ->
        row.dropLast(1).map { descriptorSignature(descriptors[mappings[it].first].bytes) }.sorted()
    }
    private val added = linkedMapOf<ByteKey, List<Int>>()
    val pairs = linkedMapOf<String, List<Int>>()
    val mergedResources get() = original.r31

    private fun <T> MutableList<T>.intern(value: T): Int {
        val i = indexOf(value)
        if (i >= 0) return i
        add(value)
        return lastIndex
    }

    fun available(match: TargetMatch, record: ByteKey): Boolean =
        match.signature !in occupied && record !in records

    fun append(record: ByteKey, ds: List<ByteKey>, flag: Int, choices: List<List<Int>>): Boolean {
        if (flag !in flags || ds.any { it.bytes.size != descriptors.first().bytes.size }) return false
        val signature = components(record.bytes).map(::componentSignature).sorted()
        if (signature in occupied || record in records) return false
        val ids = choices.map { radios.intern(it) }
        val nodes = ds.zip(ids).map { (d, i) -> mappings.intern(descriptors.intern(d) to i) }
        require(nodes.all { it < 0x1fff } && ids.all { it <= 0xffff }) { "LTE mapping overflow" }
        val row = nodes + flag
        val key = order.key(row, descriptors, mappings)
        val at = upperBound(keys, key)
        table.add(at, row)
        keys.add(at, key)
        indices.add(at, -1)
        records.add(record)
        occupied.add(signature)
        pairs[lteExpression(record.bytes)] = ids
        added[record] = row
        return true
    }

    fun oldPosition(pos: Int): Int = indices.indexOf(pos)
    fun newPosition(record: ByteKey): Int = table.indexOf(added.getValue(record))
    fun row(pos: Int): List<Int> = table[pos]
    val descriptorCount get() = descriptors.size
    val mappingCount get() = mappings.size
    val resourceCount get() = radios.size

    fun finish(): ByteArray {
        if (added.isEmpty()) return raw
        order.checkTable(table, descriptors, mappings)
        val rrc = field(protobufFields(raw), 7).valueBytes
        val out = with(RfCardGenerator) {
            var f5 = replaceFields(original.field5, mapOf(32 to radios.size.toLong(), 38 to concat(table.map(::u16Row))))
            if (radios.size > original.r31.size) {
                f5 = insertRepeatedAfter(f5, 31, radios.drop(original.r31.size).map(::encodeResource))
            }
            val f6 = replaceFields(original.top6, mapOf(
                1 to concat(descriptors.map { it.bytes }), 2 to descriptors.size.toLong(),
                3 to concat(mappings.map { (a, b) -> u16Row(listOf(a, b)) }), 4 to mappings.size.toLong(),
            ))
            val f7 = replaceFields(rrc, mapOf(3 to concat(records.map { it.bytes }), 7 to records.size.toLong()))
            replaceFields(raw, mapOf(5 to f5, 6 to f6, 7 to f7))
        }
        val replay = routeIndex(out)
        val checkCard = RfCardEndc.Card(out)
        check(checkCard.descriptors == descriptors && checkCard.mappings == mappings && checkCard.r31 == radios)
        check(checkCard.rows == original.rows + (38 to table) && rrcRecords(out) == records)
        check(table.filterIndexed { i, _ -> indices[i] >= 0 } == original.rows[38].orEmpty())
        check(checkCard.r61 == original.r61 && checkCard.r65 == original.r65 && checkCard.r66 == original.r66)
        for ((record, row) in added) {
            val sig = components(record.bytes).map(::componentSignature).sorted()
            val pos = replay.index[38 to sig]?.singleOrNull()
            check(pos != null && replay.rows.getValue(38)[pos] == row) { "CMN route did not replay" }
        }
        return out
    }
}
