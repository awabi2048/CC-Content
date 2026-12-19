package jp.awabi2048.cccontent.features.npc.selection

import org.bukkit.configuration.file.YamlConfiguration

object HeadSelectionPreset {
    fun build(snapshot: HeadSelectionStore.Snapshot): String {
        val yaml = YamlConfiguration()
        yaml.set("config_version", 1)
        val tab = "tabs.seasonal_head"
        yaml.set("$tab.display_name", "季節のヘッド")
        yaml.set("$tab.purchase_limit_daily", 1)
        yaml.set("$tab.daily_rotation", true)
        for (month in 1..12) {
            val path = "$tab.seasons.month_${month.toString().padStart(2, '0')}"
            yaml.set("$path.display_name", "${month}月")
            yaml.set("$path.months", listOf(month))
            yaml.createSection("$path.items")
            val ids = snapshot.selections.keys.filter { it.first == month && it.second !in snapshot.blocked }.map { it.second }.sortedBy { snapshot.catalog.getValue(it).number }
            for (id in ids) {
                val item = "$path.items.hdb_$id"
                yaml.set("$item.price", 20.0)
                yaml.set("$item.purchase_limit_daily", 1)
                yaml.set("$item.purchase_limit_yearly", 3)
                yaml.set("$item.item_id", "hdb=$id")
                yaml.set("$item.lore", listOf("&bおあげ神社で交換してもらったヘッド"))
            }
        }
        return yaml.saveToString()
    }
}
