package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.shop.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShrineShopPreviewTest {
    private fun item(id: String) = OageShrineShopItemDefinition(id, 20.0, null, null, "hdb=1", null, HeadDatabaseShopItemSource("1"))
    private val winter = OageShrineShopSeason("winter", setOf(1, 2), listOf(item("snow"), item("penguin")), "冬")
    private val summer = OageShrineShopSeason("summer", setOf(7, 8), listOf(item("shell")), "夏")
    private fun tab() = OageShrineShopTabDefinition("seasonal_head", 1, null, emptyList(), displayName = "季節のヘッド", seasons = listOf(winter, summer))
    @Test fun previewSelectsExactGroupWithoutCurrentMonthAndPreservesWrittenOrder() {
        val t = tab()
        val result = OageShrineShopPreview.select(listOf(t), "seasonal_head", "winter")
        assertEquals(listOf("snow", "penguin"), result.items.map { it.goodsId })
        assertEquals("季節のヘッド[冬]", result.label)
        assertEquals(setOf(1, 2), result.months)
        assertEquals(listOf("shell"), t.activeItems(7).map { it.goodsId })
    }
    @Test fun explicitPreviewCanInspectConflictingGroupWithoutEnablingNormalSales() {
        val t = tab().copy(blockedMonths = setOf(1))
        assertEquals(2, OageShrineShopPreview.select(listOf(t), "seasonal_head", "winter").items.size)
        assertTrue(t.hasConflict(1))
        assertTrue(t.activeItems(1).isEmpty())
    }
    @Test fun fixedTabUsesDefaultAndRetainsItsOwnItems() {
        val t = tab().copy(tabId = "regular", seasons = emptyList(), items = listOf(item("regular")))
        assertEquals(listOf("regular"), OageShrineShopPreview.select(listOf(t), "regular", "default").items.map { it.goodsId })
        assertThrows(IllegalArgumentException::class.java) { OageShrineShopPreview.select(listOf(t), "regular", "winter") }
    }
    @Test fun undefinedTabAndSeasonAreRejectedRatherThanFallingBackToLiveShop() {
        assertThrows(IllegalArgumentException::class.java) { OageShrineShopPreview.select(listOf(tab()), "bad", "winter") }
        assertThrows(IllegalArgumentException::class.java) { OageShrineShopPreview.select(listOf(tab()), "seasonal_head", "bad") }
    }
    @Test fun completionsUseConfiguredIdentifiersInWrittenOrder() {
        val regular = tab().copy(tabId = "regular", seasons = emptyList())
        val result = OageShrineShopPreview.targets(listOf(tab(), regular))
        assertEquals(listOf("seasonal_head", "regular"), result.keys.toList())
        assertEquals(listOf("winter", "summer"), result["seasonal_head"])
        assertEquals(listOf("default"), result["regular"])
    }
}
