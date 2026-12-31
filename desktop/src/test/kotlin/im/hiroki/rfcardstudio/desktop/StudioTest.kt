package im.hiroki.rfcardstudio.desktop

import im.hiroki.rfcardstudio.diag.Connection
import im.hiroki.rfcardstudio.diag.DiagClient
import im.hiroki.rfcardstudio.diag.Efs
import im.hiroki.rfcardstudio.diag.EfsOpener
import im.hiroki.rfcardstudio.diag.FakeModem
import im.hiroki.rfcardstudio.rfcard.RfCardDonor
import im.hiroki.rfcardstudio.rfcard.RfCardInspect
import im.hiroki.rfcardstudio.rfcard.RfCardMbn
import im.hiroki.rfcardstudio.rfcard.RfCardPhone
import im.hiroki.rfcardstudio.rfcard.RfCardRffe
import im.hiroki.rfcardstudio.rfcard.RouteOptions
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences

/**
 * The window's whole round on a modem in memory, with a real phone's cards: RFCARD_FIXTURES as in core's tests
 * (mbn-all/ and rffe_scan.dat of the OnePlus 13), skipped when it is not set.
 */
class StudioTest {

    private fun fixtures(): File {
        val configured = (System.getProperty("RFCARD_FIXTURES") ?: System.getenv("RFCARD_FIXTURES")).orEmpty().trim()
        assumeTrue("RFCARD_FIXTURES is not set", configured.isNotEmpty())
        return File(configured)
    }

    private fun opener(modem: FakeModem) = object : EfsOpener {
        override fun <T> use(connection: Connection, block: (Efs) -> T): T {
            assertEquals(Connection.Port("auto"), connection)
            // Each use is a port opened anew, as on a phone.
            val link = object : im.hiroki.rfcardstudio.diag.DiagLink by modem {
                override fun close() = Unit
            }
            return DiagClient(link, 3_000).use { client -> block(Efs(client).also { it.hello() }) }
        }
    }

    private fun Studio.settle(): UiState {
        val until = System.nanoTime() + 180_000_000_000
        Thread.sleep(50)
        while (state.value.step != null) {
            check(System.nanoTime() < until) { "still ${state.value.step}" }
            Thread.sleep(20)
        }
        return state.value
    }

    private fun prefs() = Preferences.userRoot().node("im/hiroki/rfcardstudio/desktop-test-${System.nanoTime()}")

    @Test
    fun routingPreferencesSurviveRestartAndAParentSwitch() {
        val store = prefs()
        val data = Files.createTempDirectory("rfcard-routing").toFile()
        try {
            fun open() = Studio(store, opener(FakeModem()), data)
            val studio = open()
            val settings = studio.state.value.settings
            assertEquals(RouteOptions(true, true, true), settings.options.routes)
            val off = RouteOptions(ltePairs = false, cmnSynthesis = true, endcExpansion = false)
            studio.change(settings.copy(options = settings.options.copy(routes = off)))
            val reloaded = open().state.value.settings.options.routes
            assertEquals(off, reloaded)
            assertTrue(!reloaded.useCmn && reloaded.copy(ltePairs = true).useCmn)
        } finally {
            store.removeNode()
            data.deleteRecursively()
        }
    }

