package im.hiroki.rfcardstudio.rfcard

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LtePairPlannerTest {
    @Test
    fun cmnPreservesHighPathBytesAndRejectsMixedPll() {
        val seed = listOf(0x87, 0x55) + List(14) { 255 } + listOf(80, 30)
        val two = LteCmnPaths.assemble(seed, listOf(483, 484), listOf(497))
        assertEquals(listOf(0xf7, 0xf5), two.take(2))
        assertEquals(listOf(483, 484, 497), resourcePaths(two))
        assertEquals(listOf(80, 30), two.takeLast(2))
        assertTrue(runCatching {
            LteCmnPaths.assemble(listOf(0x53) + seed.drop(1), listOf(483, 484, 485, 486), emptyList())
        }.isFailure)
    }

    @Test
    fun cmnSynthesisMatchesPythonAndPreservesExistingRoutes() {
        val id = System.getenv("RFCARD_REPLAY_BASE").orEmpty()
        assumeTrue(id == "0542" || id == "0305")
        val set = cards(id)
        val base = set.getValue(id)
        val stock = readCard(base)
        val pack = if (id == "0542") FiveGPack.parse(File("../app/src/main/assets/myron-5g.txt").readText()).cards()
            else emptyMap()
        val choice = RfCardDonor.choose(id, base, set, null, ulCa = true, lowerMimo = true, endc = true,
            nrca = true, fiveGOnly = pack, experimentalLtePairs = true, experimentalCmn = true)
        assertTrue(choice.ranked.all { it.result.summary?.cmnPairs.isNullOrEmpty() })
        val donors = choice.ranked.filter { it.result.accepted }.map { it.card to set.getValue(it.card) }
        val cache = RfCardGenerator.DonorCache()
        fun build(on: Boolean, sorted: Boolean) = RfCardGenerator.generate(
            base, donors, null, true, true, true, cache, true, fiveGOnly = pack.toSortedMap().toList(),
            sortVariants = sorted, experimentalLtePairs = true, experimentalCmn = on)
        val previous = build(false, true)
        val now = requireNotNull(choice.merged).result
        val legacy = build(true, false)
        val sha = if (id == "0542") "6a0360fc5e3f5f0d245258c6118a24ce8e8ddf097ffd77b919434014c1ed8bdd"
            else "f36ecb5840819736bb1ac7c786bd090184dc45c624d3575ee01dced001cf1a41"
        val new = now.summary!!.cmnPairs
        val raw = now.raw!!
        val before = previous.raw!!
        val old = RfCardEndc.Card(before)
        val card = RfCardEndc.Card(raw)
        println("CMN $id LTE ${rrcRecords(before).size} -> ${rrcRecords(raw).size} 5.31 ${old.r31.size} -> ${card.r31.size} $new")
        assertEquals(sha, sha256Hex(legacy.raw!!))
        assertEquals(if (id == "0542") 6 else 12, new.size)
        assertEquals(if (id == "0542") 6 else 2, card.r31.size - old.r31.size)
        assertTrue(previous.summary!!.cmnPairs.isEmpty())
        assertEquals(previous.summary.experimentalPairs, now.summary.experimentalPairs)
        assertEquals(old.r31, card.r31.take(old.r31.size))
        assertEquals(old.mappings, card.mappings.take(old.mappings.size))
        assertEquals(old.descriptors, card.descriptors.take(old.descriptors.size))
        assertEquals(old.rows - 38, card.rows - 38)
        assertEquals(old.rows[38], card.rows.getValue(38).filter { it in old.rows.getValue(38) })
        assertEquals(rrcRecords(before), rrcRecords(raw).dropLast(new.size))
        assertEquals(new.keys.toList(), rrcRecords(raw).takeLast(new.size).map { lteExpression(it.bytes) })
        assertEquals(rrcRecords(raw).size, now.summary.lteAfter)
        assertEquals(now.summary.lteAdded, now.summary.addedByDonor.values.sum())
        assertEquals(RfCardEndc.endcCount(before), RfCardEndc.endcCount(raw))
        assertEquals(RfCardNrca.nrcaCount(before), RfCardNrca.nrcaCount(raw))
        assertTrue(RouteReplay.probe(raw, matchRecords = false).all { it.missed.isEmpty() })
        assertTrue(RouteReplay.nrMisses(card).isEmpty())
        assertTrue(now.summary.targets.values.flatten().all {
            card.rows.getValue(it.donorField)[it.finalRow].dropLast(1) == it.finalRouteIds
        })
        assertTrue("B38A[3]+B3A[3];A[1]" !in new)
        val have = set.values.flatMapTo(hashSetOf()) { receiversOf(readCard(it).raw) }
        assertEquals(emptyList<String>(), receiverClashes(stock.raw, raw, cardCmn(stock), have))
        if (id == "0542") {
            val noPack = RfCardGenerator.generate(base, donors, null, true, true, true, cache, true,
                sortVariants = false, experimentalLtePairs = true, experimentalCmn = true)
            assertEquals("9abd2d35376469bdc0e6bc62b3412b9b43322335683fde51ce5b094a9c709175", sha256Hex(noPack.raw!!))
            assertEquals(new.keys, noPack.summary!!.cmnPairs.keys)
            assertEquals(listOf(192, 70), new["B48A[3]+B4A[2];A[1]"])
            assertEquals(listOf(193, 70), new["B66A[2];A[1]+B48A[3]"])
            assertTrue(new.keys.none { it.contains("B41") && it.contains("B39") })
            val sub = RfCardSubband.pickDonor(id, set)!!.without28bPart(RfCardSubband.UpperPort.LOWER)
            val split = RfCardZlib.decompress(RfCardSubband.resEfs(now.efsRes!!, sub.donorResRaw, sub.cmn), 5)
            assertEquals(rrcRecords(raw), rrcRecords(split))
            assertEquals(card.rows, RfCardEndc.Card(split).rows)
            assertEquals(emptyList<String>(), receiverClashes(stock.raw, split, sub.cmn.raw, have))
        }
    }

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
