package im.hiroki.rfcardstudio.rfcard

/**
 * The route rows of [builtRaw] (LTE CA, EN-DC and NR-CA tables, contiguous NR carriers one by one) that break the
 * receiver rules every stock row of 137 cards keeps, as "table/row: B1 67/51 + B41 243/243" (qcom-rfcard-efs-override
 * tools/res_audit.py, written apart from the generator):
 *
 * - two bands hold one receiver ([resourceReceivers]) with a pair of resources the base card's own rows never give two
 *   bands (two such rows crash-looped the OnePlus 13's modem, 2026-12-16, trm_rf_alloc.cpp:1696 and
 *   rf_nr5g_scout_cfg.c:1287);
 * - two carriers of one band share some receivers but not all ([RfCardEndc.receiverRelation]);
 * - the carriers of a contiguous NR component share any receiver, or the component has no resource list;
 * - a resource names a receiver that none of the phone's cards ([phoneCards], the base card alone if left out) does, or two bands with a TX path transmit through one envelope
 *   tracker output of the base's cmn ([baseCmn]) on paths no stock row pairs so (each crashed the OnePlus 13's modem
 *   on 2026-12-17: get_channel_based_rx_alloc, and rf_nr5g_scout_cfg.c:1287 again);
 * - a resource that is not the base card's own names one LNA input of the base's cmn twice: two antennas taken for four
 *   (B7 on the OnePlus 15, 2026-12-20). Receive paths the card's own resources name together are let through: the
 *   OnePlus 15 firmware's 0400 has its low bands at 4RX on three inputs (B28 on 35, 36, 254, 37), and a new n28
 *   resource on those paths with other receivers is that card's own doing;
 * - a path ([slotPath], both bytes) is not one the base card's own rows give that band in that direction: read by its low
 *   byte alone, the OnePlus 15's n41 came out transmitting on 60, B8's receive path, for 316 (2026-12-18). A path the base's
 *   cmn names for the band is let through too, in the direction its chain has (a transmit path's names an envelope
 *   tracker, as every stock TX path of the Ace 6T's 0355 does and none of its RX paths): field 1.43 lists every band
 *   entry the base's own paths of that band all carry ([RfCardSubband.pathBands]). The base card may leave such a path
 *   out of its own rows: 0355 has B1 on 32, B3 on 68 and B41 on 133 and 134 in its cmn, with the devices its sister card
 *   0351 routes them through, and in no row ([ResourceTranslator]'s samePaths, 2026-12-21). 60 is B8's alone, and a
 *   receive path.
 *
 * Empty for a build that keeps them.
 */
