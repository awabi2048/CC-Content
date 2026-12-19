package jp.awabi2048.cccontent.features.npc.shop

import com.awabi2048.ccsystem.CCSystem
import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/** Only current periods are live. Archives are never read on the purchase path. */
class OageShrineShopState(
    private val file: File,
    private val dateProvider: () -> LocalDate = { CCSystem.getAPI().getSharedClockService().currentDate() }
) {
    private var yaml = YamlConfiguration()
    private var loaded = false

    fun reload() {
        val candidate = YamlConfiguration()
        if (file.exists()) candidate.load(file) // Do not silently discard a damaged state file.
        val version = candidate.getInt("schema_version", 0)
        check(version <= 2) { "未対応の授与所データ形式です: $version" }
        if (version < 2) {
            if (file.exists() && file.length() > 0) backup("before-migration")
            val migrated = migrate(candidate)
            persist(migrated)
            yaml = migrated
        } else yaml = candidate
        loaded = true
        ensurePeriods()
    }

    private fun migrate(old: YamlConfiguration): YamlConfiguration {
        val next = YamlConfiguration()
        next.set("schema_version", 2)
        next.set("year", dateProvider().year)
        next.set("daily.date", dateProvider().toString())
        next.set("weekly.start_date", week().toString())
        for ((legacy, period) in listOf("purchase_daily" to "daily", "purchase_weekly" to "weekly")) {
            val players = old.getConfigurationSection(legacy) ?: continue
            for (player in players.getKeys(false)) {
                val values = players.getConfigurationSection(player) ?: continue
                values.getConfigurationSection("__tab")?.getKeys(false)?.forEach { tab ->
                    val count = values.getInt("__tab.$tab").coerceAtLeast(0)
                    next.set("$period.players.$player.tabs.$tab", count)
                    val annual = "yearly.players.$player.tabs.$tab"
                    next.set(annual, maxOf(next.getInt(annual), count))
                }
                // Old item counts had no tab ID. The original shipped shop only had seasonal_head.
                for (goods in values.getKeys(false).filter { it != "__tab" }) {
                    val count = values.getInt(goods).coerceAtLeast(0)
                    val key = "seasonal_head/default/$goods"
                    next.set("$period.players.$player.items.$key", count)
                    val annual = "yearly.players.$player.items.$key"
                    next.set(annual, maxOf(next.getInt(annual), count))
                }
            }
        }
        return next
    }

    private fun week(): LocalDate = dateProvider().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private fun ensurePeriods() {
        if (!loaded) { reload(); return }
        val today = dateProvider()
        val previousYear = yaml.getInt("year", today.year)
        check(previousYear <= today.year) { "共有時計が保存済みの年より前です。購入データを保護するため交換を停止します" }
        if (previousYear == today.year && yaml.getString("daily.date") == today.toString() && yaml.getString("weekly.start_date") == week().toString()) return
        val next = copy()
        var changed = false
        if (previousYear != today.year) {
            backup("year-$previousYear") // Failure leaves the original file and in-memory counts untouched.
            next.set("daily", null); next.set("weekly", null); next.set("yearly", null)
            next.set("year", today.year)
            changed = true
        }
        if (next.getString("daily.date") != today.toString()) {
            next.set("daily", null); next.set("daily.date", today.toString()); changed = true
        }
        if (next.getString("weekly.start_date") != week().toString()) {
            next.set("weekly", null); next.set("weekly.start_date", week().toString()); changed = true
        }
        if (changed) { persist(next); yaml = next }
    }

    fun clearDaily() { ensurePeriods(); commit { it.set("daily.players", null) } }
    fun clearWeekly() { ensurePeriods(); commit { it.set("weekly.players", null) } }
    fun itemKey(tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition) = "${tab.tabId}/${item.seasonId}/${item.goodsId}"
    fun yearlyItemKey(tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition): String =
        (item.source as? HeadDatabaseShopItemSource)?.let { "${tab.tabId}/hdb_${it.hdbId.trimStart('0').ifEmpty { "0" }}" } ?: itemKey(tab, item)

    /** Run while the old catalog is still available; each legacy count is consumed exactly once. */
    fun migrateYearlyHeadKeys(tabs: List<OageShrineShopTabDefinition>, defaults: Map<String, String> = emptyMap()) {
        ensurePeriods()
        val aliases = defaults.toMutableMap()
        val custom = mutableSetOf<String>()
        for (tab in tabs) for (item in tab.items + tab.seasons.flatMap { it.items }) {
            if (item.source is HeadDatabaseShopItemSource) aliases[itemKey(tab, item)] = yearlyItemKey(tab, item)
            else custom += itemKey(tab, item)
        }
        val next = copy()
        var changed = false
        val players = next.getConfigurationSection("yearly.players") ?: return
        val canonicalFormat = yaml.getInt("yearly_identity_version", 0) >= 1
        for (player in players.getKeys(false)) {
            val prefix = "yearly.players.$player.items"
            val counts = next.getConfigurationSection(prefix) ?: continue
            for (key in counts.getKeys(false).toList()) {
                if (key in custom || (canonicalFormat && key.matches(Regex("[^/]+/hdb_[0-9]+")))) continue
                val target = aliases[key]
                check(target != null || !key.startsWith("seasonal_head/")) { "移行できない季節商品の履歴があります: $key。旧設定を復元してから移行してください" }
                if (target == null) continue
                if (target == key) { if (!canonicalFormat) changed = true; continue }
                val sum = Math.addExact(next.getInt("$prefix.$target").coerceAtLeast(0), next.getInt("$prefix.$key").coerceAtLeast(0))
                next.set("$prefix.$target", sum)
                next.set("$prefix.$key", null)
                changed = true
            }
        }
        if (changed) {
            backup("before-yearly-hdb-migration")
            next.set("yearly_identity_version", 1)
            persist(next)
            yaml = next
        }
    }
    private fun count(period: String, player: UUID, kind: String, key: String): Int = yaml.getInt("$period.players.$player.$kind.$key")
    private fun remaining(limit: Int?, count: Int): Int? = limit?.let { (it - count).coerceAtLeast(0) }
    fun remainingDailyTab(player: UUID, tab: OageShrineShopTabDefinition): Int? {
        ensurePeriods(); return remaining(tab.purchaseLimitDaily, count("daily", player, "tabs", tab.tabId))
    }
    fun remainingYearlyItem(player: UUID, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition): Int? {
        ensurePeriods(); return remaining(item.purchaseLimitYearly, count("yearly", player, "items", yearlyItemKey(tab, item)))
    }
    fun remainingYearlyTab(player: UUID, tab: OageShrineShopTabDefinition): Int? {
        ensurePeriods(); return remaining(tab.purchaseLimitYearly, count("yearly", player, "tabs", tab.tabId))
    }
    fun remainingItem(player: UUID, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition): Int? {
        ensurePeriods()
        return listOfNotNull(
            remaining(item.purchaseLimitDaily, count("daily", player, "items", itemKey(tab, item))),
            remaining(item.purchaseLimitWeekly, count("weekly", player, "items", itemKey(tab, item))),
            remainingYearlyItem(player, tab, item)
        ).minOrNull()
    }
    fun remainingWeeklyTab(player: UUID, tab: OageShrineShopTabDefinition): Int? {
        ensurePeriods(); return remaining(tab.purchaseLimitWeekly, count("weekly", player, "tabs", tab.tabId))
    }
    fun remainingToday(player: UUID, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition): Int? =
        listOfNotNull(remainingItem(player, tab, item), remainingDailyTab(player, tab), remainingWeeklyTab(player, tab), remainingYearlyTab(player, tab)).minOrNull()
    fun canPurchase(player: UUID, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition): PurchaseLimitState {
        ensurePeriods()
        if (remainingItem(player, tab, item) == 0) return PurchaseLimitState.ITEM_LIMIT
        if (remainingDailyTab(player, tab) == 0) return PurchaseLimitState.TAB_DAILY_LIMIT
        if (remainingWeeklyTab(player, tab) == 0) return PurchaseLimitState.TAB_WEEKLY_LIMIT
        if (remainingYearlyTab(player, tab) == 0) return PurchaseLimitState.TAB_YEARLY_LIMIT
        return PurchaseLimitState.ALLOWED
    }
    /** Reserve durably before money/items change. Caller compensates if delivery fails. */
    fun recordPurchase(player: UUID, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition) {
        check(canPurchase(player, tab, item) == PurchaseLimitState.ALLOWED) { "交換上限に達しています" }
        changePurchase(player, tab, item, 1)
    }
    fun cancelPurchase(player: UUID, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition) = changePurchase(player, tab, item, -1)
    private fun changePurchase(player: UUID, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition, delta: Int) {
        ensurePeriods()
        commit { next ->
            if (item.source is HeadDatabaseShopItemSource) next.set("yearly_identity_version", 1)
            for (period in listOf("daily", "weekly", "yearly")) {
                for ((kind, key) in listOf("tabs" to tab.tabId, "items" to if (period == "yearly") yearlyItemKey(tab, item) else itemKey(tab, item))) {
                    val path = "$period.players.$player.$kind.$key"
                    next.set(path, (next.getInt(path) + delta).coerceAtLeast(0))
                }
            }
        }
    }
    private fun copy() = YamlConfiguration().also { it.loadFromString(yaml.saveToString()) }
    private fun commit(change: (YamlConfiguration) -> Unit) { val next = copy(); change(next); persist(next); yaml = next }
    private fun backup(label: String) {
        if (!file.exists()) return
        val dir = File(file.parentFile, "backups").also { Files.createDirectories(it.toPath()) }
        Files.copy(file.toPath(), File(dir, "oage_shrine_shop-$label-${System.currentTimeMillis()}-${UUID.randomUUID()}.yml").toPath())
    }
    private fun persist(next: YamlConfiguration) {
        Files.createDirectories(file.absoluteFile.parentFile.toPath())
        val temp = Files.createTempFile(file.absoluteFile.parentFile.toPath(), "oage-shop-", ".tmp")
        try {
            Files.writeString(temp, next.saveToString(), Charsets.UTF_8)
            try { Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
    }
}

enum class PurchaseLimitState { ALLOWED, ITEM_LIMIT, TAB_DAILY_LIMIT, TAB_WEEKLY_LIMIT, TAB_YEARLY_LIMIT }
