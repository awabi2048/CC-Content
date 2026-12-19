package jp.awabi2048.cccontent.features.npc.selection

import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException

/** The on-disk profile wins after its first import. Selection changes never edit the live shop. */
class HeadSelectionStore(
    private val file: File,
    seedNumbers: Map<String, Pair<Int, String>>,
    seedSelections: Map<Pair<Int, String>, String>,
) {
    data class Entry(val number: Int, val name: String)
    data class Snapshot(val revision: Long, val catalog: Map<String, Entry>, val selections: Map<Pair<Int, String>, String>, val blocked: Set<String>)
    private var yaml = YamlConfiguration()
    init {
        if (file.exists()) {
            yaml.load(file)
            check(yaml.getInt("schema_version") == 1) { "未対応のヘッド選定データ形式です: ${file.path}" }
            snapshot() // Validate before allowing any edit.
        } else {
            val first = YamlConfiguration()
            first.set("schema_version", 1)
            first.set("revision", 0L)
            first.set("blocked_hdb_ids", listOf("29429"))
            for ((id, entry) in seedNumbers) {
                first.set("catalog.$id.number", entry.first)
                first.set("catalog.$id.name", entry.second)
            }
            for ((key, theme) in seedSelections) first.set("months.${key.first}.${key.second}", theme)
            persist(first)
            yaml = first
        }
    }
    @Synchronized fun snapshot(): Snapshot {
        val catalog = linkedMapOf<String, Entry>()
        yaml.getConfigurationSection("catalog")?.getKeys(false)?.forEach { id ->
            require(id.matches(Regex("[0-9]+")) && id.toLongOrNull()?.toString() == id) { "不正なHDB ID: $id" }
            val number = yaml.getInt("catalog.$id.number")
            require(number > 0) { "固定番号は1以上です: $id" }
            catalog[id] = Entry(number, yaml.getString("catalog.$id.name") ?: "HDB $id")
        }
        require(catalog.values.map { it.number }.distinct().size == catalog.size) { "固定カタログ番号が重複しています" }
        val selected = linkedMapOf<Pair<Int, String>, String>()
        yaml.getConfigurationSection("months")?.getKeys(false)?.forEach { month ->
            val m = month.toIntOrNull()
            require(m != null && m in 1..12 && month == m.toString()) { "表示月は1〜12です: $month" }
            yaml.getConfigurationSection("months.$month")?.getKeys(false)?.forEach { id ->
                require(id in catalog) { "カタログにない選定IDです: $id" }
                val theme = yaml.getString("months.$month.$id")
                require(!theme.isNullOrBlank()) { "選定テーマが空です: $month/$id" }
                selected[m to id] = theme
            }
        }
        val blocked = yaml.getStringList("blocked_hdb_ids").toSet()
        require(blocked.all { it.matches(Regex("[0-9]+")) }) { "販売保留IDが不正です" }
        return Snapshot(yaml.getLong("revision"), catalog, selected, blocked)
    }
    @Synchronized fun toggle(month: Int, id: String, name: String, theme: String, months: Set<Int>): Boolean {
        require(month in months && months.all { it in 1..12 } && id.toLongOrNull()?.toString() == id && id.matches(Regex("[0-9]+")))
        val current = snapshot()
        val enabled = (month to id) !in current.selections
        val next = YamlConfiguration().also { it.loadFromString(yaml.saveToString()) }
        if (enabled && id !in current.catalog) {
            val number = Math.addExact(current.catalog.values.maxOfOrNull { it.number } ?: 0, 1)
            next.set("catalog.$id.number", number)
            next.set("catalog.$id.name", name)
        }
        for (m in months) next.set("months.$m.$id", if (enabled) theme else null)
        next.set("revision", current.revision + 1)
        persist(next)
        yaml = next
        return enabled
    }
    private fun persist(next: YamlConfiguration) {
        Files.createDirectories(file.absoluteFile.parentFile.toPath())
        val temp = Files.createTempFile(file.absoluteFile.parentFile.toPath(), "head-selection-", ".tmp")
        try {
            Files.writeString(temp, next.saveToString(), Charsets.UTF_8)
            try { Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
    }
}
