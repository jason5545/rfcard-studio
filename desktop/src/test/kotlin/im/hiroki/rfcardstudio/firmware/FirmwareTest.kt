package im.hiroki.rfcardstudio.firmware

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class FirmwareTest {
    @Test
    fun buildsAskTheServersOplusOtaAsks() {
        // oplus-ota's catalog: PLR110 is China's (NV97), CPH2653 the global build (NVA7), CPH2653EEA the EU one.
        FirmwareCards.of("PLR110_11.A.65_0650_202608071634").let {
            assertEquals(listOf("PLR110", "CN", "NV97", "PLR110NV97_11.A.01_0001_100001010000"), listOf(it.product, it.server, it.nv, it.base))
        }
        FirmwareCards.of("CPH2653_11.F.94_2940_202609141259").let {
            assertEquals(listOf("CPH2653", "GL", "NVA7", "CPH2653NVA7_11.F.01_0001_100001010000"), listOf(it.product, it.server, it.nv, it.base))
        }
        FirmwareCards.of("CPH2653EEA_11.F.94_2940_202609141259").let {
            assertEquals(listOf("CPH2653EEA", "EU", "NV44", "CPH2653NV44_11.F.01_0001_100001010000"), listOf(it.product, it.server, it.nv, it.base))
        }
        FirmwareCards.of("CPH2767IN_11.A.20_0200_202608010000").let { assertEquals(listOf("CPH2767IN", "IN", "NV1B"), listOf(it.product, it.server, it.nv)) }
    }

    @Test
    fun jsonReadsBackWhatItWrites() {
        val v = mapOf("a" to "x\"y", "b" to listOf(1L, 2.5, true, null), "c" to mapOf("d" to "é"))
        assertEquals("""{"a": "x\"y", "b": [1, 2.5, true, null], "c": {"d": "\u00e9"}}""", Json.write(v))
        assertEquals(v, Json.read(Json.write(v)))
    }

    /**
     * RFCARD_MODEM_IMG=<modem.img>,<its folder unpacked by 7zz>: every RF card file the FAT reader finds is the unpacked
     * one byte for byte, and it finds all of them.
     */
    @Test
    fun theFatReaderFindsTheCards() {
        val setting = (System.getProperty("RFCARD_MODEM_IMG") ?: System.getenv("RFCARD_MODEM_IMG")).orEmpty()
        assumeTrue("RFCARD_MODEM_IMG is not set", setting.isNotEmpty())
        val (img, unpacked) = setting.split(',').map(::File)
        RandomAccessFile(img, "r").use { file ->
            val fat = FatImage { offset, count -> ByteArray(count).also { file.seek(offset); file.readFully(it) } }
            val entries = fat.list(FirmwareCards.RF_FOLDER)!!.filter { !it.directory }
            val expected = File(unpacked, FirmwareCards.RF_FOLDER).listFiles()!!.filter { it.isFile }.associateBy { it.name }
            assertEquals(expected.keys.sorted(), entries.map { it.name }.sorted())
            for (e in entries) assertArrayEquals(e.name, expected.getValue(e.name).readBytes(), fat.readFile(e))
            assertTrue(entries.size >= 20)
        }
    }
}
