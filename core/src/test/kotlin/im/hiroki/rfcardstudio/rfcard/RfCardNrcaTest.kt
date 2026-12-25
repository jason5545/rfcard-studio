package im.hiroki.rfcardstudio.rfcard

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * The NR-CA (SA) step against the OnePlus 13's firmware: base card 0542, the twelve LTE targets with UL CA and lowered
 * MIMO, EN-DC, then NR-CA of the Taiwan NR bands, with donor 0850 and with the nine donors merged. The expected bytes
 * and numbers are res_twca_routes.py --endc --nrca's output (res_nrca.py, 2026-12-17) in the fixture folder, never
 * this port's. Fixtures as in [RfCardMbnTest].
 */
class RfCardNrcaTest {

    private fun fixtures(): Path {
        val configured = (System.getProperty("RFCARD_FIXTURES") ?: System.getenv("RFCARD_FIXTURES")).orEmpty().trim()
        assumeTrue("RFCARD_FIXTURES is not set; the rfcard fixture tests skip", configured.isNotEmpty())
        return Paths.get(configured)
    }

    private fun fixture(path: String): ByteArray = Files.readAllBytes(fixtures().resolve(path))

    private val all = RfCardGenerator.ORIGINAL_TARGETS + RfCardGenerator.B28_TARGETS
    private val mergeOrder = listOf("0850", "0851", "0852", "0552", "0550", "0551", "0682", "0680", "0681")

    private fun base() = fixture("mbn/rf_config_0542_0_0.mbn")

    private fun build(donors: List<String>, nrca: Boolean = true) = referenceBuild { sort ->
        RfCardGenerator.generate(
            base(), donors.map { it to fixture("mbn-all/rf_config_${it}_0_0.mbn") }, all, ulCa = true, lowerMimo = true, endc = true, nrca = nrca,
            sortVariants = sort,
        )
    }.also {
        assertNoFailedEndc(it)
        assertNoFailedNrca(it)
    }

    private fun assertMatchesPython(result: RfCardGenerator.Result, efsFile: String, summaryFile: String) {
        assertTrue("rejected: ${result.rejections}", result.accepted)
        assertArrayEquals("EFS res differs from res_twca_routes.py --endc --nrca", fixture(efsFile), result.efsRes!!)
        val expected = JSONObject(String(fixture(summaryFile), Charsets.UTF_8))
        assertEquals(expected.getString("efs_sha256"), sha256Hex(result.efsRes!!))
        val e = expected.getJSONObject("nrca")
        val nrca = result.summary!!.nrca!!
        assertEquals(e.getInt("nrca_before"), nrca.nrcaBefore)
        assertEquals(e.getInt("nrca_added"), nrca.nrcaAdded)
        assertEquals(e.getInt("nrca_after"), nrca.nrcaAfter)
        assertEquals(e.getInt("nr_band_groups_after"), nrca.bandGroupsAfter)
        assertEquals(e.getInt("nrca_properties_after"), nrca.propertiesAfter)
        assertEquals(e.getInt("nr_resources_after"), nrca.nrResourcesAfter)
        assertEquals(e.getInt("nr_contiguous_lists_after"), nrca.contiguousListsAfter)
        assertEquals(e.getInt("descriptors_after_nrca"), nrca.descriptorsAfter)
        assertEquals(e.getInt("mappings_after_nrca"), nrca.mappingsAfter)
        val rows = e.getJSONObject("nrca_route_rows_appended")
        assertEquals(rows.keys().asSequence().associate { it.toInt() to rows.getInt(it) }, nrca.routeRowsAppended)
        val targets = e.getJSONObject("targets")
        assertEquals(targets.keys().asSequence().toSet(), nrca.targets.keys)
        for (target in nrca.targets.keys) {
            val want = targets.getJSONArray(target)
            val got = nrca.targets.getValue(target)
            assertEquals(target, want.length(), got.size)
            for (i in got.indices) {
                val w = want.getJSONObject(i)
                assertEquals("$target $i", w.getInt("donor_record_index"), got[i].donorRecordIndex)
                assertEquals("$target $i", w.getString("rrc_expression"), got[i].rrcExpression)
                val wr = w.getJSONArray("rows")
                assertEquals("$target $i", wr.length(), got[i].rows.size)
                for (j in got[i].rows.indices) {
                    val x = wr.getJSONObject(j)
                    val g = got[i].rows[j]
                    assertEquals("$target $i $j", x.getInt("pcell_band"), g.pcellBand)
                    assertEquals("$target $i $j", x.getInt("donor_row"), g.donorRow)
                    assertEquals("$target $i $j", x.getInt("final_row"), g.finalRow)
                    assertEquals("$target $i $j", x.getString("route_status"), g.routeStatus)
                }
            }
        }
        val dropped = e.getJSONArray("dropped_records")
        assertEquals(dropped.length(), nrca.dropped.size)
        for (i in 0 until dropped.length()) {
            val w = dropped.getJSONObject(i)
            assertEquals(w.getString("expression"), nrca.dropped[i].expression)
            assertEquals(w.getString("reason"), nrca.dropped[i].reason)
        }
    }

