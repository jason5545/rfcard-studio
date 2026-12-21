package im.hiroki.rfcardstudio.rfcard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteOrderTest {
    private fun descriptor(band: Int, layers: Int, dl: Int = 1, ul: Int = 0, nr: Boolean = false, width: Int = 200) =
        ByteKey(ByteArray(12).apply {
            this[0] = (band * 4).toByte()
            this[1] = (band shr 6).toByte()
            this[2] = ((layers shl 3) or if (nr) 7 else 2).toByte()
            this[8] = width.toByte()
            this[9] = (width shr 8).toByte()
            this[10] = ul.toByte()
            this[11] = dl.toByte()
        })

    private fun checkOrder(ds: List<ByteKey>, rows: List<List<Int>>, endc: Boolean) {
        val mappings = ds.indices.map { it to 0 }
        val order = RouteOrder.forTable(rows.take(1), ds, mappings, endc, true)
        val keys = rows.map { order.key(it, ds, mappings) }
        assertTrue(RfCardEndc.inOrder(keys))
        keys.forEachIndexed { i, key -> assertEquals(i, lowerBound(keys, key)) }
        val backwards = rows.reversed()
        for (fallback in listOf(
            RouteOrder.forTable(backwards, ds, mappings, endc, true),
            RouteOrder.forTable(rows, ds, mappings, endc, false),
        )) assertEquals(1, rows.map { fallback.key(it, ds, mappings) }.distinct().size)
    }

    @Test
    fun b28WithB38UsesLayersAfterTheUlAndDlClasses() {
        val ds = listOf(descriptor(28, 2, ul = 1), descriptor(38, 2), descriptor(38, 4),
            descriptor(38, 2, dl = 3), descriptor(38, 2, ul = 1))
        checkOrder(ds, (1..4).map { listOf(0, it, 8191) }, false)
    }

    @Test
    fun b41WithN78KeepsBothClassAEntriesBeforeCAndD() {
        val ds = listOf(descriptor(41, 2), descriptor(41, 4), descriptor(41, 4, 3), descriptor(41, 4, 4),
            descriptor(78, 4, nr = true, width = 800), descriptor(78, 4, nr = true, width = 1000))
        checkOrder(ds, listOf(listOf(0, 5, 8191), listOf(1, 4, 8191), listOf(1, 5, 8191),
            listOf(2, 5, 8191), listOf(3, 5, 8191)), true)
    }

    @Test
    fun b41cLookupDependsOnTheRestOfTheTableUntilVariantsAreSorted() {
        // Field 100 of 7fcc9b51 and a reconstruction of PR #1's PLL + path experiment.
        // Both contain 41A/4, 41C/4, 41D/4, 41A/2 with n78. Only the padding changes.
        val ds = listOf(descriptor(41, 4), descriptor(41, 4, 3, width = 400),
            descriptor(41, 4, 4, width = 600), descriptor(41, 2), descriptor(78, 4, nr = true, width = 1000))
        val mappings = ds.indices.map { it to 0 }
        val rows = (0..3).map { listOf(it, 4, 8191) }
        val order = RouteOrder.forTable(rows.take(1), ds, mappings, endc = true, sortVariants = true)
        val keys = rows.map { order.key(it, ds, mappings) }
        for ((size, first) in listOf(108 to 91, 84 to 69)) {
            val table = List(first) { listOf(1, 40) } + keys + List(size - first - keys.size) { listOf(1, 42) }
            assertEquals(if (size == 108) 92 else 73, lowerBound(table, keys[1]))
            assertEquals(size == 84, first + 1 in RouteReplay.misses(table))
            val bands = table.map { it.take(3) }
            assertTrue(first + 1 !in RouteReplay.withinBands(bands, table))
            val sorted = table.sortedWith(::compareBandKeys)
            assertEquals(first + 2, lowerBound(sorted, keys[1]))
            assertTrue(RouteReplay.misses(sorted).isEmpty())
        }
    }

    @Test
    fun kiCountsSecondaryUlClassWithoutUsingTheTechnologyBits() {
        fun ki(ul: Int, layers: Int) = ByteKey(byteArrayOf(12, 0, layers.toByte(), 1, 0, 0, 0, 0, (64 + ul).toByte(), 1))
        val ds = listOf(ki(1, 2), ki(0, 4), ki(1, 2))
        checkOrder(ds, listOf(listOf(0, 1, 8191), listOf(0, 2, 8191)), false)
    }
}
