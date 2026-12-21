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
}