    @Test
    fun nrcaIsOnInTheView() {
        assertTrue(RfCardGenerator.DEFAULT_NRCA)
    }

    @Test
    fun donor0850MatchesPython() = assertMatchesPython(build(listOf("0850")), "expected/0542_0_res_nrca_0850.dat", "expected/summary_nrca_0850.json")

    @Test
    fun allDonorsTogetherMatchPython() =
        assertMatchesPython(build(mergeOrder), "expected/0542_0_res_nrca_merged.dat", "expected/summary_nrca_merged.json")

    @Test
    fun offLeavesTheEndcBuildAsItWas() {
        // Without NR-CA the build is the EN-DC one the EN-DC tests hold (RfCardEndcTest.allDonorsTogetherMatchPython).
        assertArrayEquals(fixture("expected/0542_0_res_merged.dat"), build(mergeOrder, nrca = false).efsRes!!)
    }

    @Test
    fun twoN78CarriersComeWithTheOtherBands() {
        // Stock 0542 has n78C and n78A + n78A alone and n78C with n1, n5, n8, n28; the merged build adds them next to n3
        // and the second n78 carrier next to the other bands.
        val nrca = RfCardInspect.contents(build(mergeOrder).efsRes!!).nrca.map { it.name }.toSet()
        for (name in listOf("n78C-n3A", "n78A-n78A-n1A", "n78A-n78A-n3A", "n78A-n78A-n28A", "n78C-n1A", "n78A-n78A")) {
            assertTrue("$name in ${nrca.sorted()}", name in nrca)
        }
    }

    @Test
    fun everyRowKeepsTheReceiverRulesAndEveryRecordFindsItsRow() {
        val baseRaw = readCard(base()).raw
        for (donors in listOf(listOf("0850"), mergeOrder)) {
            val raw = build(donors).raw!!
            assertEquals(emptyList<String>(), receiverClashes(baseRaw, raw, cardCmn(readCard(base()))))
            assertNull(nrcaProblem(baseRaw, raw))
        }
    }

