package im.hiroki.rfcardstudio.modem

import im.hiroki.rfcardstudio.rfcard.RfCardPhone

/** The phone's RF card MBNs, read as root ([RfCardPhone] says where they are and which of a card's versions counts). */
internal object PhoneCards {

    // 和列出卡片用同一個 su。只記錄兩個已知目錄的狀態，避免把 shell 的任意輸出寫進報告。
    internal val listingScript = RfCardPhone.FIRMWARE_ROOTS.joinToString("\n") { root ->
        val dir = "$root/${RfCardPhone.CARD_DIR}"
        """
            if [ ! -d '$root' ]; then echo '$root: root unseen'
            elif [ ! -d '$dir' ]; then echo '$root: rf unseen'
            elif [ ! -r '$dir' ] || [ ! -x '$dir' ]; then echo '$root: rf inaccessible'
            else echo '$root: rf visible'
            fi
        """.trimIndent()
    } + "\n" + RfCardPhone.cardListScript()

    internal fun listingFailure(result: RootShell.Result): String {
        val lines = result.out.lines()
        val states = RfCardPhone.FIRMWARE_ROOTS.map { root ->
            val state = listOf("root unseen", "rf unseen", "rf inaccessible", "rf visible")
                .singleOrNull { "$root: $it" in lines } ?: "unknown"
            "${root.substringAfterLast('/')}: $state"
        }
        val files = lines.count { it.trim().endsWith(".mbn") }
        val status = if (result.code == -1) "timeout" else "exit ${result.code}"
        return "listing: $status, $files MBN lines, ${states.joinToString()}"
    }

    /** The phone's RF card MBNs: card id → path, the version in use where a card has several. Blocking; root. */
    fun list(): Map<String, String> {
        val result = RootShell.run(listingScript, 30_000)
        val cards = RfCardPhone.parseListing(result.out)
        if (cards.isEmpty()) throw StudioError(StudioError.Kind.NO_CARD_FILES, listingFailure(result))
        val several = cards.values.filter { it.size > 1 }.flatten()
        val read = if (several.isEmpty()) emptyMap() else read(several)
        return cards.mapValues { (_, paths) -> if (paths.size == 1) paths[0] else RfCardPhone.pickVersion(paths.associateWith { read.getValue(it) }) }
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
