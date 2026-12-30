package im.hiroki.rfcardstudio.modem

import im.hiroki.rfcardstudio.firmware.FatImage
import im.hiroki.rfcardstudio.firmware.OtaError
import im.hiroki.rfcardstudio.rfcard.RfCardPhone
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** 掛載目錄裡找不到卡時，從使用中插槽的唯讀韌體取得同一份 MBN。 */
internal object ModemPartition {
    private const val BLOCK = 512

    // 只選開機中的 modem。插槽不明或分割區不存在就停，不猜另一槽。
    // 同一個 su 讀完 FAT、目錄及卡片。每筆請求只有區塊起點及數量，輸出一行，短讀也能辨認。
    internal val script = """
        exec 2>/dev/null
        case "$(getprop ro.boot.slot_suffix)" in
            _a) part=modem_a ;;
            _b) part=modem_b ;;
            *) echo unknown-slot; exit 1 ;;
        esac
        dev=/dev/block/by-name/${'$'}part
        [ -b "${'$'}dev" ] || dev=/dev/block/bootdevice/by-name/${'$'}part
        [ -b "${'$'}dev" ] || { echo "${'$'}part unseen"; exit 1; }
        ( : < "${'$'}dev" ) || { echo "${'$'}part open failed"; exit 1; }
        echo "${'$'}part"
        while read -r start blocks; do
            dd if="${'$'}dev" bs=$BLOCK skip="${'$'}start" count="${'$'}blocks" | base64 | tr -d '\r\n'
            echo
        done
    """.trimIndent()

    class Cards(val partition: String, val files: Map<String, ByteArray>)
    class Failure(detail: String, cause: Throwable? = null) : IOException(detail, cause)

    fun read(): Cards = read(ProcessBuilder("su", "-c", script).start())

    internal fun read(process: Process, timeoutMs: Long = 45_000): Cards {
        val task = FutureTask { readCards(process) }
        thread(isDaemon = true, name = "RF card FAT") { task.run() }
        try {
            return task.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            throw Failure("modem partition timeout")
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        } finally {
            // 即使 App 不能對 root 行程送出訊號，也讓正在等下一筆請求的 shell 讀到 EOF。
            runCatching { process.outputStream.close() }
            process.destroy()
            if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly()
        }
    }

    private fun readCards(process: Process): Cards {
        val input = process.inputStream.bufferedReader(Charsets.US_ASCII)
        val output = process.outputStream.bufferedWriter(Charsets.US_ASCII)
        val part = when (val line = input.readLine()) {
            "modem_a", "modem_b" -> line
            "unknown-slot", "modem_a unseen", "modem_b unseen", "modem_a open failed", "modem_b open failed" -> throw Failure(line)
            else -> throw Failure("modem partition unavailable")
        }
        var stage = "FAT"
        var budget = 64L * 1024 * 1024
        try {
            val fat = FatImage { offset, count ->
                check(offset >= 0 && offset % BLOCK == 0L && count in 1..16 * 1024 * 1024)
                val blocks = (count + BLOCK - 1) / BLOCK
                budget -= blocks * BLOCK
                check(budget >= 0)
                output.write("${offset / BLOCK} $blocks\n")
                output.flush()
                val bytes = Base64.getDecoder().decode(input.readLine() ?: throw IOException())
                if (bytes.size != blocks * BLOCK) throw IOException()
                if (bytes.size == count) bytes else bytes.copyOf(count)
            }
            stage = "RF directory"
            val entries = fat.list(RfCardPhone.CARD_DIR).orEmpty()
                .filter { !it.directory && '/' !in it.name && RfCardPhone.cardOf(it.name) != null }
            if (entries.isEmpty()) throw OtaError("no RF cards")
            stage = "MBN"
            val files = LinkedHashMap<String, ByteArray>()
            for (entry in entries) {
                check(entry.name !in files && entry.size > 0)
                files[entry.name] = fat.readFile(entry)
            }
            return Cards(part, files)
        } catch (failure: Exception) {
            // 報告不包含 shell 輸出、分割區內容或來自目錄的任意文字。
            val reason = if (failure is OtaError) "invalid or missing" else "read failed"
            throw Failure("$part $stage $reason", failure)
        }
    }
}