    @Test
    fun bothPrimaryDirectionsStayReachableAfterMerging0542() {
        val root = fixtures()
        val cards = Files.list(root.resolve("mbn-all")).use { files ->
            files.filter { RfCardPhone.cardOf(it.fileName.toString()) != null }.toList()
                .associate { RfCardPhone.cardOf(it.fileName.toString())!! to Files.readAllBytes(it) }
        }
        val mbn = cards.getValue("0542")
        val pack = FiveGPack.parse(java.io.File("../app/src/main/assets/${FiveGPack.ASSET}").readText()).cards()
        val choice = RfCardDonor.choose("0542", mbn, cards, null, scan = Files.readAllBytes(root.resolve("rffe_scan.dat")),
            ulCa = true, lowerMimo = true, endc = true, nrca = true, fiveGOnly = pack)
        val built = choice.merged!!.result
        assertNoFailedNrca(built)
        val raw = built.raw!!
        // 還原 1.4.14 的列序，LTE／EN-DC 有細排，NR-CA 只按頻段排。
        val donors = choice.ranked.filter { it.result.accepted }.map { it.card to cards.getValue(it.card) }
        val coarse = RfCardGenerator.generate(mbn, donors, null, true, true, true, nrca = true,
            fiveGOnly = pack.toSortedMap().toList(), sortVariants = false).raw!!
        val sorted = RfCardGenerator.generate(mbn, donors, null, true, true, true, nrca = true,
            fiveGOnly = pack.toSortedMap().toList(), preserveSinglePairs = false).raw!!
        assertOnlyRouteOrderChanged(coarse, sorted)
        assertOnlySinglePairsAdded(sorted, raw)
        val release = restoreRouteOrder(coarse, sorted, RfCardEndc.NRCA_FIELDS)
        assertEquals("852fb88b84bb455c79361685ce5483852b3eedd34c0c33555973ab844ad544a3", sha256Hex(RfCardSubband.efsOf(release)))
        assertEquals(302, RouteReplay.nrMisses(RfCardEndc.Card(release)).size)
        val card = RfCardEndc.Card(raw)
        val missed = RouteReplay.nrMisses(card)
        val pair = missed.filter { (field, i) ->
            card.components(card.rows.getValue(field)[i]).map { it.band }.toSet() == setOf(1, 78)
        }
        println("NR-CA unreachable rows: ${missed.size}, n1+n78: ${pair.size}")
        assertTrue("n1+n78: $pair", pair.isEmpty())
        assertTrue(missed.take(8).toString(), missed.isEmpty())
        val original = readCard(mbn)
        assertNull(nrcaProblem(original.raw, raw))
        assertEquals(emptyList<String>(), receiverClashes(original.raw, raw, cardCmn(original)))
        val rows = card.rows.getValue(70)
        val rrc = RfCardEndc.Rrc(field(protobufFields(raw), 7).valueBytes, RfCardEndc.NRCA_RRC)
        checkSinglePairs(card, rrc)
        val prior = RfCardEndc.Card(sorted)
        assertEquals(prior.r61, card.r61)
        assertEquals(prior.rows.getValue(68).size + 3, card.rows.getValue(68).size)
        for (bands in listOf(listOf(78, 1), listOf(1, 78))) {
            // 原廠第 13、15 筆只有一路上行，第 11 筆可用任一頻段當主載波。
            for (record in listOf(if (bands.first() == 78) 15 else 13, 11)) {
                val groups = rrc.record(record).first
                val primary = groups.indexOfFirst { RfCardEndc.bgGet(it, "band") == bands.first() }
                val index = RfCardNrca.foundRow(rows, card.descriptors, card.mappings, groups, primary)!!
                val cs = card.components(rows[index])
                assertEquals(bands, cs.map { it.band })
                assertEquals(if (record == 11) 1 else 0, RfDescriptor.ulClass(cs.last().descriptor.bytes))
                assertEquals(record == 11, resourceShape(cs.last().resources.single()).second > 0)
            }
        }
    }

    private fun checkSinglePairs(card: RfCardEndc.Card, groups: RfCardEndc.Rrc) {
        // 同一組 n1 路徑上有兩種描述子。只用 foundRow 檢查會漏掉第二種。
        val singleRows = card.rows.getValue(68)
        val dual = groups.refs.indices.map { groups.record(it).first }.filter { gs ->
            gs.size == 1 && RfCardEndc.bgGet(gs.single(), "dl_bw_class") == 1 &&
                RfCardEndc.bgGet(gs.single(), "ul_bw_class") == 1 && RfCardEndc.bgGet(gs.single(), "ul_ant") == 2
        }
        assertEquals(setOf(1, 3, 40, 41), dual.map { RfCardEndc.bgGet(it.single(), "band") }.toSet())
        for (gs in dual) {
            val matching = singleRows.filter { row ->
                RfCardNrca.rowServes(gs, 0, card.components(row).map { it.descriptor })
            }
            val tags = matching.map { row -> card.components(row).single().descriptor.bytes[3].toInt() to row.last() }
            assertEquals(RfCardEndc.recordExpression(gs), listOf(9 to 16383, 10 to 8191), tags)
            for (row in matching) assertEquals(2, resourceShape(card.components(row).single().resources.single()).second)
        }
    }

