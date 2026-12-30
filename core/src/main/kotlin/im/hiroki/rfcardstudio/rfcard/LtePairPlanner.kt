package im.hiroki.rfcardstudio.rfcard

/**
 * 只補單一上行的 LTE A+A。原廠卡的 5.31 是有限集合，列舉配對即可完整搜尋。
 * 使用原始 RES 和 CMN，避免把這輪新增的路由當成原廠證據。對照 res_lte_pairs.py。
 */
internal class LtePairPlanner(raw: ByteArray, cmn: ByteArray) {
    private data class Role(val band: Int, val layers: Int, val uplink: Boolean)
    private data class Pattern(val pll: Int, val chains: List<Int>)
    private data class Profile(val pattern: Pattern, val tail: List<Int>)
    private data class Setting(val port: Pair<Int, Int>, val state: ByteKey)
    private data class Resource(
        val id: Int,
        val rx: List<Int>,
        val tx: List<Int>,
        val chains: List<Int>,
        val receivers: Set<Int>,
        val inputs: List<Set<Pair<Int, Int>>>,
        val switches: Set<Setting>,
        val txSwitches: Set<Setting>,
        val codes: Set<Int>,
        val profile: Profile,
        val valid: Boolean,
    ) {
        val paths = rx + tx
        val pattern get() = profile.pattern
        val ports = inputs.flatten().toSet()
    }

    private data class Part(val role: Role, val resource: Resource) {
        val matches get() = resource.rx.size == role.layers && resource.tx.isNotEmpty() == role.uplink
        val key get() = role to resource.id
    }

    private data class Context(
        val primary: Set<Profile>?, val secondary: Set<Profile>?,
        val first: Profile, val second: Profile,
    )

    private val candidates = mutableMapOf<Role, MutableList<Resource>>()
    private val profiles = mutableMapOf<Int, MutableSet<Profile>>()
    private val contexts = hashSetOf<Context>()
    private val pairCounts = mutableMapOf<Pair<Pattern, Pattern>, Int>()
    private val layerCounts = mutableMapOf<Pair<Pair<Pattern, Pattern>, Pair<Int, Int>>, Int>()
    private val patternCounts = mutableMapOf<Pair<Role, Pattern>, Int>()
    private val resourceCounts = mutableMapOf<Pair<Role, Int>, Int>()
    private val usage = mutableMapOf<Pair<Role, Int>, Int>()
    private val stockPairs = hashSetOf<Pair<Int, Int>>()
    private val stockTx = hashSetOf<Pair<Int, List<Int>>>()
    private val shared = hashSetOf<Pair<Pair<Role, Int>, Pair<Role, Int>>>()
    private val mixed = hashSetOf<Pair<Setting, Setting>>()
    private val txRx = hashSetOf<Pair<Setting, Setting>>()

    private fun <K> MutableMap<K, Int>.addOne(key: K) { this[key] = getOrDefault(key, 0) + 1 }
    private fun pair(p: Int, q: Int) = minOf(p, q) to maxOf(p, q)
    private fun role(d: ByteArray) = Role(RfDescriptor.band(d), RfDescriptor.rxLayers(d), RfDescriptor.hasUl(d))

    private fun eligible(d: ByteArray): Boolean =
        RfDescriptor.tech(d) == RfCardEndc.LTE_TECH && RfDescriptor.dlClass(d) == 1 &&
            RfDescriptor.ulClass(d) == (if (RfDescriptor.hasUl(d)) 1 else 0) &&
            RfDescriptor.rxLayers(d).let { it == 2 || it == 4 }

