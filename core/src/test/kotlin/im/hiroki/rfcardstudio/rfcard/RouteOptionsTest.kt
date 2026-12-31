package im.hiroki.rfcardstudio.rfcard

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteOptionsTest {
    @Test
    fun defaultsMatchLab4AndKeepExplicitChoices() {
        val prefs = mutableMapOf<String, Boolean>()
        fun load() = RouteOptions.load { key, default -> prefs[key] ?: default }
        assertEquals(RouteOptions(true, true, true), load())
        prefs["cmn_trial"] = false
        assertEquals(RouteOptions(true, false, true), load())
        for (mask in 0..7) {
            val route = RouteOptions(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0)
            route.save { key, value -> prefs[key] = value }
            assertEquals(setOf("lte_pair_trial", "cmn_trial", "endc_trial"), prefs.keys)
            assertEquals(route, load())
            assertEquals(mask and 3 == 3, load().useCmn)
            assertEquals(mask == 7, load().useEndcExpansion(true))
            assertEquals(false, load().useEndcExpansion(false))
        }
    }
}