    @Test
    fun checksBuildsWritesAndRemoves() {
        val fixtures = fixtures()
        val scan = File(fixtures, "rffe_scan.dat").readBytes()
        val modem = FakeModem().apply { files["/rfc/rffe_scan/rffe_scan.dat"] = scan }
        val data = Files.createTempDirectory("rfcard-studio-test").toFile()
        val store = prefs()
        try {
            val studio = Studio(store, opener(modem), data)
            studio.change(Settings(cardsFrom = CardsFrom.FOLDER, folder = File(fixtures, "mbn-all").path))
            studio.check()
            var state = studio.settle()
            assertNull(state.notice)
            val phone = state.phone!!
            assertEquals("0542", phone.card)
            val cards = phone.cards!!
            assertEquals(43, cards.files.size)
            assertEquals(RfCardInspect.InPlace.None, cards.inPlace)
            val dats = RfCardMbn.rfcardDats(File(fixtures, "mbn-all/rf_config_0542_0_0.mbn").readBytes())
            assertArrayEquals(dats.first { it.path == "/rfc/0542_0_res.dat" }.efs, cards.stockRes)

            studio.build()
            state = studio.settle()
            assertNull(state.notice)
            val preview = state.preview!!
            assertEquals(RfCardDonor.MERGED, preview.candidate.card)
            // What the window builds is what the generator gives for the same cards and switches.
            val options = state.settings.options
            val expected = RfCardDonor.choose(
                "0542", cards.files.getValue("0542"), cards.files, null, scan, null, options.ulCa, options.lowerMimo, options.endc, options.nrca,
                experimentalLtePairs = true, experimentalCmn = true, experimentalEndc = true,
            ).merged!!.result.efsRes!!
            val summary = preview.candidate.result.summary!!
            assertEquals(12, summary.experimentalPairs.size)
            assertEquals(6, summary.cmnPairs.size)
            assertEquals(73, summary.trialEndc.size)
            assertEquals(785, preview.contents.counts.lte)
            assertEquals(507, preview.contents.counts.endc)
            assertArrayEquals(expected, preview.res)
            assertArrayEquals(cards.stockCmn, preview.cmn)
            assertTrue(preview.contents.counts.lte > cards.stock.counts.lte)

            studio.writeModified()
            state = studio.settle()
            val written = state.notice as Notice.Done
            assertEquals(Notice.What.MODIFIED, written.what)
            assertTrue(written.synced)
            val clean = state.backups.single()
            assertEquals(OverrideBackup.Kind.ABSENT, clean.kind)
            assertEquals(clean.folder.absolutePath, written.backup)
            assertArrayEquals(expected, modem.files["/rfc/0542_0_res.dat"])
            assertArrayEquals(cards.stockCmn, modem.files["/rfc/0542_0_cmn.dat"])
            assertTrue(state.restartDue)
            assertTrue(state.phone!!.cards!!.inPlace is RfCardInspect.InPlace.Modified)

            // The same build again is what the phone has already.
            studio.build()
            assertTrue(studio.settle().preview!!.same)

            studio.remove()
            state = studio.settle()
            val removed = state.notice as Notice.Done
            assertEquals(Notice.What.REMOVED, removed.what)
            assertEquals(setOf("/rfc/rffe_scan/rffe_scan.dat"), modem.files.keys)
            // What was replaced is kept on this computer.
            val kept = File(assertNotNull(removed.backup).let { removed.backup!! })
            assertArrayEquals(expected, File(kept, "0542_0_res.dat").readBytes())
            assertArrayEquals(cards.stockCmn, File(kept, "0542_0_cmn.dat").readBytes())
            assertEquals(RfCardInspect.InPlace.None, state.phone!!.cards!!.inPlace)

            val modified = state.backups.first()
            assertEquals(OverrideBackup.Kind.MODIFIED, modified.kind)
            studio.restore(modified)
            state = studio.settle()
            assertEquals(Notice.What.RESTORED, (state.notice as Notice.Done).what)
            assertArrayEquals(expected, modem.files["/rfc/0542_0_res.dat"])
            assertArrayEquals(cards.stockCmn, modem.files["/rfc/0542_0_cmn.dat"])
            studio.restore(clean)
            state = studio.settle()
            assertEquals(Notice.What.RESTORED, (state.notice as Notice.Done).what)
            assertEquals(setOf("/rfc/rffe_scan/rffe_scan.dat"), modem.files.keys)
            assertEquals(4, state.backups.size)
            assertEquals(OverrideBackup.Kind.MODIFIED, state.backups.first().kind)

            // Check again at restore time even if both files disappeared after the list was shown.
            File(kept, "0542_0_res.dat").delete()
            File(kept, "0542_0_cmn.dat").delete()
            studio.restore(modified)
            assertEquals(Problem.BAD_BACKUP, (studio.settle().notice as Notice.Failed).problem)
            assertEquals(setOf("/rfc/rffe_scan/rffe_scan.dat"), modem.files.keys)
        } finally {
            store.removeNode()
            data.deleteRecursively()
        }
    }

