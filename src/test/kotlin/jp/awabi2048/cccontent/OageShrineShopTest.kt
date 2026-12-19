package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.shop.*
import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID
import java.lang.reflect.Proxy
import org.bukkit.inventory.meta.ItemMeta
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.text.format.NamedTextColor

class OageShrineShopTest {
    @TempDir lateinit var directory: Path
    private val player = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private fun parse(source: String) = OageShrineShopConfig.parse(source.trimIndent(), "config/npc/oage_shrine.yml")
    private fun validItems() = """
        tabs:
          seasonal_head:
            purchase_limit_daily: 2
            items:
              sakura:
                price: 20
                item_id: hdb=1
              '3':
                price: 30
                item_id: hdb=2
              snowman:
                price: 40
                item_id: hdb=3
    """.trimIndent()
    private fun tab(id: String = "seasonal_head", daily: Int? = 5, weekly: Int? = null, yearly: Int? = null) =
        OageShrineShopTabDefinition(id, daily, weekly, emptyList(), yearly)
    private fun item(id: String = "1", season: String = "default", annual: Int? = 3, daily: Int? = null) =
        OageShrineShopItemDefinition(id, 20.0, daily, null, "hdb=1", null, HeadDatabaseShopItemSource("1"), annual, season)
    private fun state(date: () -> LocalDate) = OageShrineShopState(directory.resolve("oage_shrine_shop.yml").toFile(), date).also { it.reload() }

