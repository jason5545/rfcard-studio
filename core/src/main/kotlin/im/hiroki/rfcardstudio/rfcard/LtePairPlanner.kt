package im.hiroki.rfcardstudio.rfcard

/**
 * 只補 LTE A+A、單一上行。每側只取手機原廠的 5.31 資源，列舉兩側的配對就能完整搜尋。
 * 實驗模型允許新的跨頻路徑搭配，保留接收鏈、LNA、PLL 與開關檢查。不變更原廠或已合併的列。
 */
internal class LtePairPlanner(
    tables: RouteNodeTables,
    rows: Map<Int, List<List<Int>>>,
    resources: List<List<Int>>,
    cmn: ByteArray,
) {
    private data class Role(val band: Int, val layers: Int, val uplink: Boolean)
    private data class Pattern(val pll: Int, val chains: List<Int>)
    private data class Setting(val port: Pair<Int, Int>, val state: Int)
    private data class Resource(
        val id: Int,
        val rx: List<Int>,
        val tx: List<Int>,
        val pattern: Pattern,
        val chains: Set<Int>,
        val receivers: Set<Int>,
        val inputs: Set<Pair<Int, Int>>,
        val switches: Set<Setting>,
        val codes: Set<Int>,
    ) {
        val paths = rx + tx
    }

    private val candidates = mutableMapOf<Role, MutableList<Resource>>()
    private val pairCounts = mutableMapOf<Pair<Pattern, Pattern>, Int>()
    private val patternCounts = mutableMapOf<Pair<Role, Pattern>, Int>()
    private val resourceCounts = mutableMapOf<Pair<Role, Int>, Int>()
    private val usage = mutableMapOf<Pair<Role, Int>, Int>()
    private val stockPairs = hashSetOf<Pair<Int, Int>>()
    private val mixed = hashSetOf<Pair<Setting, Setting>>()

    private fun <K> MutableMap<K, Int>.addOne(key: K) { this[key] = getOrDefault(key, 0) + 1 }
    private fun pair(p: Int, q: Int) = minOf(p, q) to maxOf(p, q)

    init {
        val chains = RfCardEndc.cmnPaths(cmn, includeDevice49 = true)
        val bands = RfCardSubband.pathBands(cmn)
        val all = resources.mapIndexedNotNull { id, values ->
            val rx = RfCardEndc.rxPaths(values)
            val tx = TX_SLOTS.filter { slotUsed(values, it) }.map { slotPath(values, it) }
            if (rx.size !in listOf(2, 4) || (rx + tx).distinct().size != rx.size + tx.size) return@mapIndexedNotNull null
            val inputs = rx.flatMap { chains[it]?.lna.orEmpty() }
            val receive = rx.mapNotNull { chains[it]?.receive }
            if (rx.any { chains[it]?.lna.isNullOrEmpty() } || inputs.distinct().size != inputs.size ||
                receive.distinct().size != rx.size || tx.any { chains[it]?.trackers.isNullOrEmpty() }
            ) return@mapIndexedNotNull null
            val codes = (rx + tx).map { p ->
                bands[p].orEmpty().filter { it.first == RfCardSubband.LTE }.map { it.second }.toSet()
            }.reduce { a, b -> a.intersect(b) }
            if (codes.isEmpty()) return@mapIndexedNotNull null
            Resource(
                id, rx, tx, Pattern(values[1] and 15, receive.take(2)), receive.toSet(), resourceReceivers(values),
                inputs.toSet(), rx.flatMap { p -> chains.getValue(p).switches.map { Setting(it.key, it.value) } }.toSet(), codes,
            )
        }.associateBy { it.id }
        val single = mutableMapOf<Int, Set<Int>>()
        val supported = mutableMapOf<Int, Set<Int>>()
        val stockTx = hashSetOf<Pair<Int, List<Int>>>()
        for ((field, table) in rows) for (row in table) {
            val parts = row.dropLast(1).mapNotNull { node ->
                val (di, ri) = tables.mappings[node]
                val d = tables.descriptors[di].bytes
                val v = all[ri] ?: return@mapNotNull null
                val role = Role(RfDescriptor.band(d), RfDescriptor.rxLayers(d), RfDescriptor.hasUl(d))
                if (v.rx.size != role.layers || v.tx.isNotEmpty() != role.uplink) return@mapNotNull null
                supported[role.band] = supported[role.band]?.intersect(v.codes) ?: v.codes
                if (field == 36) single[role.band] = single[role.band]?.intersect(v.codes) ?: v.codes
                if (role.uplink) stockTx.add(role.band to v.tx)
                usage.addOne(role to ri)
                role to v
            }
            for (i in parts.indices) for (j in i + 1 until parts.size) {
                if (parts[i].first.band == parts[j].first.band) continue
                val left = parts[i].second
                val right = parts[j].second
                for (p in left.paths) for (q in right.paths) stockPairs.add(pair(p, q))
                for (a in left.switches) for (b in right.switches) if (a.port == b.port && a.state != b.state) {
                    mixed.add(a to b)
                    mixed.add(b to a)
                }
            }
            if (field != 38 || parts.size != 2 || parts[0].first.band == parts[1].first.band ||
                !parts[0].first.uplink || parts[1].first.uplink ||
                row.dropLast(1).any { RfDescriptor.dlClass(tables.descriptors[tables.mappings[it].first].bytes) != 1 }
            ) continue
            pairCounts.addOne(parts[0].second.pattern to parts[1].second.pattern)
            for ((role, v) in parts) {
                patternCounts.addOne(role to v.pattern)
                resourceCounts.addOne(role to v.id)
            }
        }
        for ((band, observed) in supported) {
            // B32 等純下行頻段沒有單頻列。只在原廠其他組合能唯一辨認代碼時補入。
            val codes = single[band] ?: observed.takeIf { it.size == 1 } ?: continue
            if (codes.isEmpty()) continue
            for (v in all.values) {
                if (!v.codes.containsAll(codes) || v.tx.isNotEmpty() && (band to v.tx) !in stockTx) continue
                candidates.getOrPut(Role(band, v.rx.size, v.tx.isNotEmpty())) { mutableListOf() }.add(v)
            }
        }
    }

    private fun compatible(a: Resource, b: Resource): Boolean =
        a.paths.none { it in b.paths } && a.chains.none { it in b.chains } &&
            a.inputs.none { it in b.inputs } && a.receivers.none { it in b.receivers } &&
            a.switches.none { x -> b.switches.any { y -> x.port == y.port && x.state != y.state && (x to y) !in mixed } }

    /** 與離線模型同樣優先比對兩側的 PLL 和前兩條接收鏈，再用頻段偏好與原廠配對打破平手。 */
    fun pick(descriptors: List<ByteKey>): List<Int>? {
        if (descriptors.size != 2) return null
        val (primary, secondary) = descriptors.map { key ->
            val d = key.bytes
            if (RfDescriptor.tech(d) != RfCardEndc.LTE_TECH || RfDescriptor.dlClass(d) != 1 ||
                RfDescriptor.ulClass(d) != (if (RfDescriptor.hasUl(d)) 1 else 0)
            ) return null
            Role(RfDescriptor.band(d), RfDescriptor.rxLayers(d), RfDescriptor.hasUl(d))
        }
        if (primary.band == secondary.band || !primary.uplink || secondary.uplink) return null
        var best: List<Int>? = null
        var score: IntArray? = null
        for (a in candidates[primary].orEmpty()) for (b in candidates[secondary].orEmpty()) {
            if (!compatible(a, b)) continue
            val rank = intArrayOf(
                pairCounts.getOrDefault(a.pattern to b.pattern, 0),
                patternCounts.getOrDefault(primary to a.pattern, 0) + patternCounts.getOrDefault(secondary to b.pattern, 0),
                resourceCounts.getOrDefault(primary to a.id, 0) + resourceCounts.getOrDefault(secondary to b.id, 0),
                -a.paths.sumOf { p -> b.paths.count { q -> pair(p, q) !in stockPairs } },
                usage.getOrDefault(primary to a.id, 0) + usage.getOrDefault(secondary to b.id, 0),
            )
            val old = score
            if (old != null) {
                val i = rank.indices.firstOrNull { rank[it] != old[it] } ?: continue
                if (rank[i] < old[i]) continue
            }
            best = listOf(a.id, b.id)
            score = rank
        }
        return best
    }
}
