package im.hiroki.rfcardstudio.desktop

import im.hiroki.rfcardstudio.rfcard.RfCardInspect
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class OverrideBackup(
    val folder: File,
    val kind: Kind,
    val fingerprint: String = "",
    val counts: RfCardInspect.Counts? = null,
) {
    enum class Kind { ABSENT, STOCK, MODIFIED, UNVERIFIED }
    val restorable get() = kind != Kind.UNVERIFIED
}

/** A missing pair is a state in its own right. A missing file in an existing backup must never mean "remove". */
internal class OverrideBackups(data: File) {
    private val root = File(data, "replaced")
    private val format = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
    private fun ByteArray?.sha() = this?.let { MessageDigest.getInstance("SHA-256").digest(it).toHexString() } ?: "-"

    // The scan describes the hardware, not a unique handset. Bind a pair to the original card files as well.
    private fun manifest(phone: Phone, res: ByteArray?, cmn: ByteArray?): String = buildString {
        appendLine("card=${phone.card}")
        // 保留舊版單零備份的原始格式。即使沒有覆寫檔，也只能還原到同一對路徑。
        if (phone.paths.doubleZero) appendLine("paths=${phone.paths.resName},${phone.paths.cmnName}")
        appendLine("scan=${phone.scan.sha()}")
        appendLine("res=${res.sha()}")
        appendLine("cmn=${cmn.sha()}")
        if (res != null || cmn != null) {
            appendLine("stockRes=${phone.cards?.stockRes.sha()}")
            appendLine("stockCmn=${phone.cards?.stockCmn.sha()}")
        }
    }

    fun save(phone: Phone): File {
        Files.createDirectories(root.toPath())
        val name = phone.card + "-" + LocalDateTime.now().format(format)
        val folder = Files.createTempDirectory(root.toPath(), "$name-").toFile()
        phone.res?.let { File(folder, phone.paths.resName).writeBytes(it) }
        phone.cmn?.let { File(folder, phone.paths.cmnName).writeBytes(it) }
        val contents = manifest(phone, phone.res, phone.cmn)
        File(folder, "manifest.txt").writeText(contents)
        check(read(folder, phone).manifest == contents)
        return folder
    }

    private class Snapshot(val manifest: String, val res: ByteArray?, val cmn: ByteArray?)

    private fun read(folder: File, phone: Phone): Snapshot {
        require(folder.parentFile == root && folder.name.startsWith(phone.card + "-") && !Files.isSymbolicLink(folder.toPath()))
        fun load(file: File): ByteArray? {
            require(!Files.isSymbolicLink(file.toPath()))
            return if (Files.notExists(file.toPath())) null else file.readBytes()
        }
        val saved = checkNotNull(load(File(folder, "manifest.txt"))).decodeToString()
        val res = load(File(folder, phone.paths.resName))
        val cmn = load(File(folder, phone.paths.cmnName))
        require(saved == manifest(phone, res, cmn))
        return Snapshot(saved, res, cmn)
    }

    private fun describe(folder: File, phone: Phone, snapshot: Snapshot): OverrideBackup {
        val fingerprint = snapshot.manifest.encodeToByteArray().sha()
        if (snapshot.res == null && snapshot.cmn == null) return OverrideBackup(folder, OverrideBackup.Kind.ABSENT, fingerprint)
        val cards = checkNotNull(phone.cards)
        return when (val state = RfCardInspect.inPlace(snapshot.res, snapshot.cmn, cards.stockRes, cards.stockCmn)) {
            RfCardInspect.InPlace.Stock -> OverrideBackup(folder, OverrideBackup.Kind.STOCK, fingerprint, cards.stock.counts)
            is RfCardInspect.InPlace.Modified -> OverrideBackup(folder, OverrideBackup.Kind.MODIFIED, fingerprint, state.contents.counts)
            else -> OverrideBackup(folder, OverrideBackup.Kind.UNVERIFIED)
        }
    }

    fun list(phone: Phone): List<OverrideBackup> = root.listFiles().orEmpty()
        .filter { it.isDirectory && it.name.startsWith(phone.card + "-") }
        .sortedByDescending { it.name }
        .map { folder ->
            try {
                describe(folder, phone, read(folder, phone))
            } catch (_: Exception) {
                OverrideBackup(folder, OverrideBackup.Kind.UNVERIFIED)
            }
        }

    fun load(backup: OverrideBackup, phone: Phone): Pair<ByteArray?, ByteArray?> = try {
        val snapshot = read(backup.folder, phone)
        require(backup.restorable && describe(backup.folder, phone, snapshot) == backup)
        snapshot.res to snapshot.cmn
    } catch (failure: Exception) {
        throw StudioError(Problem.BAD_BACKUP, backup.folder.absolutePath, failure)
    }
}
