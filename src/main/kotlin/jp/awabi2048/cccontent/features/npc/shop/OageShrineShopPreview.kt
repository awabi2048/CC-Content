package jp.awabi2048.cccontent.features.npc.shop

/** Select explicitly, without touching the shared clock or purchase state. */
object OageShrineShopPreview {
    data class Target(
        val tab: OageShrineShopTabDefinition,
        val seasonId: String,
        val label: String,
        val months: Set<Int>,
        val items: List<OageShrineShopItemDefinition>
    )

    fun targets(tabs: List<OageShrineShopTabDefinition>): Map<String, List<String>> =
        tabs.associate { it.tabId to if (it.seasons.isEmpty()) listOf("default") else it.seasons.map { s -> s.id } }

    fun select(tabs: List<OageShrineShopTabDefinition>, tabId: String, seasonId: String): Target {
        val tab = requireNotNull(tabs.firstOrNull { it.tabId == tabId }) { "未定義のタブです: $tabId" }
        if (tab.seasons.isEmpty()) {
            require(seasonId == "default") { "常設タブの季節IDには default を指定してください" }
            return Target(tab, seasonId, tab.displayName, emptySet(), tab.items)
        }
        val season = requireNotNull(tab.seasons.firstOrNull { it.id == seasonId }) { "未定義の季節IDです: $seasonId (候補: ${tab.seasons.joinToString { it.id }})" }
        val label = tab.displayName + "[${season.displayName?.takeIf { it.isNotBlank() } ?: season.id}]"
        return Target(tab, seasonId, label, season.months, season.items)
    }
}