    /** CPH2653_15.0.0.864 的原廠卡放在 RFCARD_FIXTURES/mbn-op13-15，模擬數據機只提供卡號。 */
    @Test
    fun oxygen15UsesTheMbnPathsEvenWhenTheOtherPairExists() {
        val folder = File(fixtures(), "mbn-op13-15")
        assumeTrue(File(folder, "rf_config_0542_0_0.mbn").isFile)
        val scan = java.nio.ByteBuffer.allocate(28).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(8, 11).putInt(12, 542).array()
        val other = RfCardPhone.DatPaths("0542")
        val modem = FakeModem().apply {
            files[RfCardPhone.SCAN_PATH] = scan
            files[other.res] = byteArrayOf(1)
            files[other.cmn] = byteArrayOf(2)
        }
        val data = Files.createTempDirectory("rfcard-studio-0542").toFile()
        val store = prefs()
        try {
            val studio = Studio(store, opener(modem), data)
            studio.change(Settings(cardsFrom = CardsFrom.FOLDER, folder = folder.path))
            studio.check()
            val phone = studio.settle().phone!!
            val cards = phone.cards!!
            assertEquals(RfCardPhone.DatPaths("0542", doubleZero = true), phone.paths)
            assertEquals(RfCardInspect.InPlace.None, cards.inPlace)
            // 原始 NR-CA 表有 67 筆，RfCardInspect 略過名稱含底線的一筆。
            assertEquals(RfCardInspect.Counts(132, 64, 66), cards.stock.counts)
            studio.writeStock()
            val written = studio.settle()
            assertEquals(RfCardInspect.InPlace.Stock, written.phone!!.cards!!.inPlace)
            assertArrayEquals(cards.stockRes, modem.files["/rfc/0542_0_0_res.dat"])
            assertArrayEquals(cards.stockCmn, modem.files["/rfc/0542_0_0_cmn.dat"])
            val different = Phone(other, scan, null, null, cards)
            assertTrue(!OverrideBackups(data).list(different).single().restorable)
            studio.remove()
            val removed = studio.settle()
            val saved = removed.backups.first()
            assertEquals(OverrideBackup.Kind.STOCK, saved.kind)
            assertArrayEquals(cards.stockRes, File(saved.folder, "0542_0_0_res.dat").readBytes())
            assertArrayEquals(cards.stockCmn, File(saved.folder, "0542_0_0_cmn.dat").readBytes())
            assertEquals(setOf(RfCardPhone.SCAN_PATH, other.res, other.cmn), modem.files.keys)
            studio.restore(saved)
            assertEquals(RfCardInspect.InPlace.Stock, studio.settle().phone!!.cards!!.inPlace)
            assertArrayEquals(byteArrayOf(1), modem.files[other.res])
            assertArrayEquals(byteArrayOf(2), modem.files[other.cmn])
            studio.change(Settings(cardsFrom = CardsFrom.FOLDER, folder = ""))
            studio.check()
            val ambiguous = studio.settle()
            assertNull(ambiguous.phone)
            assertEquals(Problem.CARD_FILE_MISSING, (ambiguous.notice as Notice.Failed).problem)
            modem.files.remove(other.res)
            modem.files.remove(other.cmn)
            studio.check()
            val recovery = studio.settle().phone!!
            assertNull(recovery.cards)
            assertEquals(phone.paths, recovery.paths)
            studio.remove()
            assertEquals(Notice.What.REMOVED, (studio.settle().notice as Notice.Done).what)
            assertEquals(setOf(RfCardPhone.SCAN_PATH), modem.files.keys)
        } finally {
            store.removeNode()
            data.deleteRecursively()
        }
    }

