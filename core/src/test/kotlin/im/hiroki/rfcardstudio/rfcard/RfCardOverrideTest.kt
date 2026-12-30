package im.hiroki.rfcardstudio.rfcard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class RfCardOverrideTest {
    private val paths = RfCardPhone.DatPaths("0542")

    /** A modem file system in memory; [corrupt] changes what a path reads back, [failWrite] refuses a path. */
    private class FakeFiles(var corrupt: String? = null, var failWrite: String? = null) : RfCardOverride.Files {
        val files = LinkedHashMap<String, ByteArray>()
        val log = mutableListOf<String>()

        override fun write(path: String, content: ByteArray) {
            log += "write $path"
            if (path == failWrite) throw IOException("refused")
            files[path] = content.copyOf()
        }

        override fun read(path: String, max: Int): ByteArray? {
            log += "read $path"
            val content = files[path] ?: return null
            return if (path == corrupt) content.copyOf(content.size - 1) else content.copyOf(minOf(max, content.size))
        }

        override fun remove(path: String) {
            log += "remove $path"
            files.remove(path)
        }
    }

    private val res = byteArrayOf(7, 1, 2, 3)
    private val cmn = byteArrayOf(7, 4, 5)

    @Test
    fun bothFilesAreWrittenAndReadBack() {
        val fake = FakeFiles()
        RfCardOverride(fake).write(paths, res, cmn)
        assertArrayEquals(res, fake.files["/rfc/0542_0_res.dat"])
        assertArrayEquals(cmn, fake.files["/rfc/0542_0_cmn.dat"])
        assertEquals(
            listOf("write /rfc/0542_0_res.dat", "write /rfc/0542_0_cmn.dat", "read /rfc/0542_0_res.dat", "read /rfc/0542_0_cmn.dat"),
            fake.log,
        )
    }

    @Test
    fun aDoubleZeroWriteAndCleanupLeaveTheOtherPairAlone() {
        val fake = FakeFiles()
        val override = RfCardOverride(fake)
        val other = RfCardPhone.DatPaths("0542", doubleZero = true)
        override.write(paths, res, cmn)
        override.write(other, res, cmn)
        assertArrayEquals(res, fake.files["/rfc/0542_0_0_res.dat"])
        assertArrayEquals(cmn, fake.files["/rfc/0542_0_0_cmn.dat"])
        override.remove(other)
        assertEquals(setOf(paths.res, paths.cmn), fake.files.keys)
        fake.corrupt = other.cmn
        org.junit.Assert.assertThrows(RfCardOverride.Failed::class.java) { override.write(other, res, cmn) }
        assertEquals(setOf(paths.res, paths.cmn), fake.files.keys)
    }

    @Test
    fun aReadBackThatDiffersRemovesBoth() {
        val fake = FakeFiles(corrupt = "/rfc/0542_0_cmn.dat")
        try {
            RfCardOverride(fake).write(paths, res, cmn)
            fail("expected the read-back to fail")
        } catch (failure: IOException) {
            assertTrue(failure.message, "reads back different" in failure.message!!)
            assertTrue(failure.message, "nothing was left written" in failure.message!!)
        }
        assertTrue(fake.files.isEmpty())
    }

    @Test
    fun aFailedSecondWriteRemovesTheFirst() {
        val fake = FakeFiles(failWrite = "/rfc/0542_0_cmn.dat")
        try {
            RfCardOverride(fake).write(paths, res, cmn)
            fail("expected the write to fail")
        } catch (failure: IOException) {
            assertTrue(failure.message, failure.message!!.startsWith("refused"))
        }
        assertTrue(fake.files.isEmpty())
    }

    @Test
    fun removeTakesBothAway() {
        val fake = FakeFiles()
        val override = RfCardOverride(fake)
        override.write(paths, res, cmn)
        override.remove(paths)
        assertTrue(fake.files.isEmpty())
    }
}
