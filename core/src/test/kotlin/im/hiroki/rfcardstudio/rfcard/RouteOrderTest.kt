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

    private fun checkOrder(ds: List<ByteKey>, rows: List<List<Int>>, number: Int) {
        val mappings = ds.indices.map { it to 0 }
        val order = RouteOrder.forTable(rows.take(1), ds, mappings, number, true)
        val keys = rows.map { order.key(it, ds, mappings) }
        assertTrue(RfCardEndc.inOrder(keys))
        keys.forEachIndexed { i, key -> assertEquals(i, lowerBound(keys, key)) }
        val backwards = rows.reversed()
        for (fallback in listOf(
            RouteOrder.forTable(backwards, ds, mappings, number, true),
            RouteOrder.forTable(rows, ds, mappings, number, false),
        )) assertEquals(1, rows.map { fallback.key(it, ds, mappings) }.distinct().size)
    }

    @Test
    fun b28WithB38UsesLayersAfterTheUlAndDlClasses() {
        val ds = listOf(descriptor(28, 2, ul = 1), descriptor(38, 2), descriptor(38, 4),
            descriptor(38, 2, dl = 3), descriptor(38, 2, ul = 1))
        checkOrder(ds, (1..4).map { listOf(0, it, 8191) }, 38)
    }

    @Test
    fun b41WithN78KeepsBothClassAEntriesBeforeCAndD() {
        val ds = listOf(descriptor(41, 2), descriptor(41, 4), descriptor(41, 4, 3), descriptor(41, 4, 4),
            descriptor(78, 4, nr = true, width = 800), descriptor(78, 4, nr = true, width = 1000))
        checkOrder(ds, listOf(listOf(0, 5, 8191), listOf(1, 4, 8191), listOf(1, 5, 8191),
            listOf(2, 5, 8191), listOf(3, 5, 8191)), 100)
    }

    @Test
    fun b41cLookupDependsOnTheRestOfTheTableUntilVariantsAreSorted() {
        // Field 100 of 7fcc9b51 and a reconstruction of PR #1's PLL + path experiment.
        // Both contain 41A/4, 41C/4, 41D/4, 41A/2 with n78. Only the padding changes.
        val ds = listOf(descriptor(41, 4), descriptor(41, 4, 3, width = 400),
            descriptor(41, 4, 4, width = 600), descriptor(41, 2), descriptor(78, 4, nr = true, width = 1000))
        val mappings = ds.indices.map { it to 0 }
        val rows = (0..3).map { listOf(it, 4, 8191) }
        val order = RouteOrder.forTable(rows.take(1), ds, mappings, number = 100, sortVariants = true)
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
    fun n78WithN1KeepsTheSingleAndDualUplinksTogether() {
        fun nr(band: Int, tag: Int, ul: Int, dl: Int = 1) =
            descriptor(band, 4, dl, ul, nr = true).also { it.bytes[3] = tag.toByte() }
        val ds = listOf(nr(78, 9, 1), nr(78, 17, 1, 3), nr(78, 17, 3, 3), nr(1, 8, 0), nr(1, 9, 1))
        // 0542 的欄位 70。只按頻段排序時，兩列原廠路由在前，其餘依來源卡加入順序排列。
        val rows = listOf(1 to 3, 0 to 4, 0 to 3, 1 to 4, 0 to 4, 1 to 3, 1 to 4, 1 to 4, 2 to 3)
            .map { (a, b) -> listOf(a, b, 8191) }
        val mappings = ds.indices.map { it to 0 }
        val order = RouteOrder.forTable(rows.take(2), ds, mappings, 70, true)
        val run = rows.map { order.key(it, ds, mappings) }
        val keys = List(243) { listOf(77, 78) } + run + List(47) { listOf(78, 3) }
        assertEquals(252, lowerBound(keys, run[1]))
        assertTrue(244 in RouteReplay.misses(keys))
        val sorted = keys.sortedWith(::compareBandKeys)
        assertEquals(247, lowerBound(sorted, run[1]))
        assertTrue(RouteReplay.misses(sorted).isEmpty())
        checkOrder(ds, listOf(2, 0, 8, 1, 3).map(rows::get), 70)
    }

    @Test
    fun n66WithTwoN2CarriersKeepsTheStockRunSearchable() {
        fun nr(band: Int, tag: Int, layers: Int, ul: Int = 0) =
            descriptor(band, layers, ul = ul, nr = true).also { it.bytes[3] = tag.toByte() }
        // PLR110 原廠 0602、0603、0604 的 5.74，從 0 起算第 245、246 列。
        val ds = listOf(nr(66, 9, 2, 1), nr(2, 9, 2, 1), nr(2, 12, 2), nr(2, 8, 4),
            nr(66, 12, 2), nr(2, 8, 2), nr(66, 10, 2, 1))
        val mappings = ds.indices.map { it to 0 }
        val stock = listOf(listOf(0, 1, 2, 4, 8191), listOf(0, 1, 3, 4, 8191))
        val order = RouteOrder.forTable(stock, ds, mappings, 74, true)
        fun key(row: List<Int>) = order.key(row, ds, mappings)
        val keys = stock.map(::key)
        // 若第三個載波按 12 & 7 和 8 & 7 排，這兩列會逆序，整張表會退回只比頻段。
        assertEquals(listOf(66, 2, 2, 66, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2), keys[0])
        assertEquals(1, lowerBound(keys, keys[1]))
        assertEquals(keys[0], key(listOf(0, 1, 5, 4, 8191)))
        assertEquals(2, lowerBound(keys, key(listOf(6, 1, 2, 4, 8191))))
        order.checkTable(stock, ds, mappings)
    }

    @Test
    fun nrClassAndLayerTiesKeepTheirOrderAndKiStaysBandOnly() {
        fun keys(ds: List<ByteKey>): List<List<Int>> {
            val mappings = ds.indices.map { it to 0 }
            val order = RouteOrder.forTable(emptyList(), ds, mappings, 68, true)
            return ds.indices.map { order.key(listOf(it, 8191), ds, mappings) }
        }
        val ds = listOf(2000, 1900).map { descriptor(78, 4, 3, 1, nr = true, width = it) }
        assertEquals(1, keys(ds).distinct().size)
        val ki = listOf(1, 2).map { ByteKey(byteArrayOf(58, 1, 4, it.toByte(), 0, 0, 0, 0, -31, 1)) }
        assertEquals(listOf(listOf(78), listOf(78)), keys(ki))
    }

    @Test
    fun kiCountsSecondaryUlClassWithoutUsingTheTechnologyBits() {
        fun ki(ul: Int, layers: Int) = ByteKey(byteArrayOf(12, 0, layers.toByte(), 1, 0, 0, 0, 0, (64 + ul).toByte(), 1))
        val ds = listOf(ki(1, 2), ki(0, 4), ki(1, 2))
        checkOrder(ds, listOf(listOf(0, 1, 8191), listOf(0, 2, 8191)), 38)
    }
}