    /** Without the card files the card is still named and an override can still be removed. */
    @Test
    fun removesWithoutCardFiles() {
        val fixtures = fixtures()
        val modem = FakeModem().apply {
            files["/rfc/rffe_scan/rffe_scan.dat"] = File(fixtures, "rffe_scan.dat").readBytes()
            files["/rfc/0542_0_res.dat"] = byteArrayOf(7, 1, 2)
            files["/rfc/0542_0_cmn.dat"] = byteArrayOf(7, 3)
        }
        val data = Files.createTempDirectory("rfcard-studio-test").toFile()
        val store = prefs().apply { put("cards_from", CardsFrom.FOLDER.name) }
        try {
            val studio = Studio(store, opener(modem), data)
            studio.check()
            var state = studio.settle()
            assertEquals("0542", state.phone!!.card)
            assertNull(state.phone.cards)
            assertEquals(Problem.NO_FOLDER, state.phone.cardsProblem!!.problem)
            studio.remove()
            state = studio.settle()
            assertEquals(Notice.What.REMOVED, (state.notice as Notice.Done).what)
            assertEquals(setOf("/rfc/rffe_scan/rffe_scan.dat"), modem.files.keys)
            assertNull(state.phone!!.res)
            assertEquals(OverrideBackup.Kind.UNVERIFIED, state.backups.single().kind)
        } finally {
            store.removeNode()
            data.deleteRecursively()
        }
    }

    @Test
    fun manualBackupChecksFilesAndConnectedPhoneBeforeRestore() {
        val fixtures = fixtures()
        val scan = File(fixtures, "rffe_scan.dat").readBytes()
        val modem = FakeModem().apply { files["/rfc/rffe_scan/rffe_scan.dat"] = scan }
        val data = Files.createTempDirectory("rfcard-studio-history").toFile()
        val store = prefs()
        try {
            val studio = Studio(store, opener(modem), data)
            studio.change(Settings(cardsFrom = CardsFrom.FOLDER, folder = File(fixtures, "mbn-all").path))
            studio.check()
            val phone = studio.settle().phone!!
            val cards = phone.cards!!
            modem.files["/rfc/0542_0_res.dat"] = cards.stockRes
            modem.files["/rfc/0542_0_cmn.dat"] = cards.stockCmn
            studio.writeStock()
            assertEquals(Problem.PHONE_CHANGED, (studio.settle().notice as Notice.Failed).problem)
            studio.check()
            studio.settle()
            studio.backup()
            val state = studio.settle()
            val backup = state.backups.single()
            assertEquals(OverrideBackup.Kind.STOCK, backup.kind)
            assertTrue(state.notice is Notice.Saved)
            assertTrue(!modem.dirty && !state.restartDue)
            assertTrue(Words(true).entry(backup).startsWith("0542  ·  "))
            val savedScan = scan.copyOf().apply { this[lastIndex] = (last() + 1).toByte() }
            modem.files["/rfc/rffe_scan/rffe_scan.dat"] = savedScan
            studio.restore(backup)
            assertEquals(Problem.PHONE_CHANGED, (studio.settle().notice as Notice.Failed).problem)
            assertTrue(!modem.dirty)
            val history = OverrideBackups(data)
            assertTrue(!history.list(Phone(RfCardPhone.DatPaths("0542"), savedScan, null, null, cards)).single().restorable)
            assertTrue(history.list(Phone(RfCardPhone.DatPaths("0355"), scan, null, null, cards)).isEmpty())
            val other = Cards(cards.files, cards.stockRes + 1, cards.stockCmn, cards.stock, cards.inPlace, null)
            assertTrue(!history.list(Phone(RfCardPhone.DatPaths("0542"), scan, null, null, other)).single().restorable)
            val legacy = File(data, "replaced/0542-20261220-121212").apply { mkdirs() }
            File(legacy, "0542_0_res.dat").writeBytes(cards.stockRes)
            File(legacy, "0542_0_cmn.dat").writeBytes(cards.stockCmn)
            File(backup.folder, "0542_0_res.dat").appendBytes(byteArrayOf(1))
            assertEquals(2, history.list(phone).count { !it.restorable })
            studio.restore(backup)
            assertEquals(Problem.BAD_BACKUP, (studio.settle().notice as Notice.Failed).problem)
            assertTrue(!modem.dirty)
        } finally {
            store.removeNode()
            data.deleteRecursively()
        }
    }

