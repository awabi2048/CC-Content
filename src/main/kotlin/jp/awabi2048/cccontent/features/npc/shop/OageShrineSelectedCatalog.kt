package jp.awabi2048.cccontent.features.npc.shop

import org.bukkit.configuration.file.YamlConfiguration

/** Builds a replacement for the seasonal tab while retaining unrelated tabs and matching item settings. */
object OageShrineSelectedCatalog {
    fun merge(source: String, preset: String): String {
        val inspected = OageShrineShopConfig.parse(source, "existing/oage_shrine.yml")
        require(inspected.errors.isEmpty()) { inspected.errors.joinToString("\n") }
        val old = inspected.data!!.tabs.firstOrNull { it.tabId == "seasonal_head" }
        val yaml = YamlConfiguration().also { it.loadFromString(source) }
        val next = YamlConfiguration().also { it.loadFromString(preset) }
        val presetInspection = OageShrineShopConfig.parse(preset, "selected-seasonal-preset.yml")
        require(presetInspection.errors.isEmpty()) { presetInspection.errors.joinToString("\n") }
        val path = "tabs.seasonal_head"
        val preserved = listOf("display_name", "purchase_limit_daily", "purchase_limit_weekly", "purchase_limit_yearly").associateWith { yaml.get("$path.$it") }
        val replacement = requireNotNull(next.getConfigurationSection(path))
        yaml.set(path, null)
        fun copySection(from: org.bukkit.configuration.ConfigurationSection, to: org.bukkit.configuration.ConfigurationSection) {
            for (key in from.getKeys(false)) {
                val child = from.getConfigurationSection(key)
                if (child == null) to.set(key, from.get(key)) else copySection(child, to.createSection(key))
            }
        }
        copySection(replacement, yaml.createSection(path))
        for (key in preserved.keys) if (old != null) yaml.set("$path.$key", preserved[key])
        if (old != null) {
            val all = old.items + old.seasons.flatMap { it.items }
            val sections = yaml.getConfigurationSection("$path.seasons")!!
            for (season in sections.getKeys(false)) {
                val month = sections.getIntegerList("$season.months").single()
                val active = old.activeItems(month)
                val items = sections.getConfigurationSection("$season.items")!!
                for (goods in items.getKeys(false)) {
                    val id = items.getString("$goods.item_id")!!.substringAfter("hdb=")
                    fun same(item: OageShrineShopItemDefinition) = (item.source as? HeadDatabaseShopItemSource)?.hdbId?.trimStart('0') == id.trimStart('0')
                    val matching = active.firstOrNull(::same) ?: all.filter(::same).takeIf { variants ->
                        variants.map { listOf(it.price, it.purchaseLimitDaily, it.purchaseLimitWeekly, it.purchaseLimitYearly, it.displayNameOverride, it.lore) }.distinct().size == 1
                    }?.firstOrNull() ?: continue
                    items.set("$goods.price", matching.price)
                    items.set("$goods.purchase_limit_daily", matching.purchaseLimitDaily)
                    items.set("$goods.purchase_limit_weekly", matching.purchaseLimitWeekly)
                    items.set("$goods.purchase_limit_yearly", matching.purchaseLimitYearly)
                    items.set("$goods.name", matching.displayNameOverride)
                    items.set("$goods.lore", matching.lore)
                }
            }
        }
        val result = yaml.saveToString()
        val validation = OageShrineShopConfig.parse(result, "merged/oage_shrine.yml")
        check(validation.errors.isEmpty()) { validation.errors.joinToString("\n") }
        return result
    }
}
