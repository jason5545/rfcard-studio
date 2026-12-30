package im.hiroki.rfcardstudio.modem

import im.hiroki.rfcardstudio.rfcard.RfCardMbn
import im.hiroki.rfcardstudio.rfcard.RfCardPhone
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModemPartitionTest {
    // 12/30 的 beta.1 報告。su 成功，掛載點目錄存在，但在裡面看不到 rf。
    private val unseen = RootShell.Result(0, "/vendor/firmware_mnt: rf unseen\n/vendor/modem_firmware: root unseen\n")

    private fun withDevice(test: (File) -> Unit) {
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val root = Files.createTempDirectory("rfcard-device").toFile()
        try {
            File(root, "by-name").mkdirs()
            File(root, "bootdevice/by-name").mkdirs()
            test(root)
        } finally {
            root.deleteRecursively()
        }
    }

    // 只替換 Android 的插槽屬性和特殊裝置節點。實際執行 App 的 shell 及區塊讀取。
    private fun partition(root: File, slot: String): ModemPartition.Cards {
        val script = ModemPartition.script.replace("/dev/block/", "./").replace("[ -b ", "[ -f ")
        val setup = """
            getprop() { [ "${'$'}1" = ro.boot.slot_suffix ] && echo '$slot'; }
            dd() { echo "${'$'}*" >> reads; command dd "${'$'}@"; }
        """.trimIndent()
        val process = ProcessBuilder("sh", "-c", "$setup\n$script").directory(root).start()
        return ModemPartition.read(process)
    }

    @Test
    fun mountedFilesHavePriority() {
        val listing = RootShell.Result(0, "/vendor/firmware_mnt/${RfCardPhone.CARD_DIR}/rf_config_0542_0_0.mbn\n")
        val catalog = PhoneCards.catalog(listing) { error("must not open a partition") }
        assertEquals(setOf("0542"), catalog.keys)
        assertEquals("mounted firmware", catalog.source)
    }

    @Test
    fun noGuessingTheSlotOrFallingBackToTheOtherOne() = withDevice { root ->
        File(root, "by-name/modem_a").writeBytes(ByteArray(512))
        for ((slot, error) in listOf("" to "unknown-slot", "_c" to "unknown-slot", "_b" to "modem_b unseen")) {
            val failure = assertThrows(StudioError::class.java) {
                PhoneCards.catalog(unseen) { partition(root, slot) }
            }
            assertEquals(StudioError.Kind.NO_CARD_FILES, failure.kind)
            assertTrue(failure.detail, "rf unseen" in failure.detail && error in failure.detail)
        }
        assertFalse(File(root, "reads").exists())
    }

    @Test
    fun aNodeThatCannotBeOpenedIsDistinctFromAnUnseenNode() = withDevice { root ->
        val script = ModemPartition.script.replace("/dev/block/", "./").replace("[ -b ", "[ -L ")
        Files.createSymbolicLink(File(root, "by-name/modem_b").toPath(), File(root, "no-target").toPath())
        val process = ProcessBuilder("sh", "-c", "getprop() { echo _b; }\n$script").directory(root).start()
        val error = assertThrows(StudioError::class.java) {
            PhoneCards.catalog(unseen) { ModemPartition.read(process) }
        }
        assertTrue(error.detail, "modem_b open failed" in error.detail)
    }

    @Test
    fun invalidSelectionPreservesTheListingAndOmitsArbitraryShellOutput() {
        val error = assertThrows(StudioError::class.java) {
            PhoneCards.catalog(unseen) { ModemPartition.Cards("modem_b", mapOf("private.txt" to byteArrayOf(1))) }
        }
        assertEquals(StudioError.Kind.NO_CARD_FILES, error.kind)
        assertTrue(error.detail, "rf unseen" in error.detail && "selection failed" in error.detail)
        assertFalse("private.txt" in error.detail)
        val io = assertThrows(StudioError::class.java) {
            PhoneCards.catalog(unseen) { throw java.io.IOException("private output") }
        }
        assertFalse("private output" in io.detail)
    }

    @Test
    fun incompleteOrInvalidBootSectorStopsWithoutTryingTheOtherSlot() = withDevice { root ->
        File(root, "by-name/modem_a").writeBytes(ByteArray(512))
        for (n in listOf(100, 512)) {
            File(root, "by-name/modem_b").writeBytes(ByteArray(n))
            val failure = assertThrows(StudioError::class.java) {
                PhoneCards.catalog(unseen) { partition(root, "_b") }
            }
            assertTrue(failure.detail, "modem_b FAT" in failure.detail)
        }
        assertEquals(List(2) { "if=./by-name/modem_b bs=512 skip=0 count=1" }, File(root, "reads").readLines())
    }

    /** 與桌面版的 FirmwareTest 共用 RFCARD_MODEM_IMG=映像檔,解開的目錄。 */
    @Test
    fun readsEveryMbnFromTheActiveSlotWithoutMountedCards() = withDevice { root ->
        val setting = System.getenv("RFCARD_MODEM_IMG").orEmpty()
        assumeTrue("RFCARD_MODEM_IMG is not set", setting.isNotBlank())
        val (image, unpacked) = setting.split(',').map(::File)
        val expected = File(unpacked, RfCardPhone.CARD_DIR).listFiles()!!
            .filter { it.isFile && RfCardPhone.cardOf(it.name) != null }.associateBy { it.name }
        val byCard = RfCardPhone.pick(expected.mapValues { it.value.readBytes() })
        assertTrue(byCard.isNotEmpty())
        for ((slot, folder) in listOf("_b" to "by-name", "_a" to "bootdevice/by-name")) {
            val name = "modem$slot"
            val node = File(root, "$folder/$name")
            Files.createSymbolicLink(node.toPath(), image.absoluteFile.toPath())
            val log = File(root, "reads")
            log.writeText("")
            val raw = partition(root, slot)
            assertEquals(expected.keys, raw.files.keys)
            for ((file, original) in expected) assertArrayEquals(file, original.readBytes(), raw.files.getValue(file))
            val catalog = PhoneCards.catalog(unseen) { raw }
            assertEquals(name, catalog.source)
            assertTrue(catalog.diagnostic, "$name (${byCard.size} cards)" in catalog.diagnostic && "rf unseen" in catalog.diagnostic)
            assertEquals(byCard.keys, catalog.keys)
            val cards = catalog.all()
            for ((card, path) in byCard) {
                assertArrayEquals(card, expected.getValue(path).readBytes(), cards.getValue(card))
                val dats = RfCardMbn.rfcardDats(catalog.card(card))
                assertTrue(card, RfCardMbn.stockPair(card, dats) != null)
            }
            val reads = log.readLines()
            assertTrue(reads.all { it.startsWith("if=./$folder/$name bs=512 skip=") && "of=" !in it })
            val bytes = reads.sumOf { it.substringAfter("count=").toLong() * 512 }
            assertTrue(bytes in 1 until image.length())
            println("$name: ${cards.size} cards, ${reads.size} reads, $bytes bytes")
        }
    }
}
