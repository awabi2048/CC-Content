package jp.awabi2048.cccontent.features.npc.shop

import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

data class OageShrineShopTabDefinition(
    val tabId: String,
    val purchaseLimitDaily: Int?,
    val purchaseLimitWeekly: Int?,
    val items: List<OageShrineShopItemDefinition>,
    val purchaseLimitYearly: Int? = null,
    val displayName: String = tabId,
    val seasons: List<OageShrineShopSeason> = emptyList(),
    val blockedMonths: Set<Int> = emptySet(),
    val dailyRotation: Boolean = false
) {
    fun activeItems(month: Int): List<OageShrineShopItemDefinition> =
        if (hasConflict(month)) emptyList() else if (seasons.isEmpty()) items else seasons.singleOrNull { month in it.months }?.items.orEmpty()

    fun hasConflict(month: Int): Boolean = month in blockedMonths || seasons.count { month in it.months } > 1

    fun displayNameForMonth(month: Int): String {
        val seasonName = if (hasConflict(month)) null else seasons.singleOrNull { month in it.months }?.displayName
        return displayName + (seasonName?.takeIf { it.isNotBlank() }?.let { "[$it]" } ?: "")
    }
}

data class OageShrineShopSeason(
    val id: String,
    val months: Set<Int>,
    val items: List<OageShrineShopItemDefinition>,
    val displayName: String? = null
)

data class OageShrineShopItemDefinition(
    val goodsId: String,
    val price: Double,
    val purchaseLimitDaily: Int?,
    val purchaseLimitWeekly: Int?,
    val itemId: String,
    val displayNameOverride: String?,
    val source: OageShrineShopItemSource,
    val purchaseLimitYearly: Int? = null,
    val seasonId: String = "default",
    val lore: List<String>? = null
)

sealed interface OageShrineShopItemSource {
    fun resolve(plugin: org.bukkit.plugin.java.JavaPlugin, player: Player?): ItemStack?
}

data class HeadDatabaseShopItemSource(
    val hdbId: String
) : OageShrineShopItemSource {
    override fun resolve(plugin: org.bukkit.plugin.java.JavaPlugin, player: Player?): ItemStack? {
        return jp.awabi2048.cccontent.items.misc.HeadDatabaseBridge.getHead(plugin, hdbId)
    }
}

data class CustomItemShopItemSource(
    val rawId: String
) : OageShrineShopItemSource {
    override fun resolve(plugin: org.bukkit.plugin.java.JavaPlugin, player: Player?): ItemStack? {
        val exact = jp.awabi2048.cccontent.items.CustomItemManager.createItemForPlayer(rawId, player, 1)
        if (exact != null) {
            return exact
        }

        val matches = jp.awabi2048.cccontent.items.CustomItemManager.getAllItemIds()
            .filter { it == rawId || it.endsWith(".$rawId") }

        val fullId = matches.singleOrNull() ?: return null
        return jp.awabi2048.cccontent.items.CustomItemManager.createItemForPlayer(fullId, player, 1)
    }
}

data class OageShrineShopResolvedItem(
    val tab: OageShrineShopTabDefinition,
    val item: OageShrineShopItemDefinition,
    val purchaseItem: ItemStack,
    val previewItem: ItemStack,
    val displayName: String,
    val sourceLore: List<String>
)