    @Test fun arbitraryIdsAndWrittenOrderArePreserved() {
        val r = parse(validItems())
        assertTrue(r.errors.isEmpty(), r.errors.toString())
        assertEquals(listOf("sakura", "3", "snowman"), r.data!!.tabs[0].items.map { it.goodsId })
    }
    @Test fun configuredNameAndLoreAreAppliedToDeliveredMetadata() {
        val calls = mutableMapOf<String, Any?>()
        val meta = Proxy.newProxyInstance(ItemMeta::class.java.classLoader, arrayOf(ItemMeta::class.java)) { _, method, args ->
            if (method.parameterCount == 1) calls[method.name] = args!![0]
            null
        } as ItemMeta
        OageShrineShopItemAppearance.apply(meta, item().copy(displayNameOverride = "&b冬のヘッド", lore = listOf("&e説明文")))
        val name = calls["displayName"] as Component
        assertEquals("冬のヘッド", PlainTextComponentSerializer.plainText().serialize(name))
        assertEquals(NamedTextColor.AQUA, name.color())
        val lore = calls["lore"] as List<*>
        assertEquals("説明文", PlainTextComponentSerializer.plainText().serialize(lore.single() as Component))
        assertEquals(setOf("displayName", "lore"), calls.keys)
    }
    @Test fun missingAndBlankAppearanceLeaveOriginalMetadataUntouched() {
        val calls = mutableListOf<String>()
        val meta = Proxy.newProxyInstance(ItemMeta::class.java.classLoader, arrayOf(ItemMeta::class.java)) { _, method, _ -> calls += method.name; null } as ItemMeta
        OageShrineShopItemAppearance.apply(meta, item())
        OageShrineShopItemAppearance.apply(meta, item().copy(displayNameOverride = " ", lore = emptyList()))
        OageShrineShopItemAppearance.apply(meta, item().copy(displayNameOverride = "", lore = listOf("", " ")))
        assertTrue(calls.isEmpty(), calls.toString())
    }
    @Test fun emptyYamlAppearanceIsNotSupplementedWithDefaults() {
        val r = parse(validItems().replace("price: 20", "name:\n        lore:\n        price: 20"))
        assertTrue(r.errors.isEmpty(), r.errors.toString())
        val x = r.data!!.tabs.single().items.first()
        assertNull(x.displayNameOverride)
        assertNull(x.lore)
    }
    @Test fun seasonalDisplayNameFollowsTabNameOnlyForUnambiguousCurrentSeason() {
        val s = OageShrineShopSeason("winter", setOf(12, 1, 2), listOf(item()), "冬")
        val t = tab().copy(displayName = "季節のヘッド", seasons = listOf(s))
        assertEquals("季節のヘッド[冬]", t.displayNameForMonth(12))
        assertEquals("季節のヘッド", t.displayNameForMonth(6))
        assertEquals("季節のヘッド", t.copy(blockedMonths = setOf(12)).displayNameForMonth(12))
        assertEquals("季節のヘッド", t.copy(seasons = listOf(s.copy(displayName = null))).displayNameForMonth(12))
    }
    @Test fun seasonalAndProductNamesAreLoadedFromTheirOwnFields() {
        val result = parse(seasonal().replace("arbitrary_name:", "arbitrary_name:\n        display_name: 冬").replace("price: 20", "name: '&bヘッド名'\n            price: 20"))
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        val t = result.data!!.tabs.single()
        assertEquals("heads[冬]", t.displayNameForMonth(1))
        assertEquals("&bヘッド名", t.activeItems(1).single().displayNameOverride)
    }
    @Test fun todayRemainingCombinesProductAndPageLimits() {
        val s = state { LocalDate.of(2026, 12, 4) }
        val t = tab(daily = 2); val x = item(annual = 5, daily = 3)
        assertEquals(2, s.remainingToday(player, t, x))
        s.recordPurchase(player, t, x)
        assertEquals(1, s.remainingToday(player, t, x))
        assertEquals(4, s.remainingYearlyItem(player, t, x))
        s.recordPurchase(player, t, item("other"))
        assertEquals(0, s.remainingToday(player, t, x))
    }
    @Test fun distributedExampleAndDefaultsAreValid() {
        for (path in listOf("examples/oage_shrine.yml", "src/main/resources/config/npc/oage_shrine.yml")) {
            val result = OageShrineShopConfig.inspect(Path.of(path))
            assertTrue(result.errors.isEmpty(), result.errors.toString())
            assertTrue(result.warnings.isEmpty(), result.warnings.toString())
        }
    }
    @Test fun duplicateYamlKeysIncludeFileAndBothLocations() {
        val r = parse(validItems().replace("snowman:", "sakura:"))
        assertNull(r.data)
        assertTrue(r.errors.any { it.contains("oage_shrine.yml:") && it.contains("最初の定義") && it.contains("sakura") }, r.errors.toString())
    }
    @Test fun duplicateProductsRejectEquivalentHdbPrefixes() {
        val r = parse(validItems().replace("hdb=2", "hdb:1"))
        assertTrue(r.errors.any { it.contains("同じページ内で商品") }, r.errors.toString())
    }
    @Test fun malformedYamlIncludesLocation() {
        val r = parse("tabs: [broken")
        assertNull(r.data)
        assertTrue(r.errors.single().contains("YAML書式エラー"))
    }
    @Test fun tooManyProductsAreRejectedInsteadOfTruncated() {
        val source = "tabs:\n  heads:\n    items:\n" + (1..15).joinToString("\n") { "      '$it':\n        price: 20\n        item_id: hdb=$it" }
        val r = parse(source)
        assertTrue(r.errors.any { it.contains("表示枠 (14)") }, r.errors.toString())
    }
    @Test fun tooManyTabsAreRejected() {
        val source = "tabs:\n" + (1..8).joinToString("\n") { "  tab$it:\n    items:\n      '1':\n        price: 20\n        item_id: hdb=1" }
        assertTrue(parse(source).errors.any { it.contains("表示枠 (7)") })
    }
    @Test fun badPriceLimitMonthAndUnknownFieldsHavePaths() {
        val r = parse("""
            tabs:
              heads:
                purchase_limit_daily: 0
                typo: 3
                seasons:
                  spring:
                    months: [13]
                    items:
                      a:
                        price: nope
                        item_id: hdb=1
        """)
        assertNull(r.data)
        for (key in listOf("purchase_limit_daily", "typo", "months", "price")) assertTrue(r.errors.any { it.contains(key) }, r.errors.toString())
    }
    private fun seasonal() = """
        tabs:
          heads:
            seasons:
              arbitrary_name:
                months: [1, 2]
                items:
                  a:
                    price: 20
                    item_id: hdb=1
                    lore: ['&bHello', 'World']
              another_name:
                months: [2, 3]
                items:
                  a:
                    price: 20
                    item_id: hdb=1
    """.trimIndent()
    @Test fun overlappingMonthsWarnAndOnlyBlockAffectedMonths() {
        val r = parse(seasonal())
        assertTrue(r.errors.isEmpty(), r.errors.toString())
        assertTrue(r.warnings.single().contains("2 月"))
        val t = r.data!!.tabs.single()
        assertEquals(1, t.activeItems(1).size)
        assertTrue(t.hasConflict(2))
        assertTrue(t.activeItems(2).isEmpty())
        assertFalse(t.hasConflict(3))
        assertTrue(t.activeItems(4).isEmpty())
        assertEquals(listOf("&bHello", "World"), t.activeItems(1).single().lore)
    }
    @Test fun duplicateMonthsWithinOneGroupAlsoBlockSales() {
        val r = parse(seasonal().replace("[1, 2]", "[1, 1]"))
        assertTrue(r.data!!.tabs.single().hasConflict(1))
    }
    @Test fun yamlAliasesAreRejectedWithoutRecursion() {
        val r = parse("tabs: &a {heads: *a}")
        assertFalse(r.errors.isEmpty())
    }
    @Test fun purchaseCountsAreIsolatedByTabAndYearlySharedByHead() {
        val s = state { LocalDate.of(2026, 12, 4) }
        val a = tab("a", 1); val b = tab("b", 1); val x = item()
        s.recordPurchase(player, a, x)
        assertEquals(PurchaseLimitState.TAB_DAILY_LIMIT, s.canPurchase(player, a, x))
        assertEquals(PurchaseLimitState.ALLOWED, s.canPurchase(player, b, x))
        assertEquals(2, s.remainingYearlyItem(player, a, item(season = "summer")))
        assertEquals(2, s.remainingYearlyItem(player, a, x))
    }
    @Test fun dailyWeeklyAndYearlyCountsUseTheirOwnPeriods() {
        var date = LocalDate.of(2026, 12, 4)
        val s = state { date }; val t = tab(daily = 1, weekly = 1); val x = item()
        s.recordPurchase(player, t, x)
        date = date.plusDays(1)
        assertEquals(1, s.remainingDailyTab(player, t))
        assertEquals(PurchaseLimitState.TAB_WEEKLY_LIMIT, s.canPurchase(player, t, x))
        date = LocalDate.of(2026, 12, 7)
        assertEquals(PurchaseLimitState.ALLOWED, s.canPurchase(player, t, x))
        assertEquals(2, s.remainingYearlyItem(player, t, x))
    }
    @Test fun newYearArchivesBeforeResetAndSurvivesRestart() {
        var date = LocalDate.of(2026, 12, 31)
        val s = state { date }; val t = tab(); val x = item(annual = 1)
        s.recordPurchase(player, t, x)
        val restarted = state { date }
        assertEquals(0, restarted.remainingYearlyItem(player, t, x))
        date = LocalDate.of(2027, 1, 1)
        assertEquals(1, restarted.remainingYearlyItem(player, t, x))
        val backups = directory.resolve("backups").toFile().listFiles()!!
        assertEquals(1, backups.size)
        val archive = YamlConfiguration.loadConfiguration(backups.single())
        assertEquals(2026, archive.getInt("year"))
        assertEquals(1, archive.getInt("yearly.players.$player.items.seasonal_head/hdb_1"))
        restarted.reload()
        assertEquals(1, directory.resolve("backups").toFile().listFiles()!!.size)
    }
    @Test fun failedBackupLeavesCountsAndSourceFileUntouched() {
        var date = LocalDate.of(2026, 12, 31)
        val s = state { date }; val t = tab(); val x = item()
        s.recordPurchase(player, t, x)
        val original = directory.resolve("oage_shrine_shop.yml").toFile().readText()
        directory.resolve("backups").toFile().writeText("not a directory")
        date = LocalDate.of(2027, 1, 1)
        assertThrows(Exception::class.java) { s.remainingYearlyItem(player, t, x) }
        assertEquals(original, directory.resolve("oage_shrine_shop.yml").toFile().readText())
    }
    @Test fun reservationFailureDoesNotCommitMemory() {
        val s = state { LocalDate.of(2026, 12, 4) }; val t = tab(); val x = item()
        val original = directory.resolve("oage_shrine_shop.yml").toFile()
        assertTrue(original.delete()); assertTrue(original.mkdir())
        File(original, "block").writeText("block")
        assertThrows(Exception::class.java) { s.recordPurchase(player, t, x) }
        assertEquals(3, s.remainingYearlyItem(player, t, x))
    }
    @Test fun legacyMigrationBacksUpAndPreservesCounts() {
        directory.resolve("oage_shrine_shop.yml").toFile().writeText("""
            purchase_daily:
              '$player':
                '1': 1
                __tab:
                  seasonal_head: 1
            purchase_weekly:
              '$player':
                '1': 2
                __tab:
                  seasonal_head: 2
        """.trimIndent())
        val s = state { LocalDate.of(2026, 12, 4) }
        s.migrateYearlyHeadKeys(listOf(tab().copy(items = listOf(item()))))
        assertEquals(1, s.remainingYearlyItem(player, tab(), item(annual = 3)))
        assertEquals(0, s.remainingDailyTab(player, tab(daily = 1)))
        assertTrue(directory.resolve("backups").toFile().listFiles()!!.any { it.name.contains("before-migration") })
    }
    @Test fun cancelledPurchaseRestoresAllLimits() {
        val s = state { LocalDate.of(2026, 12, 4) }; val t = tab(daily = 1); val x = item(annual = 1)
        s.recordPurchase(player, t, x); s.cancelPurchase(player, t, x)
        assertEquals(PurchaseLimitState.ALLOWED, s.canPurchase(player, t, x))
        s.reload()
        assertEquals(1, s.remainingYearlyItem(player, t, x))
    }
    @Test fun reorderingProductsKeepsStableIdentity() {
        val s = state { LocalDate.of(2026, 12, 4) }; val t = tab(); val x = item("sakura")
        s.recordPurchase(player, t, x)
        assertEquals(2, s.remainingYearlyItem(player, t.copy(items = listOf(item("other"), x)), x))
    }
    @Test fun corruptStateFailsRatherThanErasingHistory() {
        val file = directory.resolve("oage_shrine_shop.yml").toFile().also { it.writeText("broken: [") }
        val text = file.readText()
        assertThrows(Exception::class.java) { state { LocalDate.of(2026, 12, 4) } }
        assertEquals(text, file.readText())
    }
}
