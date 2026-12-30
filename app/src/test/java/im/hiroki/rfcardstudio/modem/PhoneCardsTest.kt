package im.hiroki.rfcardstudio.modem

import im.hiroki.rfcardstudio.rfcard.RfCardMbn
import im.hiroki.rfcardstudio.rfcard.RfCardPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PhoneCardsTest {
    @Test
    fun bothOnePlusFirmwareTreesListAndSelectTheirOwn0542() {
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val fixtures = System.getProperty("RFCARD_FIXTURES").orEmpty()
        assumeTrue(fixtures.isNotEmpty() && File(fixtures, "mbn-op13-15").isDirectory && File(fixtures, "mbn-all").isDirectory)
        for ((folder, count) in listOf("mbn-op13-15" to 24, "mbn-all" to 43)) {
            val root = Files.createTempDirectory("rfcard-ota").toFile()
            try {
                val dir = File(root, "vendor/firmware_mnt/${RfCardPhone.CARD_DIR}")
                File(fixtures, folder).copyRecursively(dir)
                val script = PhoneCards.listingScript.replace("/vendor/", "./vendor/")
                val process = ProcessBuilder("sh", "-c", script).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor())
                val found = RfCardPhone.parseListing(output)
                assertEquals(count, found.size)
                val base = File(root, found.getValue("0542").single()).readBytes()
                val pair = RfCardMbn.stockPair("0542", RfCardMbn.rfcardDats(base))!!
                assertEquals(folder == "mbn-op13-15", pair.paths.doubleZero)
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun onePlusListingDoesNotNeedLsOrTheOtherMount() {
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val root = Files.createTempDirectory("rfcard-list").toFile()
        try {
            val dir = File(root, "vendor/firmware_mnt/${RfCardPhone.CARD_DIR}").apply { mkdirs() }
            val script = PhoneCards.listingScript.replace("/vendor/", "$root/vendor/")
            fun listing(): RootShell.Result {
                val process = ProcessBuilder("sh", "-c", "ls() { return 1; }\n$script").start()
                val out = process.inputStream.bufferedReader().readText().replace("$root/vendor/", "/vendor/")
                return RootShell.Result(process.waitFor(), out)
            }
            val empty = PhoneCards.listingFailure(listing())
            assertTrue(empty, "firmware_mnt: rf visible" in empty)
            assertTrue(empty, "modem_firmware: root unseen" in empty)
            for (id in listOf("0542", "0543")) File(dir, "rf_config_${id}_0_0.mbn").writeText("test")
            val found = RfCardPhone.parseListing(listing().out)
            assertEquals(setOf("0542", "0543"), found.keys)
            assertEquals("/vendor/firmware_mnt/${RfCardPhone.CARD_DIR}/rf_config_0542_0_0.mbn", found.getValue("0542").single())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unseenDirectoryReportsOnlyTheFirstMissingComponentAndNamespaceComparison() {
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val root = Files.createTempDirectory("rfcard-mount").toFile()
        try {
            File(root, "vendor/firmware_mnt/image/modem_pr").mkdirs()
            val script = PhoneCards.listingScript.replace("/vendor/", "./vendor/")
            for ((init, state) in listOf("private1" to "same as init", "private2" to "different from init", "" to "unknown")) {
                val setup = """readlink() { if [ "${'$'}1" = /proc/self/ns/mnt ]; then echo private1; else echo '$init'; fi; }"""
                val p = ProcessBuilder("sh", "-c", "$setup\n$script").directory(root).start()
                val out = p.inputStream.bufferedReader().readText().replace("./vendor/", "/vendor/")
                val detail = PhoneCards.listingFailure(RootShell.Result(p.waitFor(), out))
                assertTrue(detail, "unseen at mcfg" in detail)
                assertTrue(detail, "mount namespace: $state" in detail)
                assertFalse("private" in out || "private" in detail)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun listingDistinguishesAnEmptyMountPointFromAMountedVolume() {
        val root = "/vendor/firmware_mnt"
        for (state in listOf("mounted", "not mounted")) {
            val detail = PhoneCards.listingFailure(RootShell.Result(0, "$root: rf unseen\n$root: $state\n"))
            assertTrue(detail, "firmware_mnt: rf unseen ($state)" in detail)
        }
    }

    @Test
    fun failedListingReportsOnlyKnownStatesAndCounts() {
        val detail = PhoneCards.listingFailure(RootShell.Result(-1, "/vendor/firmware_mnt: rf inaccessible\nprivate output\nunknown.mbn\n"))
        assertTrue(detail, "timeout" in detail && "1 MBN lines" in detail && "rf inaccessible" in detail)
        assertFalse("private output" in detail || "unknown.mbn" in detail)
    }
}