    @Test
    fun ace6tCanReturnToNoOverrideWithoutFirmwareFiles() {
        val folder = File(fixtures(), "mbn-ace6t")
        assumeTrue(File(folder, "rf_config_0355_0_0.mbn").isFile)
        // Simulate a matching board using the MBN's devices. This is not a scan from a real Ace 6T.
        val mbn = File(folder, "rf_config_0355_0_0.mbn").readBytes()
        val devices = RfCardRffe.parseCmn(RfCardRffe.cmnOf(mbn))
        val scan = java.nio.ByteBuffer.allocate(28 + 44 * devices.size).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putInt(8, 11).putInt(12, 355).putInt(16, devices.size)
            position(28)
            for (d in devices) {
                listOf(d.type, 0L, 0L, d.bus, d.maker, d.product, d.revision, d.defaultUsid, 0L, d.assignedUsid, 0L)
                    .forEach { putInt(it.toInt()) }
            }
        }.array()
        val modem = FakeModem().apply { files["/rfc/rffe_scan/rffe_scan.dat"] = scan }
        val data = Files.createTempDirectory("rfcard-studio-0355").toFile()
        val store = prefs()
        try {
            val studio = Studio(store, opener(modem), data)
            studio.change(Settings(cardsFrom = CardsFrom.FOLDER, folder = folder.path))
            studio.check()
            val state = studio.settle()
            val phone = checkNotNull(state.phone) { (state.notice as Notice.Failed).detail }
            val cards = phone.cards ?: throw checkNotNull(phone.cardsProblem)
            assertEquals(RfCardInspect.Counts(76, 0, 59), cards.stock.counts)
            assertTrue(cards.oneTransmitChain)
            studio.writeStock()
            val clean = studio.settle().backups.single()
            assertEquals(OverrideBackup.Kind.ABSENT, clean.kind)
            assertArrayEquals(cards.stockRes, modem.files["/rfc/0355_0_res.dat"])
            studio.backup()
            val original = studio.settle().backups.first()
            assertEquals(OverrideBackup.Kind.STOCK, original.kind)
            studio.build()
            val preview = checkNotNull(studio.settle().preview)
            assertTrue(preview.contents.counts.lte > 76)
            assertEquals(0, preview.contents.counts.endc)
            studio.writeModified()
            assertEquals(Notice.What.MODIFIED, (studio.settle().notice as Notice.Done).what)
            assertArrayEquals(preview.res, modem.files["/rfc/0355_0_res.dat"])
            // A new session has no card files. Removal is still possible, writing a pair is not.
            val offline = Studio(store, opener(modem), data)
            offline.change(Settings(cardsFrom = CardsFrom.FOLDER))
            offline.check()
            val history = offline.settle().backups
            assertEquals(listOf(clean), history.filter { it.restorable })
            offline.restore(original)
            assertEquals(Problem.BAD_BACKUP, (offline.settle().notice as Notice.Failed).problem)
            offline.restore(clean)
            assertEquals(Notice.What.RESTORED, (offline.settle().notice as Notice.Done).what)
            assertEquals(setOf("/rfc/rffe_scan/rffe_scan.dat"), modem.files.keys)
            studio.check()
            studio.settle()
            studio.restore(original)
            assertEquals(Notice.What.RESTORED, (studio.settle().notice as Notice.Done).what)
            assertArrayEquals(cards.stockRes, modem.files["/rfc/0355_0_res.dat"])
            assertArrayEquals(cards.stockCmn, modem.files["/rfc/0355_0_cmn.dat"])
        } finally {
            store.removeNode()
            data.deleteRecursively()
        }
    }

    @Test
    fun backupFailureStopsBeforeWriting() {
        val fixtures = fixtures()
        val modem = FakeModem().apply {
            files["/rfc/rffe_scan/rffe_scan.dat"] = File(fixtures, "rffe_scan.dat").readBytes()
        }
        val data = Files.createTempDirectory("rfcard-studio-blocked").toFile()
        val store = prefs()
        try {
            File(data, "replaced").writeText("not a directory")
            val studio = Studio(store, opener(modem), data)
            studio.change(Settings(cardsFrom = CardsFrom.FOLDER, folder = File(fixtures, "mbn-all").path))
            studio.check()
            studio.settle()
            studio.writeStock()
            assertEquals(Problem.BACKUP_FAILED, (studio.settle().notice as Notice.Failed).problem)
            assertTrue(!modem.dirty)
            assertEquals(setOf("/rfc/rffe_scan/rffe_scan.dat"), modem.files.keys)
        } finally {
            store.removeNode()
            data.deleteRecursively()
        }
    }
}
