package jp.awabi2048.cccontent.features.npc.offering

import com.google.gson.JsonParser
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import java.net.URI
import java.util.Base64

/** Only stable player-visible identity. Profile UUID, signature, PDC and amount are irrelevant. */
data class OfferingHeadIdentity(val texture: String, val name: String?, val lore: List<String>) {
    companion object {
        fun from(item: ItemStack): OfferingHeadIdentity? {
            if (item.type != Material.PLAYER_HEAD || item.amount < 1) return null
            val meta = item.itemMeta as? SkullMeta ?: return null
            return fromHeadMeta(meta)
        }

        fun fromHeadMeta(meta: SkullMeta): OfferingHeadIdentity? {
            val texture = meta.playerProfile?.properties?.firstNotNullOfOrNull {
                if (it.name == "textures") textureIdentity(it.value) else null
            } ?: return null
            val serializer = LegacyComponentSerializer.legacySection()
            return OfferingHeadIdentity(texture, meta.displayName()?.let(serializer::serialize), meta.lore()?.map(serializer::serialize).orEmpty())
        }

        @JvmStatic fun textureIdentity(encoded: String): String? = try {
            val json = String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
            val url = JsonParser.parseString(json).asJsonObject.getAsJsonObject("textures")
                .getAsJsonObject("SKIN").get("url").asString
            val uri = URI(url)
            if (!uri.host.equals("textures.minecraft.net", ignoreCase = true) || uri.scheme !in listOf("http", "https")) null
            else Regex("/texture/([a-fA-F0-9]+)").matchEntire(uri.path)?.groupValues?.get(1)?.lowercase()
        } catch (_: Exception) { null }
    }
}
