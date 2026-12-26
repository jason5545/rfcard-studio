package im.hiroki.rfcardstudio.rfcard

import im.hiroki.rfcardstudio.rfcard.RouteReplay.Carrier
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RouteReplayTest {
    private val cases = listOf("B1 B7", "B1 B3", "B3 B7", "B1 B3 B41", "B3 B41",
        "B28 B38", "B7 B28 n78", "B3 B41 n78", "B41 n78")

    // Hypotheses from the 43405 cells. The crash masks give neither PCell nor multiplicity.
    // Bandwidth in 100 kHz. Leave the NR width unspecified and try one n78 group.
    private val n78 = Carrier("n78", 1, 0)
    private val b3 = Carrier("B3", 1, 200)
    private val b28 = Carrier("B28", 1, 100)
    private val b41 = Carrier("B41", 1, 200)
    private val b41c = Carrier("B41", 3, 400)
    private val requests = listOf(
        listOf(b28, Carrier("B38", 1, 200)),
        listOf(Carrier("B7", 1, 150), b28, n78),
        listOf(b3, b41, n78), listOf(b3, b41c, n78),
        listOf(b41, b3, n78), listOf(b41c, b3, n78),
        listOf(b41, n78), listOf(b41c, n78),
    )

    private fun candidates(rows: List<RouteReplay.Probe>, request: List<Carrier>) =
        rows.filter { it.records.isNotEmpty() && it.fits(request) }

    @Test
    fun aLowerBoundMustReachEachMemberOfARun() {
        fun misses(vararg layers: Int) = RouteReplay.misses(layers.map { listOf(28, 38, 2, it) })
        assertEquals(setOf(0, 1), misses(4, 2))
        assertEquals(emptySet<Int>(), misses(2, 2, 4))
        assertEquals(setOf(2), misses(2, 4, 2))
    }

    private fun report(label: String, raw: ByteArray): List<RouteReplay.Probe> {
        val probes = RouteReplay.probe(raw)
        fun counts(rows: List<RouteReplay.Probe>) = RouteReplay.Depth.entries.joinToString(" ") { depth ->
            "$depth=${rows.count { depth in it.missed }}"
        }
        println("$label: ${probes.size} rows, misses ${counts(probes)}")
        for (case in cases) {
            val bands = case.split(" ").toSet()
            val rows = probes.filter { it.bands == bands }
            val matched = rows.filter { it.records.isNotEmpty() }
            val lost = matched.filter { RouteReplay.Depth.WIDTHS in it.missed }
            println("$case: ${rows.size} rows, ${matched.size} matched to RRC, misses ${counts(matched)} " +
                lost.joinToString { "${it.field}/${it.index} RRC${it.records}" })
        }
        for (request in requests) {
            val name = request.joinToString("+") { it.band + ('@' + it.dlClass) }
            val rows = candidates(probes, request)
            println("$name: ${rows.size} RRC candidates, misses ${counts(rows)}")
        }
        // The high mask word is not a decoded NR band. Include every NR group seen with
        // each of the reported LTE sets, including rows with two NR components.
        val wanted = setOf(setOf("B3", "B41"), setOf("B7", "B28"), setOf("B41"))
        val variants = probes.filter { row ->
            row.field in RfCardEndc.ENDC_FIELDS && row.bands.filter { it.startsWith("B") }.toSet() in wanted
        }.groupBy { row -> row.components.joinToString("+") { it.band + ('@' + it.dlClass) } }
        for ((name, rows) in variants.toSortedMap()) {
            val matched = rows.filter { it.records.isNotEmpty() }
            val unmatched = rows.filter { it.records.isEmpty() }.map { "${it.field}/${it.index}" }
            println("variant $name: ${matched.size} matched, misses ${counts(matched)}, unmatched $unmatched")
        }
        return probes
    }

    @Test
    fun replayCapturedRes() {
        val paths = System.getenv("RFCARD_REPLAY_RES").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() }
        assumeTrue(paths.isNotEmpty())
        for (path in paths) {
            val file = File(path)
            val dat = if (file.extension == "zip") ZipFile(file).use { zip ->
                val entry = zip.entries().asSequence().single { it.name.endsWith("_res.dat") }
                zip.getInputStream(entry).use { it.readBytes() }
            } else file.readBytes()
            report("${file.name} ${sha256Hex(dat)}", RfCardZlib.decompress(dat, 5))
        }
    }

    private fun cards(root: File): Map<String, ByteArray> {
        val files = root.walkTopDown().filter { it.isFile && RfCardPhone.cardOf(it.name) != null }
            .associate { it.path to it.readBytes() }
        return RfCardPhone.pick(files).mapValues { files.getValue(it.value) }.also { require(it.isNotEmpty()) }
    }

    @Test
    fun stockControls() {
        val paths = System.getenv("RFCARD_LAYOUT").orEmpty().split(',').filter { it.isNotBlank() }
        assumeTrue(paths.isNotEmpty())
        for (path in paths) {
            val stock = cards(File(path))
            var total = 0
            var nrRows = 0
            var nrInversions = 0
            var checkedNrRows = 0
            var threeBitMisses = 0
            var twoBitMisses = 0
            for ((id, mbn) in stock) {
                val raw = readCard(mbn).raw
                val (n, inversions) = RouteReplay.nrControl(raw)
                nrRows += n
                nrInversions += inversions
                val card = RfCardEndc.Card(raw)
                if (card.descriptors.firstOrNull()?.bytes?.size == 12) checkedNrRows += n
                threeBitMisses += RouteReplay.nrMisses(card, includeBit2 = true).size
                val nrMisses = RouteReplay.nrMisses(card)
                twoBitMisses += nrMisses.size
                assertTrue("$id NR-CA: ${nrMisses.take(3)}", nrMisses.isEmpty())
                val rows = RouteReplay.probe(raw, matchRecords = false)
                val missed = rows.filter { it.missed.isNotEmpty() }
                assertTrue("$id: ${missed.take(3)}", missed.isEmpty())
                total += rows.size
            }
            println("${File(path).name}: ${stock.size} stock cards, $total rows, NR control $nrInversions inversions / $nrRows rows, " +
                "$checkedNrRows 12-byte NR-CA rows, lookup misses (3 bits / 2 bits): $threeBitMisses / $twoBitMisses")
        }
    }

    @Test
    fun compareBuilds() {
        val root = System.getenv("RFCARD_REPLAY").orEmpty()
        assumeTrue(root.isNotBlank())
        val cards = cards(File(root))
        val id = System.getenv("RFCARD_REPLAY_BASE") ?: "0305"
        val base = cards.getValue(id)
        val original = readCard(base)
        val pack = FiveGPack.parse(File("../app/src/main/assets/myron-5g.txt").readText())
        val extra = if (pack.fits(cards.keys, original.raw)) pack.cards() else emptyMap()
        val choice = RfCardDonor.choose(id, base, cards, null, ulCa = true, lowerMimo = true,
            endc = true, nrca = true, fiveGOnly = extra)
        val donors = choice.ranked.filter { it.result.accepted }.map { it.card to cards.getValue(it.card) }
        val previous = RfCardGenerator.generate(base, donors, null, true, true, true, nrca = true,
            fiveGOnly = extra.toSortedMap().toList(), sortVariants = false)
        val sorted = RfCardGenerator.generate(base, donors, null, true, true, true, nrca = true,
            fiveGOnly = extra.toSortedMap().toList(), preserveSinglePairs = false)
        val current = choice.merged!!.result
        for (result in listOf(previous, sorted, current)) {
            assertNoFailedEndc(result)
            assertNoFailedNrca(result)
        }
        assertOnlyRouteOrderChanged(previous.raw!!, sorted.raw!!)
        assertOnlySinglePairsAdded(sorted.raw, current.raw!!)
        val oldNr = RouteReplay.nrMisses(RfCardEndc.Card(previous.raw))
        val newNr = RouteReplay.nrMisses(RfCardEndc.Card(current.raw))
        println("NR-CA rows missed (12-byte layout): ${oldNr.size} -> ${newNr.size}")
        assertTrue(newNr.take(8).toString(), newNr.isEmpty())
        assertNull(nrcaProblem(original.raw, current.raw))
        val oldHash = sha256Hex(previous.efsRes!!)
        val newHash = sha256Hex(current.efsRes!!)
        val old = report("$id $oldHash", previous.raw)
        val new = report("$id $newHash", current.raw)
        assertTrue(new.none { it.missed.isNotEmpty() })
        val receivers = cards.values.flatMapTo(hashSetOf()) { receiversOf(readCard(it).raw) }
        assertEquals(emptyList<String>(), receiverClashes(original.raw, current.raw, cardCmn(original), receivers))
        val summary = current.summary!!
        println("LTE ${summary.lteAfter}, EN-DC ${summary.endc?.endcAfter}, NR-CA ${summary.nrca?.nrcaAfter}")
        if (oldHash == "7fcc9b515953f6fd87a2e26dc59df7035507c50072c73b12d39ad11019ed0287") {
            val release = restoreRouteOrder(previous.raw, sorted.raw, RfCardEndc.NRCA_FIELDS)
            assertEquals("7f1ad11f0e45027a37a9a012f90c0870814bf3cfa99731de1226ebc016f40675", sha256Hex(RfCardSubband.efsOf(release)))
            // Keep counterexamples too. In particular 41C+n78 already works in this file.
            fun counts(rows: List<RouteReplay.Probe>) = requests.map { request ->
                val matches = candidates(rows, request)
                matches.size to matches.count { RouteReplay.Depth.WIDTHS in it.missed }
            }
            val expected = listOf(2 to 2, 1 to 1, 2 to 0, 3 to 3, 2 to 0, 3 to 3, 1 to 1, 1 to 0)
            assertEquals(expected, counts(old))
            val paired = candidates(old, listOf(b3, b41c, n78)) + candidates(old, listOf(b41c, b3, n78))
            assertEquals(4, paired.count { RouteReplay.Depth.WITHIN_BANDS in it.missed })
            assertEquals(expected.map { it.first to 0 }, counts(new))
        }
    }
}
