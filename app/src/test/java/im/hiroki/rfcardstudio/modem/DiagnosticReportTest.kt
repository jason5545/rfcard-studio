package im.hiroki.rfcardstudio.modem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportTest {
    /** Rows of the OnePlus 13's stamp.db as grep prints them (2026-12-18), out of order as the file has them. */
    private val rows = """
        179757599094220261218CPH2653_11.F.94_2940_20260914125914053700{"ModemEvent":"modem_failure","ModemReason":"fid:4058079021;cause:rfdevice_fem_data.cpp:637:[FEM] Autoport: tech 8, band 44, bw 3 has no matching settings","swVer":"CPH2653_11.F.94_2940_202609141259","IsScreenOn":"1"}
        179757245469020261218CPH2653_11.F.94_2940_20260914125913053700{"ModemEvent":"modem_failure","ModemReason":"fid:3146290497;cause:err_inject_crash.c:416:Crash injected via Diag","swVer":"CPH2653_11.F.94_2940_202609141259","IsScreenOn":"1"}
        179751122208520261217CPH2653_11.F.94_2940_20260914125920053700{"ModemEvent":"modem_failure","ModemReason":"fid:268873641;cause:rf_nr5g_scout_cfg.c:1287:Assertion (req_cfg_p->is_active == FALSE) failed. slot 0xe28c5688 already taken (phys_path_p 0xe3e99c98 rfm_dev 12) (see all args at RF\/RFA_COMMON qtrace)","swVer":"CPH2653_11.F.94_2940_202609141259","IsScreenOn":"1"}
        not a row
    """.trimIndent()

    @Test
    fun readsOplusRecordInOrderOfTime() {
        val past = DiagnosticReport.parseHistory(rows).events
        assertEquals(listOf(1797511222085, 1797572454690, 1797575990942), past.map { it.at })
        assertEquals("rf_nr5g_scout_cfg.c:1287:Assertion (req_cfg_p->is_active == FALSE) failed. slot 0xe28c5688 already taken (phys_path_p 0xe3e99c98 rfm_dev 12) (see all args at RF/RFA_COMMON qtrace)", past[0].reason)
        assertTrue(past[1].injected)
        assertEquals("rfdevice_fem_data.cpp:637:[FEM] Autoport: tech 8, band 44, bw 3 has no matching settings", past[2].reason)
        assertEquals(emptyList<DiagnosticReport.Past>(), DiagnosticReport.parseHistory("").events)
    }

    private fun event(header: String, firmware: String = "RMX8899_17.0.2.300") =
        """$header${firmware}15053700{"ModemReason":"fid:42;cause:lte_rrc_cre.c:3892:RLF"}"""

    @Test
    fun findsTheTimestampAfterDigitsFromTheDatabase() {
        // 模擬 grep 連同前方的 3 一起讀出。直接取開頭 13 位會得到 2070 年。
        val header = "1795439116789" + "20261123"
        for (prefix in listOf("", "3", "017", "1797575990942")) {
            val past = DiagnosticReport.parseHistory(rows + "\n" + event(prefix + header, "123_RMX8899")).events
            assertEquals(listOf(1795439116789L, 1797511222085L, 1797572454690L, 1797575990942L), past.map { it.at })
            assertEquals("lte_rrc_cre.c:3892:RLF", past.first().reason)
        }
    }

    @Test
    fun usesTheRecordedDayEvenWhenTheTimeZoneHasChanged() {
        // UTC+14 的元旦零時及 UTC−12 的跨年夜，儲存報告時可能已經換了時區。
        val east = event("31798711200000" + "20270101")
        val west = event("1798804799000" + "20261231")
        assertEquals(listOf(1798711200000L, 1798804799000L), DiagnosticReport.parseHistory("$west\n$east").events.map { it.at })
    }

    @Test
    fun takesTheDateNearestTheCrashWhenGrepIncludesAnotherRow() {
        val earlier = "1795439116789" + "20261123"
        val later = "1797575990942" + "20261218"
        for (prefix in listOf(earlier, earlier + "ABC15000001|3", later)) {
            val history = DiagnosticReport.parseHistory(event(prefix + later))
            assertEquals(1797575990942L, history.events.single().at)
            assertEquals(0, history.undated)
        }
    }

    @Test
    fun countsUnreadableDatesWithoutBorrowingAnEarlierDate() {
        val bad = listOf(
            event("31795439116789" + "20701003"),
            event("1795439116789" + "20260230"), event("1795439116789" + "202611"),
            event("179543911678920261123ABC15000001|179757599094220261300"),
        )
        val history = DiagnosticReport.parseHistory((bad + rows).joinToString("\n"))
        assertEquals(listOf(1797511222085L, 1797572454690L, 1797575990942L), history.events.map { it.at })
        assertEquals(4, history.undated)
        assertTrue(history.lines().last().endsWith(": 4"))
        val onlyBad = DiagnosticReport.parseHistory(bad.first()).lines()
        assertTrue(onlyBad.single().contains("unreadable timestamps"))
    }

    @Test
    fun duplicateDatabaseRowsDoNotDisplaceOtherCrashesFromTheLastForty() {
        val entries = (0..40).map { event("${1795439116789L + it}20261123").replace("RLF", "RLF $it") }
        val history = DiagnosticReport.parseHistory((entries.reversed() + entries.last()).joinToString("\n"))
        assertEquals(41, history.events.size)
        val lines = history.lines()
        assertEquals(40, lines.size)
        assertTrue(lines.first().endsWith("RLF 1"))
        assertTrue(lines.last().endsWith("RLF 40"))
    }

    /** Bands and channels are kept, by slot and field; the cell's identity and what follows the slots are not. */
    @Test
    fun keepsBandsAndChannelsOnly() {
        val dump = listOf(
            "last known state:",
            "  Phone Id=0",
            "    mCallState=0",
            "    mServiceState={mVoiceRegState=0(IN_SERVICE), mChannelNumber=504990, mCellBandwidths=[100000], mOperatorAlphaLong=X, accessNetworkTechnology=NR, mCellIdentity=CellIdentityNr:{ mPci = 370 mTac = 12345 mNrArfcn = 504990 mBands = [41] mMcc = 460 mMnc = 00 mNci = 123456789}, nrState=NONE, isUsingCarrierAggregation=true}",
            "    mCellIdentity=CellIdentityNr:{ mPci = 370 mTac = 12345 mNrArfcn = 504990 mBands = [41] mNci = 123456789}",
            "  Phone Id=1",
            "    mServiceState={mVoiceRegState=1(OUT_OF_SERVICE), mChannelNumber=-1, mCellBandwidths=[]}",
            "  local logs:",
            "    mServiceState={mChannelNumber=1275, mCellBandwidths=[15000]}",
        ).joinToString("\n")
        assertEquals(
            listOf(
                "SIM slot 0",
                "  mServiceState: mChannelNumber=504990 mCellBandwidths=[100000] accessNetworkTechnology=NR mNrArfcn=504990 mBands=[41] nrState=NONE isUsingCarrierAggregation=true",
                "  mCellIdentity: mNrArfcn=504990 mBands=[41]",
                "SIM slot 1",
                "  mServiceState: mChannelNumber=-1 mCellBandwidths=[]",
            ),
            DiagnosticReport.parseRadio(dump),
        )
    }
}