internal fun receiverClashes(baseRaw: ByteArray, builtRaw: ByteArray, baseCmn: ByteArray? = null, phoneCards: Set<Int> = receiversOf(baseRaw)): List<String> {
    val paths = baseCmn?.let(RfCardEndc::cmnPaths).orEmpty()
    fun tx(v: List<Int>) = TX_SLOTS.filter { slotUsed(v, it) }.map { slotPath(v, it) }.toSet()
    /** (technology, band, is TX) → the paths the base card's own rows have there. */
    val ownPaths = HashMap<Triple<Int, Int, Boolean>, HashSet<Int>>()
    fun slots(v: List<Int>) = PATH_SLOTS.filter { slotUsed(v, it) }.map { (it >= TX_SLOTS.first) to slotPath(v, it) }
    fun oneDevice(a: RfCardEndc.Comp, va: List<Int>, c: RfCardEndc.Comp, vc: List<Int>) =
        tx(va).flatMap { paths[it]?.trackers.orEmpty() }.any { out -> tx(vc).any { out in paths[it]?.trackers.orEmpty() } }
    val stockTx = HashSet<Set<Set<Int>>>()

    fun tag(c: RfCardEndc.Comp, v: List<Int>) = "${if (RfDescriptor.tech(c.descriptor.bytes) == 7) "n" else "B"}${c.band} ${v[0]}/${v[1]}"
    fun shares(va: List<Int>, vc: List<Int>) = resourceReceivers(va).any { it in resourceReceivers(vc) }

    val stock = HashSet<Pair<List<Int>, List<Int>>>()
    val base = RfCardEndc.Card(baseRaw)
    val own = (base.r31 + base.r61).toSet()
    val ownRx = own.mapTo(HashSet()) { RfCardEndc.rxPaths(it) }
    for (table in base.rows.values) {
        for (row in table) {
            val comps = base.components(row)
            for (c in comps) for (v in c.resources) for ((isTx, path) in slots(v)) ownPaths.getOrPut(Triple(c.tech, c.band, isTx)) { HashSet() }.add(path)
            for (i in comps.indices) for (j in i + 1 until comps.size) {
                val a = comps[i]
                val c = comps[j]
                if (a.tech == c.tech && a.band == c.band) continue
                for (va in a.resources) for (vc in c.resources) if (oneDevice(a, va, c, vc)) stockTx.add(setOf(tx(va), tx(vc)))
                for (va in a.resources) for (vc in c.resources) if (shares(va, vc)) {
                    stock.add(va to vc)
                    stock.add(vc to va)
                }
            }
        }
    }
    // (technology, band) -> the cmn 1.43 entries every one of the base's own paths of the band has.
    val pathBands = baseCmn?.let(RfCardSubband::pathBands).orEmpty()
    val served = HashMap<Pair<Int, Int>, Set<Pair<Int, Int>>>()
    for ((key, own) in ownPaths.entries.groupBy({ it.key.first to it.key.second }, { it.value })) {
        val code = if (key.first == RfCardEndc.NR_TECH) RfCardSubband.NR else RfCardSubband.LTE
        val all = own.flatten()
        if (all.any { it !in pathBands }) continue
        served[key] = all.map { p -> pathBands.getValue(p).filterTo(HashSet()) { it.first == code } }.reduce { a, b -> a.intersect(b).toHashSet() }
    }
    fun cmnServes(tech: Int, band: Int, isTx: Boolean, path: Int): Boolean {
        val need = served[tech to band]
        val have = pathBands[path]
        return !need.isNullOrEmpty() && have != null && have.containsAll(need) && paths[path]?.trackers.orEmpty().isNotEmpty() == isTx
    }
    val out = LinkedHashSet<String>()
    val built = RfCardEndc.Card(builtRaw)
    for ((number, table) in built.rows) {
        for ((index, row) in table.withIndex()) {
            val comps = built.components(row)
            for (c in comps) {
                if (c.contiguous && c.resources.isEmpty()) out.add("$number/$index: n${c.band} contiguous without a resource list")
                for (v in c.resources) if (resourceReceivers(v).any { it !in phoneCards }) out.add("$number/$index: ${tag(c, v)} is not a receiver of this phone")
                for (v in c.resources) if (v !in own && RfCardEndc.rxPaths(v) !in ownRx) {
                    val inputs = RfCardEndc.rxPaths(v).flatMap { paths[it]?.lna.orEmpty() }
                    if (inputs.size != inputs.toSet().size) out.add("$number/$index: ${tag(c, v)} names an LNA input twice")
                }
                for (v in c.resources) for ((isTx, path) in slots(v)) {
                    if (path !in ownPaths[Triple(c.tech, c.band, isTx)].orEmpty() && !cmnServes(c.tech, c.band, isTx, path)) {
                        out.add("$number/$index: ${tag(c, v)} ${if (isTx) "TX" else "RX"} path $path is not one of the card's own for the band")
                    }
                }
                for (i in c.resources.indices) for (j in i + 1 until c.resources.size) {
                    if (shares(c.resources[i], c.resources[j])) out.add("$number/$index: ${tag(c, c.resources[i])} + ${tag(c, c.resources[j])} (contiguous)")
                }
            }
            for (i in comps.indices) for (j in i + 1 until comps.size) {
                val a = comps[i]
                val c = comps[j]
                val same = a.tech == c.tech && a.band == c.band
                for (va in a.resources) for (vc in c.resources) {
                    val broken = if (same) RfCardEndc.receiverRelation(va, vc) == null else shares(va, vc) && (va to vc) !in stock
                    if (broken) out.add("$number/$index: ${tag(a, va)} + ${tag(c, vc)}")
                    if (!same && oneDevice(a, va, c, vc) && setOf(tx(va), tx(vc)) !in stockTx) out.add("$number/$index: ${tag(a, va)} + ${tag(c, vc)} transmit on one device")
                }
            }
        }
    }
    return out.toList()
}

/** The receivers a card's resources name ([resourceReceivers]). A small card may use one PLL where the phone has three. */
internal fun receiversOf(raw: ByteArray): Set<Int> = RfCardEndc.Card(raw).let { card -> (card.r31 + card.r61).flatMap { resourceReceivers(it) }.toSet() }

/**
 * The NR-CA records of [builtRaw] that the modem's search would find no row for ([RfCardNrca.foundRow]), with every
 * band group with UL as PCell, less those of [baseRaw] (stock SUL records have no route at all), as a failure note;
 * null when there are none.
 */
internal fun nrcaProblem(baseRaw: ByteArray, builtRaw: ByteArray): String? {
    fun unserved(raw: ByteArray): Set<String> {
        if (!RfCardNrca.hasNrca(raw)) return emptySet()
        val card = RfCardEndc.Card(raw)
        val rrc = RfCardEndc.Rrc(field(protobufFields(raw), 7).valueBytes, RfCardEndc.NRCA_RRC)
        val out = HashSet<String>()
        for (k in rrc.refs.indices) {
            val bgs = rrc.record(k).first
            val number = mapOf(1 to 68, 2 to 70, 3 to 72, 4 to 74, 5 to 76)[bgs.size] ?: continue
            val table = card.rows[number] ?: emptyList()
            for (pcell in bgs.indices) {
                if (RfCardEndc.bgGet(bgs[pcell], "ul_bw_class") == 0) continue
                if (RfCardNrca.foundRow(table, card.descriptors, card.mappings, bgs, pcell) == null) {
                    out.add("${RfCardEndc.recordExpression(bgs)} with ${RfCardNrca.nrcaName(listOf(bgs[pcell]))} as PCell")
                }
            }
        }
        return out
    }
    val missing = unserved(builtRaw) - unserved(baseRaw)
    return missing.takeIf { it.isNotEmpty() }?.let { "${it.size} NR-CA records find no row: ${it.take(3).joinToString("; ")}" }
}
