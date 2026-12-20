package im.hiroki.rfcardstudio.rfcard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The LNA inputs of a new resource ([ResourceTranslator]), with the OnePlus 15's 0305 as it crashed (2026-12-20). */
class LnaInputsTest {
    private fun resource(devices: Int, plls: Int, rx: List<Int>): List<Int> {
        val values = MutableList(18) { 255 }
        values[0] = devices
        values[1] = plls
        rx.forEachIndexed { i, path -> setSlotPath(values, RX_SLOTS.first + 2 * i, path) }
        return values
    }

    /** B7 at 4RX from a donor, for a base whose own B7 is 2RX on 291, 301 and on 661, 663. */
    private fun fourAntennas(lna: Map<Int, Set<Pair<Int, Int>>>): ResourceTranslator.Translation {
        fun d(mimo: Int, last: Int = 0) = ByteKey(ByteArray(12).also { it[0] = 28; it[2] = mimo.toByte(); it[11] = last.toByte() })
        val base = listOf(resource(0xF3, 0xF3, listOf(291, 301)), resource(0xF4, 0xF3, listOf(661, 663)))
        val third = resource(0xF4, 0xF3, listOf(12, 13))
        val donor = listOf(resource(0xF3, 0xF3, listOf(10, 11)), third, resource(0x43, 0x33, listOf(10, 11, 12, 13)))
        val rows = mapOf(36 to listOf(listOf(0, 8191), listOf(1, 8191)))
        return ResourceTranslator(
            base, listOf(d(0x12), d(0x12, 1), d(0x22)), listOf(0 to 0, 1 to 1, 2 to 2), donor,
            listOf(d(0x12), d(0x12, 1)), listOf(0 to 0, 1 to 1), rows, rows, lna,
        ).translate(listOf(2, 8191))
    }

    @Test
    fun twoAntennasAreNotTakenForFour() {
        val inputs = mapOf(291 to setOf(70 to 2), 301 to setOf(74 to 13), 661 to setOf(70 to 2), 663 to setOf(74 to 13))
        assertNull(fourAntennas(inputs).picks)
        val apart = fourAntennas(inputs + mapOf(661 to setOf(71 to 3), 663 to setOf(71 to 10)))
        assertEquals(listOf(291, 301, 661, 663), resourcePaths(apart.picks!!.single().values!!))
    }
}