    @Test
    fun n1KeepsTheSecondDonorRouteOnlyWhenPresent() {
        val stock = readCard(base())
        val src = FiveGPack.parse(java.io.File("../app/src/main/assets/${FiveGPack.ASSET}").readText()).cards().getValue("1306")
        val source = RfCardEndc.Card(src)
        fun merge(donor: ByteArray) = RfCardNrca.add(stock.raw, stock.raw, donor, cardCmn(stock), nrBands = listOf(1))
        val (raw, report) = merge(src)
        val after = RfCardEndc.Card(raw)
        val routes = report.targets.getValue("n1A").single().rows
        assertEquals(listOf(0, 1), routes.map { it.donorRow })
        assertEquals(listOf("existing", "added"), routes.map { it.routeStatus })
        assertEquals(mapOf(68 to 1), report.routeRowsAppended)
        for (route in routes) {
            val row = after.rows.getValue(68)[route.finalRow]
            val from = source.rows.getValue(68)[route.donorRow]
            val c = after.components(row).single()
            assertEquals(source.components(from).single().descriptor, c.descriptor)
            assertEquals(from.last(), row.last())
            assertEquals(listOf(16, 19, 22, 24, 29, 31), resourcePaths(c.resources.single()))
        }
        // 反例只移除來源的第二列，不能只憑 ul_ant 造一列，原能加入的 RRC 紀錄也不能消失。
        val rows = field(protobufFields(source.field5), 68).valueBytes
        val shorter = rows.copyOfRange(0, 4) + rows.copyOfRange(8, rows.size)
        val (single, noPair) = merge(replaceFields(src, mapOf(5 to replaceFields(source.field5, mapOf(68 to shorter)))))
        assertEquals(emptyMap<Int, Int>(), noPair.routeRowsAppended)
        assertArrayEquals(field(protobufFields(raw), 7).valueBytes, field(protobufFields(single), 7).valueBytes)
    }

    @Test
    fun everyStockRecordIsServedAtItsSearchKey() {
        // The model the step builds on (res_nrca.py): on every card of the OnePlus 13, every NR-CA record with a DL in
        // every band group finds, for each band group with UL as PCell, a row that serves it where the search looks.
        val folder = fixtures().resolve("mbn-all")
        val names = Files.list(folder).use { stream -> stream.map { it.fileName.toString() }.toList() }.sorted()
        var records = 0
        for (name in names) {
            val raw = runCatching { readCard(Files.readAllBytes(folder.resolve(name))).raw }.getOrNull() ?: continue
            if (!RfCardNrca.hasNrca(raw)) continue
            val card = RfCardEndc.Card(raw)
            assertEquals(name, emptyList<Pair<Int, Int>>(), RouteReplay.nrMisses(card))
            val rrc = RfCardEndc.Rrc(field(protobufFields(raw), 7).valueBytes, RfCardEndc.NRCA_RRC)
            for (k in rrc.refs.indices) {
                val bgs = rrc.record(k).first
                if (bgs.any { RfCardEndc.bgGet(it, "dl_bw_class") == 0 }) continue
                val table = card.rows[mapOf(1 to 68, 2 to 70, 3 to 72, 4 to 74, 5 to 76).getValue(bgs.size)] ?: emptyList()
                for (pcell in bgs.indices) {
                    if (RfCardEndc.bgGet(bgs[pcell], "ul_bw_class") == 0) continue
                    assertTrue("$name ${RfCardEndc.recordExpression(bgs)}", RfCardNrca.foundRow(table, card.descriptors, card.mappings, bgs, pcell) != null)
                }
                records++
            }
        }
        assertTrue(records > 40_000)
    }

    @Test
    fun aSameBandPairOnOnePllButOtherReceiversIsRefused() {
        // n78 4RX on devices 8–11 / PLL 2 next to a 2RX on devices 8/9 / PLL 2: neither the same receivers nor apart.
        val full = listOf(0x87, 0x55) + List(16) { 255 }
        val half = listOf(0xF7, 0xF5) + List(16) { 255 }
        val other = listOf(0x65, 0x44) + List(16) { 255 }
        assertEquals("same", RfCardEndc.receiverRelation(full, full))
        assertEquals("apart", RfCardEndc.receiverRelation(full, other))
        assertNull(RfCardEndc.receiverRelation(full, half))
        assertFalse(RfCardEndc.receiverRelation(half, other) == null)
    }
}
