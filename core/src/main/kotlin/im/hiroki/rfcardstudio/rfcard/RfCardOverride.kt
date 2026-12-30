package im.hiroki.rfcardstudio.rfcard

import java.io.IOException

/**
 * Writes or removes the EFS override of an RF card at the two paths named in its MBN, both in
 * the EFS layout ([RfCardMbn.toEfs]). The modem reads the override only when both files are there (qcom-rfcard-efs-
 * override docs/findings.md §2: res alone was ignored), so a pair is written whole or not left behind: a failed
 * write or a read-back that differs removes what was written.
 */
class RfCardOverride(private val files: Files) {

    /** The modem file system as the override needs it ([im.hiroki.rfcardstudio.modem.ModemHelper]). */
    interface Files {
        fun write(path: String, content: ByteArray)
        /** Up to [max] bytes of [path]; null when there is no such file. */
        fun read(path: String, max: Int): ByteArray?
        fun remove(path: String)
    }

    /** A write that failed; [leftovers] are the files that could not be removed again. */
    class Failed(message: String, val leftovers: List<String>, cause: Throwable) : IOException(message, cause)

    /**
     * Writes [res] then [cmn] at [paths] and reads both back. Throws [Failed] when a write fails or a file reads
     * back different; what was written is removed first (best effort; the removal's own failure is added).
     */
    fun write(paths: RfCardPhone.DatPaths, res: ByteArray, cmn: ByteArray) {
        val pair = listOf(paths.res to res, paths.cmn to cmn)
        val written = mutableListOf<String>()
        try {
            for ((path, content) in pair) {
                written += path
                files.write(path, content)
            }
            for ((path, content) in pair) {
                val back = files.read(path, content.size + 1)
                    ?: throw IOException("$path is not there after the write")
                if (!back.contentEquals(content)) {
                    throw IOException("$path reads back different (${back.size} B, wrote ${content.size} B)")
                }
            }
        } catch (failure: Exception) {
            val leftovers = written.mapNotNull { path -> runCatching { files.remove(path) }.exceptionOrNull()?.let { path } }
            val note = if (leftovers.isEmpty()) "; nothing was left written" else "; could not remove ${leftovers.joinToString()}"
            throw Failed((failure.message ?: failure.javaClass.simpleName) + note, leftovers, failure)
        }
    }

    /** Removes both files at [paths]; a file that is not there is fine. */
    fun remove(paths: RfCardPhone.DatPaths) {
        files.remove(paths.res)
        files.remove(paths.cmn)
    }
}