    init {
        val card = RfCardEndc.Card(raw)
        val paths = RfCardEndc.cmnPaths(cmn, includeDevice49 = true, fullSettings = true)
        val bands = RfCardSubband.pathBands(cmn)
        fun settings(ids: List<Int>) = ids.flatMap { p ->
            paths[p]?.switchPayloads.orEmpty().map { Setting(it.key, it.value) }
        }.toSet()
        val all = card.r31.mapIndexed { id, values ->
            val rx = RfCardEndc.rxPaths(values)
            val tx = TX_SLOTS.filter { slotUsed(values, it) }.map { slotPath(values, it) }
            val inputs = rx.map { paths[it]?.lna.orEmpty() }
            val receive = rx.map { paths[it]?.receive ?: -1 }
            val receivers = resourceReceivers(values)
            val codes = (rx + tx).map { p ->
                bands[p].orEmpty().filter { it.first == RfCardSubband.LTE }.map { it.second }.toSet()
            }.reduceOrNull { a, b -> a.intersect(b) }.orEmpty()
            val valid = (rx.size == 2 || rx.size == 4) && (rx + tx).distinct().size == rx.size + tx.size &&
                -1 !in receive && receive.distinct().size == rx.size && inputs.all { it.isNotEmpty() } &&
                inputs.flatten().let { it.distinct().size == it.size } && tx.all { !paths[it]?.trackers.isNullOrEmpty() } &&
                receivers.count { it < 256 } == rx.size / 2 && receivers.any { it >= 256 }
            Resource(id, rx, tx, receive, receivers, inputs, settings(rx), settings(tx), codes,
                Profile(Pattern(values[1] and 15, receive.take(2)), values.drop(16)), valid)
        }
        val single = mutableMapOf<Int, Set<Int>>()
        val supported = mutableMapOf<Int, Set<Int>>()
        fun descriptor(node: Int) = card.descriptors[card.mappings[node].first].bytes
        fun part(node: Int) = Part(role(descriptor(node)), all[card.mappings[node].second])
        // 先建立各頻段的單頻配置集合。尾端欄位只比對內容，不假定其電氣意義。
        for (row in card.rows[36].orEmpty()) {
            val (key, v) = part(row.first())
            profiles.getOrPut(key.band) { hashSetOf() }.add(v.profile)
            single[key.band] = single[key.band]?.intersect(v.codes) ?: v.codes
        }
        for (field in RfCardEndc.LTE_FIELDS) for (row in card.rows[field].orEmpty()) {
            val nodes = row.dropLast(1)
            val parts = nodes.map(::part)
            for (p in parts) {
                if (!p.matches) continue
                val (key, v) = p
                supported[key.band] = supported[key.band]?.intersect(v.codes) ?: v.codes
                if (key.uplink) stockTx.add(key.band to v.tx)
                usage.addOne(p.key)
            }
            for (i in parts.indices) for (j in i + 1 until parts.size) {
                if (parts[i].role.band == parts[j].role.band) continue
                val a = parts[i].resource
                val b = parts[j].resource
                for (p in a.paths) for (q in b.paths) stockPairs.add(pair(p, q))
                remember(a.switches, b.switches, mixed)
                remember(b.switches, a.switches, mixed)
                remember(a.txSwitches, b.switches, txRx)
                remember(b.txSwitches, a.switches, txRx)
            }
            if (field != 38 || !nodes.all { eligible(descriptor(it)) } || !parts.all { it.matches }) continue
            val (a, b) = parts
            if (a.role.band == b.role.band || !a.role.uplink || b.role.uplink) continue
            val patterns = a.resource.pattern to b.resource.pattern
            pairCounts.addOne(patterns)
            layerCounts.addOne(patterns to (a.role.layers to b.role.layers))
            contexts.add(context(a, b))
            for (p in parts) {
                patternCounts.addOne(p.role to p.resource.pattern)
                resourceCounts.addOne(p.key)
            }
        }
        // 僅採用同一列 EN-DC 的兩個 LTE 分量。NR 的資源索引屬於另一張表。
        for (field in RfCardEndc.ENDC_FIELDS) for (row in card.rows[field].orEmpty()) {
            val lte = row.dropLast(1).filter { eligible(descriptor(it)) }.map(::part)
            for (a in lte) for (b in lte) {
                if (a.role.uplink && !b.role.uplink && a.role.band != b.role.band) shared.add(a.key to b.key)
            }
        }
        for (band in single.keys + supported.keys) {
            val codes = single[band] ?: supported[band]?.takeIf { it.size == 1 } ?: continue
            if (codes.isEmpty()) continue
            for (v in all) if (v.valid && v.codes.containsAll(codes)) {
                candidates.getOrPut(Role(band, v.rx.size, v.tx.isNotEmpty())) { mutableListOf() }.add(v)
            }
        }
    }

    private fun context(a: Part, b: Part) =
        Context(profiles[a.role.band], profiles[b.role.band], a.resource.profile, b.resource.profile)

    private fun remember(left: Set<Setting>, right: Set<Setting>, evidence: MutableSet<Pair<Setting, Setting>>) {
        for (x in left) for (y in right) if (x.port == y.port && x.state != y.state) evidence.add(x to y)
    }

    private fun compatible(primary: Part, secondary: Part): Boolean {
        val a = primary.resource
        val b = secondary.resource
        if (a.receivers.any { it in b.receivers }) return false
        val overlap = a.paths.any { it in b.paths } || a.chains.any { it in b.chains } || a.ports.any { it in b.ports }
        if (overlap) {
            if ((primary.key to secondary.key) !in shared || a.rx.size != 2 || b.rx.size != 2 ||
                a.chains[1] != b.chains[1] || a.inputs[1] != b.inputs[1] || a.chains[0] == b.chains[0] ||
                a.inputs[0].any { it in b.inputs[0] } || a.paths.any { it in b.paths && (it != a.rx[1] || it != b.rx[1]) }
            ) return false
        } else if ((primary.role.band to a.tx) !in stockTx) return false
        // 共用第二路時不可混用設定。其他配對要有完整設定值共存的先例，TX/RX 須保留方向。
        fun allowed(left: Set<Setting>, evidence: Set<Pair<Setting, Setting>>) = left.none { x ->
            b.switches.any { y -> x.port == y.port && x.state != y.state && (overlap || (x to y) !in evidence) }
        }
        return allowed(a.switches, mixed) && allowed(a.txSwitches, txRx)
    }

    fun pick(descriptors: List<ByteKey>): List<Int>? {
        if (descriptors.size != 2 || !descriptors.all { eligible(it.bytes) }) return null
        val (primary, secondary) = descriptors.map { role(it.bytes) }
        if (primary.band == secondary.band || !primary.uplink || secondary.uplink) return null
        var best: List<Int>? = null
        var score: IntArray? = null
        for (a in candidates[primary].orEmpty()) for (b in candidates[secondary].orEmpty()) {
            val left = Part(primary, a)
            val right = Part(secondary, b)
            if (!compatible(left, right)) continue
            val patterns = a.pattern to b.pattern
            val rank = intArrayOf(
                if (context(left, right) in contexts) 1 else 0,
                pairCounts.getOrDefault(patterns, 0),
                layerCounts.getOrDefault(patterns to (primary.layers to secondary.layers), 0),
                patternCounts.getOrDefault(primary to a.pattern, 0) + patternCounts.getOrDefault(secondary to b.pattern, 0),
                resourceCounts.getOrDefault(left.key, 0) + resourceCounts.getOrDefault(right.key, 0),
                -a.paths.sumOf { p -> b.paths.count { q -> pair(p, q) !in stockPairs } },
                usage.getOrDefault(left.key, 0) + usage.getOrDefault(right.key, 0),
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
