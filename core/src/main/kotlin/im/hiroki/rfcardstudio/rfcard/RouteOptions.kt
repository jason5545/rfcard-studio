package im.hiroki.rfcardstudio.rfcard

/** Android 和電腦版共用。儲存使用者的選擇，只有實際產生路由時才套用相依條件。 */
data class RouteOptions(
    val ltePairs: Boolean = true,
    val cmnSynthesis: Boolean = true,
    val endcExpansion: Boolean = true,
) {
    val useCmn get() = ltePairs && cmnSynthesis
    fun useEndcExpansion(endc: Boolean) = endc && useCmn && endcExpansion

    fun save(put: (String, Boolean) -> Unit) {
        put(LTE, ltePairs)
        put(CMN, cmnSynthesis)
        put(ENDC, endcExpansion)
    }

    companion object {
        // 沿用 lab.4 的設定鍵，升級時保留明確關閉的選項。
        private const val LTE = "lte_pair_trial"
        private const val CMN = "cmn_trial"
        private const val ENDC = "endc_trial"

        fun load(get: (String, Boolean) -> Boolean): RouteOptions {
            val defaults = RouteOptions()
            return RouteOptions(get(LTE, defaults.ltePairs), get(CMN, defaults.cmnSynthesis), get(ENDC, defaults.endcExpansion))
        }
    }
}
