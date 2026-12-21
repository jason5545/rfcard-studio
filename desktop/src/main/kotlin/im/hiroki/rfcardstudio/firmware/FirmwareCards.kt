package im.hiroki.rfcardstudio.firmware

import im.hiroki.rfcardstudio.rfcard.RfCardPhone
import java.io.File

/**
 * The RF card files of the firmware a phone runs, fetched from OPLUS's update server for a phone without root: its
 * build (`ro.build.version.ota`, which adb gives without root) says which package to ask for; the package's modem
 * partition is read on demand ([RemoteOta]) as the FAT image it is ([FatImage]), and only the cards are kept, in a
 * folder of their own for that build. The server offers the latest full package of the phone's firmware group only, so
 * a phone on an older build gets none: its cards could differ from the latest's (the OnePlus 15's 0305 on OxygenOS 16
 * is not 17's).
 */
object FirmwareCards {
    /** Where the cards are in the modem image. */
    const val RF_FOLDER = "image/modem_pr/mcfg/configs/mcfg_ddr/rf"

    /** The marker of a complete folder: the build it holds. */
    private const val DONE = "build.txt"

    /** The phone is on another build than the latest the server offers. */
    class NotLatest(val phone: String, val latest: String) : Exception("the phone runs $phone, the server offers $latest")

    /** What to ask the server for a phone's build ([of]). */
    class Ask(val product: String, val model: String, val nv: String, val server: String, val base: String)

    /**
     * The query of a build such as `PLR110_11.A.65_0650_202608071634` (oplus-ota's catalog in short): the product is
     * the part before the first underscore; EEA there is the EU build, IN India's, NVxx a region of its own, a model of
     * P and letters (PLR110, PJZ110) China's, any other the global build. Asked as the lowest build of its group
     * (11.A.01_0001_100001010000), the server answers with the group's latest full package.
     */
    fun of(ota: String): Ask {
        val parts = ota.split('_')
        if (parts.size < 3 || !parts[1].matches(Regex("\\d+\\.[A-Z]\\.\\d+"))) throw OtaError("the build $ota does not read")
        val product = parts[0]
        val group = parts[1].substringBeforeLast('.')
        val nvSuffix = Regex("NV[0-9A-F]{2}$").find(product)?.value
        val (model, nv, server) = when {
            nvSuffix != null -> Triple(product.removeSuffix(nvSuffix), nvSuffix, OtaServer.NV_SERVER[nvSuffix] ?: "EU")
            product.endsWith("EEA") -> Triple(product.removeSuffix("EEA"), "NV44", "EU")
            product.endsWith("IN") -> Triple(product.removeSuffix("IN"), "NV1B", "IN")
            product.matches(Regex("P[A-Z]{2,3}\\d{3}")) -> Triple(product, "NV97", "CN")
            else -> Triple(product, "NVA7", "GL")
        }
        return Ask(if (nvSuffix != null) model else product, model, nv, server, "${model}${nv}_$group.01_0001_100001010000")
    }

    /** The folder of [ota]'s cards below [cache], when a complete one is there. */
    fun cached(cache: File, ota: String): File? = folder(cache, ota).takeIf { File(it, DONE).isFile }

    private fun folder(cache: File, ota: String) = File(cache, ota.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    /**
     * The cards of the build [ota] (Android [android]), in a folder below [cache]: the one there already, or fetched.
     * [progress] hears what is being done. Throws [NotLatest] when the server's latest is another build, [OtaError]
     * when it cannot be had.
     */
    fun fetch(ota: String, android: Int, cache: File, progress: (Stage, Long) -> Unit = { _, _ -> }): File {
        cached(cache, ota)?.let { return it }
        val ask = of(ota)
        progress(Stage.ASKING, 0)
        val pkg = ask(ask, android)
        if (pkg.otaVersion != ota) throw NotLatest(ota, pkg.otaVersion.ifEmpty { pkg.version })
        val remote = RemoteOta(pkg.url)
        progress(Stage.READING, remote.fetched)
        val modem = remote.payload().partition("modem")
        val fat = FatImage { offset, count -> modem.read(offset, count).also { progress(Stage.READING, remote.fetched) } }
        val entries = fat.list(RF_FOLDER) ?: throw OtaError("the modem image has no $RF_FOLDER")
        val cards = entries.filter { !it.directory && RfCardPhone.cardOf(it.name) != null }
        if (cards.isEmpty()) throw OtaError("the modem image has no RF card files")
        val out = folder(cache, ota)
        val part = File(out.parentFile, out.name + ".part").apply { deleteRecursively(); mkdirs() }
        for (card in cards) File(part, card.name).writeBytes(fat.readFile(card))
        File(part, DONE).writeText("$ota\n${pkg.version}\n")
        out.deleteRecursively()
        if (!part.renameTo(out)) throw OtaError("cannot move the cards to $out")
        progress(Stage.DONE, remote.fetched)
        return out
    }

    enum class Stage { ASKING, READING, DONE }

    /** Some groups answer in the taste mode only (the OnePlus 15 on Android 17, oplus-ota's catalog). */
    private fun ask(ask: Ask, android: Int): OtaServer.Package {
        var first: OtaError? = null
        for (mode in listOf("manual", "taste")) {
            try {
                return OtaServer.query(ask.product, ask.base, ask.server, ask.nv, android, mode)
            } catch (failure: OtaError) {
                if (first == null) first = failure
            }
        }
        throw first!!
    }
}
