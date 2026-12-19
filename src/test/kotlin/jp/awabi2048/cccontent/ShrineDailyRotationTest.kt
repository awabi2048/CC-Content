package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.shop.*
import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID

class ShrineDailyRotationTest {
    @TempDir lateinit var dir: Path
    private fun item(id: Int, season: String = "winter", limit: Int? = 2) = OageShrineShopItemDefinition("sku_$id", 20.0, null, null, "hdb=$id", null, HeadDatabaseShopItemSource("$id"), limit, season)
    private fun rotation() = OageShrineDailyRotation(dir.resolve("rotation.yml").toFile()).also { it.reload() }
    @Test fun dailyRotationIsUniqueCoversPoolBeforeRepeatingAndSurvivesReload() {
        val pool = (1..43).map { item(it) }
        val r = rotation()
        val day = LocalDate.of(2026, 12, 1)
        val first = r.select("seasonal_head", pool, day)
        assertEquals(14, first.size)
        assertEquals(14, first.map { it.goodsId }.distinct().size)
        assertEquals(first, rotation().select("seasonal_head", pool.reversed(), day))
        val stream = (0L..3L).flatMap { r.select("seasonal_head", pool, day.plusDays(it)) }
        assertEquals(43, stream.take(43).map { it.goodsId }.distinct().size)
        for (batch in stream.chunked(14)) assertEquals(batch.size, batch.map { it.goodsId }.distinct().size)
    }
    @Test fun addedItemsDoNotRerollTodayAndEnterNextCycleWithoutLoss() {
        val pool = (1..20).map { item(it) }
        val day = LocalDate.of(2026, 12, 1)
        val r = rotation()
        val first = r.select("seasonal_head", pool, day)
        val changed = pool + item(21)
        assertEquals(first.map { it.goodsId }, r.select("seasonal_head", changed, day).map { it.goodsId })
        val next = r.select("seasonal_head", changed, day.plusDays(1))
        assertTrue(next.any { it.goodsId == "sku_21" })
        assertThrows(IllegalStateException::class.java) { r.select("seasonal_head", pool, day) }
    }
    @Test fun smallPoolsHaveNoDuplicatesAndNewMonthUsesOnlyNewPool() {
        val r = rotation()
        val old = (1..3).map { item(it) }
        assertEquals(3, r.select("seasonal_head", old, LocalDate.of(2026, 1, 31)).size)
        val next = (50..80).map { item(it, "february") }
        val chosen = r.select("seasonal_head", next, LocalDate.of(2026, 2, 1))
        assertEquals(14, chosen.size)
        assertTrue(chosen.all { it in next })
    }
    @Test fun yearlyCountsCarryAcrossMonthAndStayIsolatedBetweenTabs() {
        var date = LocalDate.of(2026, 1, 31)
        val state = OageShrineShopState(dir.resolve("shop.yml").toFile()) { date }.also { it.reload() }
        val tab = OageShrineShopTabDefinition("seasonal_head", null, null, emptyList())
        val january = item(30, "january")
        state.recordPurchase(UUID(0,1), tab, january)
        date = LocalDate.of(2026, 2, 1)
        val february = item(30, "february")
        assertEquals(1, state.remainingYearlyItem(UUID(0,1), tab, february))
        assertEquals(2, state.remainingYearlyItem(UUID(0,1), tab.copy(tabId = "other"), february))
        state.cancelPurchase(UUID(0,1), tab, january)
        assertEquals(2, state.remainingYearlyItem(UUID(0,1), tab, february))
    }
    @Test fun oldYearlyCountsAreSummedBackedUpAndMigratedOnlyOnce() {
        val file = dir.resolve("shop.yml").toFile()
        val state = OageShrineShopState(file) { LocalDate.of(2026, 2, 1) }.also { it.reload() }
        val january = item(30, "january", 10); val february = item(30, "february", 10)
        val tab = OageShrineShopTabDefinition("seasonal_head", null, null, emptyList(), seasons = listOf(OageShrineShopSeason("january", setOf(1), listOf(january)), OageShrineShopSeason("february", setOf(2), listOf(february))))
        val player = UUID(0,1)
        val yaml = YamlConfiguration().also { it.load(file) }
        yaml.set("yearly.players.$player.items.seasonal_head/january/sku_30", 2)
        yaml.set("yearly.players.$player.items.seasonal_head/february/sku_30", 3)
        yaml.save(file); state.reload()
        state.migrateYearlyHeadKeys(listOf(tab))
        assertEquals(5, state.remainingYearlyItem(player, tab, february))
        val archive = dir.resolve("backups").toFile().listFiles()!!.single()
        assertTrue(archive.name.contains("before-yearly-hdb-migration"))
        state.migrateYearlyHeadKeys(listOf(tab)); state.reload()
        assertEquals(5, state.remainingYearlyItem(player, tab, january))
        assertEquals(1, dir.resolve("backups").toFile().listFiles()!!.size)
    }
    @Test fun rotationConfigAllowsLargePoolsButStaticConfigStillRejectsOverflow() {
        val items = (1..20).joinToString("\n") { "      hdb_$it:\n        price: 20\n        item_id: hdb=$it" }
        val source = "tabs:\n  seasonal_head:\n    daily_rotation: true\n    items:\n$items\n"
        assertTrue(OageShrineShopConfig.parse(source, "test.yml").errors.isEmpty())
        assertTrue(OageShrineShopConfig.parse(source.replace("true", "false"), "test.yml").errors.any { it.contains("14") })
        assertTrue(OageShrineShopConfig.parse(source.replace("true", "typo"), "test.yml").errors.any { it.contains("daily_rotation") })
    }
    @Test fun selectionInstallerPreservesOtherTabsAndExistingPricesAndLimits() {
        val source = """
            config_version: 1
            tabs:
              seasonal_head:
                display_name: Custom
                purchase_limit_daily: 4
                items:
                  old:
                    price: 55
                    item_id: hdb=30
                    purchase_limit_yearly: 7
                    name: CustomHead
                    lore: [Original]
              other:
                items:
                  keep:
                    price: 9
                    item_id: hdb=99
        """.trimIndent()
        val preset = requireNotNull(javaClass.classLoader.getResourceAsStream("config/npc/seasonal_head_selected.yml")).bufferedReader().use { it.readText() }
        val merged = OageShrineSelectedCatalog.merge(source, preset)
        val parsed = OageShrineShopConfig.parse(merged, "merged.yml")
        assertTrue(parsed.errors.isEmpty(), parsed.errors.toString())
        val seasonal = parsed.data!!.tabs.first { it.tabId == "seasonal_head" }
        assertTrue(seasonal.dailyRotation)
        assertEquals("Custom", seasonal.displayName)
        assertEquals(4, seasonal.purchaseLimitDaily)
        val heads = seasonal.seasons.flatMap { it.items }.filter { it.itemId == "hdb=30" }
        assertTrue(heads.isNotEmpty())
        assertTrue(heads.all { it.price == 55.0 && it.purchaseLimitYearly == 7 && it.displayNameOverride == "CustomHead" && it.lore == listOf("Original") })
        assertEquals("keep", parsed.data!!.tabs.first { it.tabId == "other" }.items.single().goodsId)
    }
    @Test fun legacySeasonNamedHdbIsNotMistakenForCanonicalIdentity() {
        val file = dir.resolve("named-hdb.yml").toFile()
        val state = OageShrineShopState(file) { LocalDate.of(2026, 2, 1) }.also { it.reload() }
        val head = item(30, "hdb", 10).copy(goodsId = "1")
        val tab = OageShrineShopTabDefinition("seasonal_head", null, null, listOf(head))
        val player = UUID(0,1)
        val yaml = YamlConfiguration().also { it.load(file) }
        yaml.set("yearly.players.$player.items.seasonal_head/hdb/1", 4)
        yaml.save(file); state.reload()
        state.migrateYearlyHeadKeys(listOf(tab))
        assertEquals(6, state.remainingYearlyItem(player, tab, head))
        state.reload(); state.migrateYearlyHeadKeys(listOf(tab))
        assertEquals(6, state.remainingYearlyItem(player, tab, head))
    }
    @Test fun pendingRangeIdIsNotInSalesPreset() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("config/npc/seasonal_head_selected.yml")).bufferedReader().use { it.readText() }
        val tabs = OageShrineShopConfig.parse(source, "preset.yml").data!!.tabs
        assertTrue(tabs.flatMap { it.seasons }.flatMap { it.items }.none { it.itemId == "hdb=29429" })
    }    @Test fun failedScheduleWriteDoesNotPublishOrAdvanceInMemorySelection() {
        val target = dir.resolve("blocked.yml")
        val r = OageShrineDailyRotation(target.toFile()).also { it.reload() }
        java.nio.file.Files.createDirectory(target)
        val blocker = target.resolve("keep.txt")
        java.nio.file.Files.writeString(blocker, "block replacement")
        val pool = (1..20).map { item(it) }
        val day = LocalDate.of(2026, 12, 1)
        assertThrows(Exception::class.java) { r.select("seasonal_head", pool, day) }
        java.nio.file.Files.delete(blocker); java.nio.file.Files.delete(target)
        val expected = rotation().select("seasonal_head", pool, day)
        assertEquals(expected, r.select("seasonal_head", pool, day))
    }
    @Test fun unmappedOldHistoryStopsMigrationWithoutChangingData() {
        val file = dir.resolve("unmapped.yml").toFile()
        val state = OageShrineShopState(file) { LocalDate.of(2026, 2, 1) }.also { it.reload() }
        val yaml = YamlConfiguration().also { it.load(file) }
        yaml.set("yearly.players.${UUID(0,1)}.items.seasonal_head/removed/old", 5)
        yaml.save(file); state.reload()
        val before = file.readText()
        assertThrows(IllegalStateException::class.java) { state.migrateYearlyHeadKeys(emptyList()) }
        assertEquals(before, file.readText())
    }
    @Test fun weekForecastSurvivesRestartBecomesActualAndDoesNotConsumeQueueEarly() {
        val pool = (1..43).map { item(it) }
        val day = LocalDate.of(2026,12,14)
        val r = rotation()
        val week = r.schedule("seasonal_head", day) { pool }
        assertEquals(8, week.size)
        assertTrue(week.values.all { it.size == 14 && it.distinct().size == 14 })
        assertEquals(day.toString(), YamlConfiguration.loadConfiguration(dir.resolve("rotation.yml").toFile()).getString("tabs.seasonal_head.date"))
        val baseline = OageShrineDailyRotation(dir.resolve("baseline.yml").toFile())
        for ((date, expected) in week) assertEquals(baseline.select("seasonal_head", pool, date), expected)
        val file = dir.resolve("rotation.yml").toFile()
        val before = file.readText()
        assertEquals(week, r.schedule("seasonal_head", day) { pool })
        assertEquals(before, file.readText())
        val restored = rotation()
        val tomorrow = restored.schedule("seasonal_head", day.plusDays(1)) { pool + item(99) }
        for (date in week.keys.drop(1)) assertEquals(week[date], tomorrow[date])
        assertEquals(week[day.plusDays(1)], restored.select("seasonal_head", pool, day.plusDays(1)))
        assertEquals(day.plusDays(1).toString(), YamlConfiguration.loadConfiguration(dir.resolve("rotation.yml").toFile()).getString("tabs.seasonal_head.date"))
    }
    @Test fun forecastCrossesYearBoundaryUsesCorrectMonthlyPoolAndHandlesEmptyMonths() {
        val day = LocalDate.of(2026,12,29)
        val december = (1..30).map { item(it) }
        val january = (100..130).map { item(it,"january") }
        val r = rotation()
        val week = r.schedule("seasonal_head", day) { if (it.monthValue == 12) december else january }
        for ((date, heads) in week) assertTrue(heads.all { it in if (date.monthValue == 12) december else january })
        val jan1 = LocalDate.of(2027,1,1)
        assertEquals(week[jan1], rotation().schedule("seasonal_head", jan1) { january }[jan1])
        val empty = OageShrineDailyRotation(dir.resolve("empty.yml").toFile())
        val result = empty.schedule("seasonal_head", day) { if (it.monthValue == 12) emptyList() else january }
        assertTrue(result[day]!!.isEmpty())
        assertEquals(14,result[jan1]!!.size)
        assertEquals(day.toString(),YamlConfiguration.loadConfiguration(dir.resolve("empty.yml").toFile()).getString("tabs.seasonal_head.date"))
    }
    @Test fun forecastMigratesPublishedDayAndFiltersRemovedItemsWithoutRerolling() {
        val r = rotation()
        val pool = (1..40).map { item(it) }
        val day = LocalDate.of(2026,12,14)
        val today = r.select("seasonal_head",pool,day)
        val forecast = r.schedule("seasonal_head",day) { pool }
        assertEquals(today,forecast[day])
        val file = dir.resolve("rotation.yml").toFile()
        val before = file.readText()
        assertEquals(forecast,r.schedule("seasonal_head",day) { pool })
        assertEquals(before,file.readText())
        val removed = forecast[day.plusDays(1)]!!.first()
        val changed = r.schedule("seasonal_head",day.plusDays(1)) { pool - removed + item(99) }
        assertEquals(forecast[day.plusDays(1)]!! - removed,changed[day.plusDays(1)])
        assertFalse(changed[day.plusDays(1)]!!.any { it.goodsId == "sku_99" })
    }
    @Test fun failedForecastSaveDoesNotAdvancePublishedDateOrLoseOldForecast() {
        val r = rotation()
        val day = LocalDate.of(2026,12,14)
        val pool = (1..40).map { item(it) }
        val week = r.schedule("seasonal_head",day) { pool }
        val file = dir.resolve("rotation.yml")
        java.nio.file.Files.delete(file)
        java.nio.file.Files.createDirectory(file)
        java.nio.file.Files.writeString(file.resolve("keep"),"blocked")
        assertThrows(Exception::class.java) { r.schedule("seasonal_head",day.plusDays(1)) { pool } }
        java.nio.file.Files.delete(file.resolve("keep")); java.nio.file.Files.delete(file)
        assertEquals(week,r.schedule("seasonal_head",day) { pool })
    }
}
