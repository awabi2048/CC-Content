package jp.awabi2048.cccontent.features.npc.shop

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.inventory.meta.ItemMeta

/** Change only explicitly configured fields; do not stamp shop labels on the delivered item. */
object OageShrineShopItemAppearance {
    fun apply(meta: ItemMeta, item: OageShrineShopItemDefinition) {
        item.displayNameOverride?.takeIf { it.isNotBlank() }?.let { meta.displayName(component(it)) }
        item.lore?.takeIf { lines -> lines.any { it.isNotBlank() } }?.let { meta.lore(it.map(::component)) }
    }

    private fun component(value: String): Component = LegacyComponentSerializer.legacySection()
        .deserialize(value.replace('&', '§')).decoration(TextDecoration.ITALIC, false)
}
