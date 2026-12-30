package im.hiroki.rfcardstudio.rfcard

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LtePairPlannerTest {
    private fun cards(id: String): Map<String, ByteArray> {
        val root = System.getenv("RFCARD_REPLAY").orEmpty()
        assumeTrue(root.isNotEmpty() && System.getenv("RFCARD_REPLAY_BASE") == id)
        val files = File(root).walkTopDown().filter { it.isFile && RfCardPhone.cardOf(it.name) != null }
            .associate { it.path to it.readBytes() }
        return RfCardPhone.pick(files).mapValues { files.getValue(it.value) }
    }

    @Test
    fun onePlus13Merged() {
        val cards = cards("0542")
        val base = cards.getValue("0542")
        val original = readCard(base)
        val cmn = cardCmn(original)
        val pack = FiveGPack.parse(File("../app/src/main/assets/myron-5g.txt").readText())
        val choice = RfCardDonor.choose("0542", base, cards, null, ulCa = true, lowerMimo = true, endc = true,
            nrca = true, fiveGOnly = pack.cards(), experimentalLtePairs = true)
        val donors = choice.ranked.filter { it.result.accepted }.map { it.card to cards.getValue(it.card) }
        assertTrue(choice.ranked.all { it.result.summary?.experimentalPairs.isNullOrEmpty() })
        val subband = RfCardSubband.pickDonor("0542", cards)!!.without28bPart(RfCardSubband.UpperPort.LOWER)
        assertEquals("0543", subband.donor)
        val cache = RfCardGenerator.DonorCache()
        val have = cards.values.flatMapTo(hashSetOf()) { receiversOf(readCard(it).raw) }
        for (withPack in listOf(false, true)) {
            val more = if (withPack) pack.cards().toSortedMap().toList() else emptyList()
            fun build(on: Boolean) = RfCardGenerator.generate(base, donors, null, true, true, true, cache, true,
                fiveGOnly = more, experimentalLtePairs = on)
            val baseline = build(false)
            val trial = if (withPack) choice.merged!!.result else build(true)
            val a = baseline.raw!!
            val b = trial.raw!!
            val extras = trial.summary!!.experimentalPairs
            println("pack=$withPack LTE ${rrcRecords(a).size} -> ${rrcRecords(b).size} EN-DC ${RfCardEndc.endcCount(b)} NR ${RfCardNrca.nrcaCount(b)}")
            println("base ${sha256Hex(baseline.efsRes!!)} lab ${sha256Hex(trial.efsRes!!)} extras $extras")
            val before = RfCardInspect.contents(baseline.efsRes)
            val after = RfCardInspect.contents(trial.efsRes)
            assertEquals(before.endc.map { it.name to it.variants }, after.endc.map { it.name to it.variants })
            assertEquals(before.nrca.map { it.name to it.variants }, after.nrca.map { it.name to it.variants })
            assertEquals(before.counts.copy(lte = before.counts.lte + extras.size), after.counts)
            println("UI ${before.counts} -> ${after.counts}, filtered NR ${RfCardNrca.recordNames(b).filter { '_' in it }}")
            assertEquals(12, extras.size)
            assertEquals(listOf(69, 8), extras["B38A[3]+B3A[2];A[1]"])
            assertEquals(listOf(23, 14), extras["B38A[2]+B3A[3];A[1]"])
            assertEquals(emptyMap<String, List<Int>>(), baseline.summary!!.experimentalPairs)
            assertEquals(rrcRecords(a), rrcRecords(b).take(rrcRecords(a).size))
            assertEquals(extras.keys, rrcRecords(b).drop(rrcRecords(a).size).map { lteExpression(it.bytes) }.toSet())
            assertEquals(lteResources(a), lteResources(b))
            val old = RfCardEndc.Card(a)
            val now = RfCardEndc.Card(b)
            for ((field, rows) in old.rows) {
                fun expanded(card: RfCardEndc.Card) = card.rows.getValue(field).map { row ->
                    row.dropLast(1).map { node -> card.mappings[node].let { (d, v) -> card.descriptors[d] to v } } to row.last()
                }
                if (field != 38) assertEquals(expanded(old), expanded(now)) else {
                    val originalRows = expanded(old)
                    assertEquals(rows.size + extras.size, now.rows.getValue(field).size)
                    assertEquals(originalRows, expanded(now).filter { it in originalRows })
                }
            }
            assertNoFailedEndc(trial)
            assertNoFailedNrca(trial)
            assertNull(nrcaProblem(original.raw, b))
            assertEquals(emptyList<String>(), receiverClashes(original.raw, b, cmn, have))
            val replay = RouteReplay.probe(b)
            assertTrue(replay.filter { it.missed.isNotEmpty() }.take(4).toString(), replay.none { it.missed.isNotEmpty() })
            val index = routeIndex(b)
            for (record in rrcRecords(b).drop(rrcRecords(a).size)) {
                val signature = components(record.bytes).map(::componentSignature).sorted()
                val n = index.index.getValue(38 to signature).single()
                val actual = index.rows.getValue(38)[n].dropLast(1).map { index.mappings[it].second }
                assertEquals(extras.getValue(lteExpression(record.bytes)), actual)
                assertTrue(actual.all { it < lteResources(original.raw).size })
            }
            val split = RfCardSubband.resEfs(trial.efsRes, subband.donorResRaw, subband.cmn)
            val splitRaw = RfCardZlib.decompress(split, 5)
            assertEquals(after.counts, RfCardInspect.contents(split).counts)
            assertEquals(rrcRecords(b), rrcRecords(splitRaw))
            assertEquals(routeFields(b), routeFields(splitRaw))
            assertEquals(emptyList<String>(), receiverClashes(original.raw, splitRaw, subband.cmn.raw, have))
        }
    }

    @Test
    fun onePlus13NoJointWitness() {
        val set = cards("0542")
        val descriptors = lowBandPair(set.getValue("0850"))
        for (name in listOf("0542", "0850")) {
            val base = readCard(set.getValue(name))
            assertNull(LtePairPlanner(base.raw, cardCmn(base)).pick(descriptors))
        }
    }

    private fun lowBandPair(mbn: ByteArray): List<ByteKey> {
        val c = RfCardEndc.Card(readCard(mbn).raw)
        return c.rows.getValue(38).map { row -> row.dropLast(1).map { c.descriptors[c.mappings[it].first] } }
            .first { ds -> ds.map(::descriptorBand) == listOf(20, 28) &&
                ds.all { RfDescriptor.rxLayers(it.bytes) == 2 && RfDescriptor.dlClass(it.bytes) == 1 } &&
                RfDescriptor.hasUl(ds.first().bytes) && !RfDescriptor.hasUl(ds.last().bytes) }
    }

    @Test
    fun onePlus15SharedSecondaryRequiresBothLteResources() {
        val set = cards("0305")
        for ((name, ids) in mapOf("0310" to listOf(41, 42), "0427" to listOf(110, 111))) {
            val mbn = set.getValue(name)
            val base = readCard(mbn)
            assertEquals(ids, LtePairPlanner(base.raw, cardCmn(base)).pick(lowBandPair(mbn)))
        }
    }

    @Test
    fun onePlus15MixedSwitchIsNotAssumedSafe() {
        val cards = cards("0305")
        val base = readCard(cards.getValue("0305"))
        val cmn = cardCmn(base)
        val paths = RfCardEndc.cmnPaths(cmn, includeDevice49 = true, fullSettings = true)
        assertEquals(ByteKey(ByteArray(8)), paths.getValue(306).switchPayloads[52 to 19])
        assertEquals(ByteKey(byteArrayOf(2) + ByteArray(7)), paths.getValue(228).switchPayloads[52 to 19])
        assertEquals(2, paths.getValue(228).receive)
        assertEquals(1, paths.getValue(306).receive)
        assertEquals(0, paths.getValue(306).switches[52 to 19])
        val donor = routeIndex(readCard(cards.getValue("0310")).raw)
        val pair = donor.rows.getValue(38).map { r -> r.dropLast(1).map { donor.descriptors[donor.mappings[it].first] } }
            .first { ds -> ds.map(::descriptorBand) == listOf(3, 38) && ds.all { RfDescriptor.rxLayers(it.bytes) == 4 && RfDescriptor.dlClass(it.bytes) == 1 } }
        val planner = LtePairPlanner(base.raw, cmn)
        assertNull(planner.pick(pair))
    }
}
