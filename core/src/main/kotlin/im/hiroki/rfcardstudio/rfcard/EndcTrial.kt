package im.hiroki.rfcardstudio.rfcard

import im.hiroki.rfcardstudio.rfcard.RfCardEndc.Card
import im.hiroki.rfcardstudio.rfcard.RfCardEndc.Comp

/** 同一個位址的兩個控制項要同列比較。沒有要求設定和要求設定 0 是不同情況。 */
internal class Control041d(cmn: ByteArray, private val paths: Map<Int, RfCardEndc.CmnPath>) {
    private data class UnitKey(val type: Int, val revision: Long, val bus: Long, val usid: Long)
    private data class Profile(val device: UnitKey, val low: Set<ByteKey>, val high: Set<ByteKey>)
    private val instances = linkedMapOf<UnitKey, List<Pair<Int, Int>>>()
    val available get() = instances.isNotEmpty()

    init {
        val inner = protobufFields(field(protobufFields(cmn), 1).valueBytes)
        val devices = field(inner, 1).valueBytes
        val elements = field(inner, 2).valueBytes
        require(devices.size % 60 == 0 && elements.size % 16 == 0)
        for (offset in devices.indices step 60) {
            fun word(i: Int) = u32le(devices, offset + i * 4)
            if (word(6) != 0x217L || word(7) != 0x41dL) continue
            val unit = UnitKey(u16le(devices, offset), word(8), word(4), word(11))
            val keys = (elements.indices step 16).filter { i ->
                u16le(elements, i) == 1 && u32le(elements, i + 8) == (offset / 60).toLong()
            }.map { u16le(elements, it + 2) to u32le(elements, it + 4).toInt() }.sortedBy { it.first }
            require(keys.size == 2 && keys[1].first == keys[0].first + 1 && unit !in instances)
            instances[unit] = keys
        }
    }

    private fun profiles(values: List<List<Int>>): Set<Profile> {
        val settings = values.flatMap { v -> resourcePaths(v).map { paths.getValue(it).switchPayloads } }
        return instances.mapNotNullTo(hashSetOf()) { (unit, keys) ->
            val low = settings.mapNotNullTo(hashSetOf()) { it[keys[0]] }
            val high = settings.mapNotNullTo(hashSetOf()) { it[keys[1]] }
            if (low.isEmpty() && high.isEmpty()) null else Profile(unit, low, high)
        }
    }

    private val own = hashSetOf<Profile>()
    private val endc = hashSetOf<Profile>()
    private val peers = mutableListOf<Set<Profile>>()

    fun learn(stock: Card) {
        for ((field, rows) in stock.rows) for (row in rows) {
            val used = profiles(stock.components(row).flatMap { it.resources })
            own.addAll(used)
            if (field in RfCardEndc.ENDC_FIELDS) endc.addAll(used)
        }
    }

    fun peer(cmn: ByteArray, raw: ByteArray) {
        val other = Control041d(cmn, RfCardEndc.cmnPaths(cmn, includeDevice49 = true, fullSettings = true))
        if (other.instances.keys.none { it in instances }) return
        val card = Card(raw)
        val matching = hashSetOf<Profile>()
        for (field in RfCardEndc.ENDC_FIELDS) for (row in card.rows[field].orEmpty()) {
            matching.addAll(other.profiles(card.components(row).flatMap { it.resources }))
        }
        peers.add(matching)
    }

    fun classify(values: List<List<Int>>): EndcTrial.Evidence? {
        val requested = profiles(values)
        return when {
            requested.isEmpty() -> null
            endc.containsAll(requested) -> EndcTrial.Evidence.ENDC
            own.containsAll(requested) -> EndcTrial.Evidence.OTHER
            peers.any { it.containsAll(requested) } -> EndcTrial.Evidence.PEER
            else -> null
        }
    }
}

