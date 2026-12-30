package im.hiroki.rfcardstudio.rfcard

/** CMN 1.42 與 RES 第 4 欄。實際路徑與參照路徑不可互換，兩者的開關設定可能不同。 */
internal class LteCmnPaths(private val cmn: Map<Int, IntArray>) {
    private data class Group(val digit: Int, val x: Int, val y: Int)
    private val pairs = mutableMapOf<Int, MutableSet<Group>>()
    private val txRefs = mutableMapOf<Int, MutableSet<Triple<Int, Int, Int>>>()

    fun index(code: Int, rx: List<IntArray>, tx: List<IntArray>) {
        val groups = pairs.getOrPut(code) { hashSetOf() }
        for ((i, row) in rx.withIndex()) {
            val path = cmn.getValue(row[4])
            require(path[2] == (row[14] and 0xfff) && path[4] == row[13] shr 8) { "CMN/RES path mismatch" }
            if (i != row[8] && i != row[9]) continue
            val a = rx.getOrNull(row[8]) ?: continue
            val b = rx.getOrNull(row[9]) ?: continue
            val (x, y) = if (a[5] < b[5]) a to b else b to a
            if (x[5] in 0..10 step 2 && y[5] == x[5] + 1) groups.add(Group(3 + x[5] / 2, x[4], y[4]))
        }
        val refs = txRefs.getOrPut(code) { hashSetOf() }
        for (row in tx) {
            val x = rx.getOrNull(row[8]) ?: continue
            val y = rx.getOrNull(row[9]) ?: continue
            refs.add(Triple(row[4], cmn.getValue(x[4])[2], cmn.getValue(y[4])[2]))
        }
    }

    fun linked(codes: Set<Int>, tx: List<Int>, rx: List<Int>): Boolean {
        if (tx.isEmpty()) return true
        val link = Triple(tx.single(), cmn.getValue(rx[0])[2], cmn.getValue(rx[1])[2])
        return codes.all { link in txRefs[it].orEmpty() }
    }

    /** 每個接收器群組都要有同一頻段內的配對紀錄，不能把兩條各自合格的路徑隨意湊在一起。 */
    fun alternatives(codes: Set<Int>, paths: Map<Int, RfCardEndc.CmnPath>): (List<Int>, Int) -> List<List<Int>> {
        data class Identity(val ref: Int, val tag: Int, val slot: Int, val chain: Int?, val lna: Set<Pair<Int, Int>>)
        val identity = cmn.mapValues { (p, r) ->
            val path = paths.getValue(p)
            Identity(r[2], r[4], r[6], path.receive, path.lna)
        }
        fun key(digit: Int, x: Int, y: Int) = Triple(digit, identity.getValue(x), identity.getValue(y))
        val available = codes.map { pairs[it].orEmpty() }.reduce { a, b -> a.intersect(b) }
            .groupBy { key(it.digit, it.x, it.y) }
        return { seed, layers ->
            val pools = (0 until layers / 2).map { i ->
                val digit = seed[0] shr (4 * i) and 15
                available[key(digit, slotPath(seed, 2 + i * 4), slotPath(seed, 4 + i * 4))].orEmpty()
            }
            var candidates = listOf(emptyList<Int>())
            for (pool in pools) candidates = candidates.flatMap { prefix -> pool.map { prefix + it.x + it.y } }
            candidates.filter { rx -> rx.map { cmn.getValue(it)[6] }.distinct().size == layers }
        }
    }

    companion object {
        /** 保留來源尾碼，從兩個接收器編號推回 PLL。只取 4RX 的前兩路時清空後半組。 */
        fun assemble(seed: List<Int>, rx: List<Int>, tx: List<Int>): List<Int> {
            require((rx.size == 2 || rx.size == 4) && tx.size <= 1)
            val digits = (0 until rx.size / 2).map { seed[0] shr (4 * it) and 15 }
            require(digits.all { it in 3..8 } && digits.distinct().size == digits.size)
            val pll = digits.map { 3 + (it - 3) / 2 }.distinct().single()
            val v = MutableList(18) { 255 }
            v[0] = digits[0] or ((digits.getOrNull(1) ?: 15) shl 4)
            v[1] = pll or ((if (rx.size == 4) pll else 15) shl 4)
            rx.forEachIndexed { i, path -> setSlotPath(v, 2 + 2 * i, path) }
            if (tx.isNotEmpty()) setSlotPath(v, 10, tx.single())
            v[16] = seed[16]
            v[17] = seed[17]
            return v
        }
    }
}
