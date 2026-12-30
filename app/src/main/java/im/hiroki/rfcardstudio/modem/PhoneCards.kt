package im.hiroki.rfcardstudio.modem

import im.hiroki.rfcardstudio.rfcard.RfCardPhone

/** The phone's RF card MBNs, read as root ([RfCardPhone] says where they are and which of a card's versions counts). */
internal object PhoneCards {

    // 和列出卡片用同一個 su。只記錄兩個已知目錄的狀態，避免把 shell 的任意輸出寫進報告。
    private val components = RfCardPhone.CARD_DIR.split('/')
    internal val listingScript = RfCardPhone.FIRMWARE_ROOTS.joinToString("\n") { root ->
        val dir = "$root/${RfCardPhone.CARD_DIR}"
        """
            if [ ! -d '$root' ]; then echo '$root: root unseen'
            elif [ ! -d '$dir' ]; then
                echo '$root: rf unseen'
                path='$root'
                for component in ${components.joinToString(" ")}; do
                    if [ ! -x "${'$'}path" ]; then echo "$root: cannot traverse before ${'$'}component"; break; fi
                    path="${'$'}path/${'$'}component"
                    if [ ! -d "${'$'}path" ]; then echo "$root: unseen at ${'$'}component"; break; fi
                done
            elif [ ! -r '$dir' ] || [ ! -x '$dir' ]; then echo '$root: rf inaccessible'
            else echo '$root: rf visible'
            fi
            if grep -Fq ' $root ' /proc/self/mounts 2>/dev/null; then
                echo '$root: mounted'
            elif [ "$?" = 1 ]; then
                echo '$root: not mounted'
            fi
        """.trimIndent()
    } + "\n" + """
        here=$(readlink /proc/self/ns/mnt 2>/dev/null)
        initns=$(readlink /proc/1/ns/mnt 2>/dev/null)
        if [ -n "${'$'}here" ] && [ -n "${'$'}initns" ]; then
            if [ "${'$'}here" = "${'$'}initns" ]; then echo 'mount namespace: same as init'
            else echo 'mount namespace: different from init'
            fi
        fi
    """.trimIndent() + "\n" + RfCardPhone.cardListScript()

    internal fun listingFailure(result: RootShell.Result): String {
        val lines = result.out.lines()
        val states = RfCardPhone.FIRMWARE_ROOTS.map { root ->
            val state = listOf("root unseen", "rf unseen", "rf inaccessible", "rf visible")
                .singleOrNull { "$root: $it" in lines } ?: "unknown"
            val mount = listOf("mounted", "not mounted").singleOrNull { "$root: $it" in lines }
            val first = components.flatMap { listOf("cannot traverse before $it", "unseen at $it") }
                .singleOrNull { "$root: $it" in lines }
            "${root.substringAfterLast('/')}: $state" + (mount?.let { " ($it)" } ?: "") + (first?.let { ", $it" } ?: "")
        }
        val files = lines.count { it.trim().endsWith(".mbn") }
        val status = if (result.code == -1) "timeout" else "exit ${result.code}"
        val ns = listOf("same as init", "different from init").singleOrNull { "mount namespace: $it" in lines } ?: "unknown"
        return "listing: $status, $files MBN lines, ${states.joinToString()}; mount namespace: $ns"
    }

    /** 每次讀卡只用一個來源。從分割區取出的卡片保留在這次操作的記憶體裡。 */
    class Catalog(
        val source: String,
        private val paths: Map<String, String>,
        private val listingIssue: String? = null,
        private val load: (Collection<String>) -> Map<String, ByteArray>,
    ) {
        val keys get() = paths.keys
        val diagnostic get() = "$source (${keys.size} cards)" + (listingIssue?.let { "; $it" } ?: "")
        fun card(id: String): ByteArray {
            val path = paths[id] ?: throw StudioError(StudioError.Kind.CARD_FILE_MISSING, id)
            return load(listOf(path)).getValue(path)
        }

        fun all(): Map<String, ByteArray> {
            val files = load(paths.values)
            return paths.mapValues { files.getValue(it.value) }
        }
    }

    fun list(): Catalog = catalog(RootShell.run(listingScript, 30_000)) { ModemPartition.read() }

    internal fun catalog(result: RootShell.Result, partition: () -> ModemPartition.Cards): Catalog {
        val cards = RfCardPhone.parseListing(result.out)
        if (cards.isEmpty()) {
            val issue = listingFailure(result)
            try {
                val from = partition()
                val paths = RfCardPhone.pick(from.files)
                check(paths.isNotEmpty())
                return Catalog(from.partition, paths, issue) { from.files }
            } catch (failure: Exception) {
                val reason = when (failure) {
                    is ModemPartition.Failure -> failure.message
                    is java.io.IOException -> "modem partition unavailable"
                    else -> "modem card selection failed"
                }
                throw StudioError(StudioError.Kind.NO_CARD_FILES, "$issue; $reason", failure)
            }
        }
        val several = cards.values.filter { it.size > 1 }.flatten()
        val variants = if (several.isEmpty()) emptyMap() else read(several)
        val paths = cards.mapValues { (_, paths) -> if (paths.size == 1) paths[0] else RfCardPhone.pickVersion(paths.associateWith { variants.getValue(it) }) }
        return Catalog("mounted firmware", paths, load = ::read)
    }

    /** The phone's legacy RF cards (SM8650): card id → path; empty when it has none. Blocking; root. */
    fun listLegacy(): Map<String, String> =
        RfCardPhone.parseLegacyListing(RootShell.run(RfCardPhone.legacyListScript(), 30_000).out)

    /** Reads the MBNs at [paths] (from [list] or [listLegacy]): path → bytes. Blocking; root. */
    fun read(paths: Collection<String>): Map<String, ByteArray> {
        if (paths.isEmpty()) return emptyMap()
        val result = RootShell.run(RfCardPhone.readScript(paths), 120_000)
        val read = RfCardPhone.parseDump(result.out)
        val missing = paths.filter { it !in read }
        if (missing.isNotEmpty()) throw StudioError(StudioError.Kind.NO_CARD_FILES, missing.joinToString(", ") { it.substringAfterLast('/') })
        return read
    }
}
