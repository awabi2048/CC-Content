package jp.awabi2048.cccontent.features.npc.cooldown

import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.time.Instant
import java.util.UUID

/** Short-lived recovery journal only: acknowledged cooldowns live exclusively in LuckPerms. */
class ShrineCooldownJournal(private val file: File) {
    data class Entry(val player: UUID, val kind: ShrineCooldown, val until: Instant, val token: String = UUID.randomUUID().toString())
    private var yaml = YamlConfiguration().also { if (file.exists()) it.load(file) }
    init { check(yaml.getInt("schema_version", 1) == 1) { "未対応のクールタイム保護データです" } }
    fun entries(): List<Entry> = yaml.getConfigurationSection("pending")?.getKeys(false).orEmpty().flatMap { player ->
        val section = requireNotNull(yaml.getConfigurationSection("pending.$player"))
        section.getKeys(false).map { kind ->
            val p = "pending.$player.$kind"
            Entry(UUID.fromString(player), ShrineCooldown.valueOf(kind), Instant.ofEpochMilli(yaml.getLong("$p.until")), requireNotNull(yaml.getString("$p.token")))
        }
    }
    fun put(entry: Entry) = commit { next ->
        val p = "pending.${entry.player}.${entry.kind.name}"
        next.set("$p.until", entry.until.toEpochMilli()); next.set("$p.token", entry.token)
    }
    fun remove(entry: Entry) {
        if (entries().none { it.player == entry.player && it.kind == entry.kind && it.token == entry.token }) return
        commit {
            it.set("pending.${entry.player}.${entry.kind.name}", null)
            if (it.getConfigurationSection("pending.${entry.player}")?.getKeys(false).isNullOrEmpty()) it.set("pending.${entry.player}", null)
            if (it.getConfigurationSection("pending")?.getKeys(false).isNullOrEmpty()) it.set("pending", null)
        }
    }
    fun importLegacy(players: Collection<UUID>, now: Instant): Boolean {
        if (yaml.getBoolean("legacy_delivery_imported")) return false
        commit { next ->
            next.set("legacy_delivery_imported", true)
            next.set("legacy_delivery_migrated_at", now.toString())
            for (player in players) {
                val p = "pending.$player.DELIVERY"
                if (!next.contains(p)) {
                    next.set("$p.until", now.plusSeconds(7 * 24 * 3600L).toEpochMilli())
                    next.set("$p.token", UUID.randomUUID().toString())
                }
            }
        }
        return true
    }
    fun isLegacyImported(): Boolean = yaml.getBoolean("legacy_delivery_imported")
    private fun commit(change: (YamlConfiguration) -> Unit) {
        val next = YamlConfiguration().also { it.loadFromString(yaml.saveToString()) }
        next.set("schema_version", 1); change(next)
        val parent = file.absoluteFile.parentFile.toPath(); Files.createDirectories(parent)
        val temp = Files.createTempFile(parent, "shrine-cooldown-", ".tmp")
        try {
            Files.writeString(temp, next.saveToString(), Charsets.UTF_8)
            try { Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            yaml = next
        } finally { Files.deleteIfExists(temp) }
    }
}