/** 只擴大 EN-DC 的候選清單。原廠路徑、開關與發射器共用先例不從合併結果學習。 */
class EndcTrial internal constructor(
    stock: Card, cmn: ByteArray, merged: Card, synthesis: LtePairPlanner.Synthesis,
) {
    enum class Evidence { ENDC, OTHER, PEER }
    private data class Setting(val key: Pair<Int, Int>, val value: ByteKey)
    private val paths = RfCardEndc.cmnPaths(cmn, includeDevice49 = true, fullSettings = true)
    internal val controls = Control041d(cmn, paths)
    private val rxPairs = hashSetOf<Pair<Setting, Setting>>()
    private val txRx = hashSetOf<Pair<Setting, Setting>>()
    private val additional: Map<List<Int>, List<List<Int>>>

    private fun settings(v: List<Int>, slots: IntProgression) = slots.filter { slotUsed(v, it) }.flatMap { slot ->
        paths.getValue(slotPath(v, slot)).switchPayloads.map { Setting(it.key, it.value) }
    }

    private fun compare(parts: List<Comp>, learn: Boolean): Boolean {
        fun record(x: Setting, y: Setting, allowed: MutableSet<Pair<Setting, Setting>>): Boolean {
            if (x.key != y.key || x.value == y.value) return true
            if (learn) allowed.add(x to y)
            return (x to y) in allowed
        }
        for (a in parts) for (b in parts) {
            if (a.tech == b.tech && a.band == b.band) continue
            for (v in a.resources) for (w in b.resources) {
                if (!learn) {
                    val first = RfCardEndc.rxPaths(v).map { paths.getValue(it).receive }
                    if (RfCardEndc.rxPaths(w).any { paths.getValue(it).receive in first }) return false
                }
                val right = settings(w, RX_SLOTS)
                for (x in settings(v, RX_SLOTS)) for (y in right) if (!record(x, y, rxPairs)) return false
                for (x in settings(v, TX_SLOTS)) for (y in right) if (!record(x, y, txRx)) return false
            }
        }
        return true
    }

    private fun key(band: Int, values: List<Int>): List<Int> {
        val (rx, tx) = resourceShape(values)
        return listOf(RfCardEndc.LTE_TECH, band, rx, tx)
    }

    init {
        controls.learn(stock)
        for (table in stock.rows.values) for (row in table) compare(stock.components(row), true)
        val pool = mutableMapOf<List<Int>, MutableSet<List<Int>>>()
        fun offer(band: Int, v: List<Int>) { pool.getOrPut(key(band, v)) { hashSetOf() }.add(v) }
        for (f in RfCardEndc.LTE_FIELDS) for (row in merged.rows[f].orEmpty()) {
            for (c in merged.components(row)) {
                val v = c.resources.single()
                val (rx, tx) = resourceShape(v)
                if (c.tech == RfCardEndc.LTE_TECH && RfDescriptor.rxLayers(c.descriptor.bytes) == rx && c.ul == (tx > 0)) {
                    offer(c.band, v)
                }
            }
        }
        synthesis.forEndc(::offer)
        val original = RfCardEndc.Translator(stock, stock, cmn).own
        additional = pool.mapValues { (k, values) ->
            (values - original[k].orEmpty().toSet()).sortedWith(RfCardEndc::compareInts)
        }.filterValues { it.isNotEmpty() }
    }

    internal fun expand(translator: RfCardEndc.Translator) {
        for ((k, values) in additional) translator.own[k] = translator.own[k].orEmpty() + values
    }

    internal fun assess(parts: List<Comp>): Evidence? {
        if (parts.none { c -> c.tech == RfCardEndc.LTE_TECH &&
                c.resources.any { it in additional[key(c.band, it)].orEmpty() } }) return null
        val values = parts.flatMap { it.resources }
        for (v in values) {
            val rx = RfCardEndc.rxPaths(v).map { paths.getValue(it) }
            if (rx.any { it.receive == null || it.lna.isEmpty() } || rx.map { it.receive }.distinct().size != rx.size) return null
            val inputs = rx.flatMap { it.lna }
            if (inputs.distinct().size != inputs.size) return null
            if (TX_SLOTS.any { slotUsed(v, it) && paths.getValue(slotPath(v, it)).trackers.isEmpty() }) return null
        }
        if (!compare(parts, false)) return null
        return controls.classify(values)
    }
}
