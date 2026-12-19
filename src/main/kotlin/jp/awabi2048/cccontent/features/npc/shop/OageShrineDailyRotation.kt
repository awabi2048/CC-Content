package jp.awabi2048.cccontent.features.npc.shop

import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.time.LocalDate
import java.time.YearMonth
import java.security.MessageDigest
import java.util.Collections
import java.util.Random

/** Durable, server-wide daily selection. Reload never rerolls an already published day. */
class OageShrineDailyRotation(private val file: File, private val memoryOnly: Boolean = false) {
    private var yaml = YamlConfiguration()
    fun reload() {
        val loaded = YamlConfiguration()
        if (file.exists()) loaded.load(file)
        check(loaded.getInt("schema_version", 1) == 1) { "未対応の日替わりデータ形式です" }
        yaml = loaded
    }
    companion object {
        fun identity(item: OageShrineShopItemDefinition): String = when (val source = item.source) {
            is HeadDatabaseShopItemSource -> "hdb_${source.hdbId.trimStart('0').ifEmpty { "0" }}"
            else -> "item_${item.goodsId}"
        }
    }
    fun select(tab: String, items: List<OageShrineShopItemDefinition>, date: LocalDate): List<OageShrineShopItemDefinition> {
        val byId = items.associateBy(::identity)
        check(byId.size == items.size) { "日替わり候補の商品が重複しています" }
        val root = "tabs.$tab"
        val saved = yaml.getString("$root.date")?.let(LocalDate::parse)
        check(saved == null || date >= saved) { "共有時計が日替わり保存日より前です" }
        if (saved == date) {
            return yaml.getStringList("$root.today").mapNotNull(byId::get)
        }
        val next = YamlConfiguration().also { it.loadFromString(yaml.saveToString()) }
        next.set("schema_version", 1)
        val month = YearMonth.from(date)
        val sameMonth = saved != null && YearMonth.from(saved) == month
        var cycle = if (sameMonth) next.getInt("$root.cycle", 0) else 0
        var queue = if (sameMonth) next.getStringList("$root.queue").filter { it in byId }.toMutableList() else mutableListOf()
        var known = if (sameMonth) next.getStringList("$root.known").toSet() else emptySet()
        if (sameMonth) queue.addAll((byId.keys - known).sorted())
        fun refill() {
            val shuffled = byId.keys.sorted().toMutableList()
            val bytes = MessageDigest.getInstance("SHA-256").digest("$tab/$month/$cycle".toByteArray(Charsets.UTF_8))
            var seed = 0L
            for (i in 0..7) seed = (seed shl 8) or (bytes[i].toLong() and 255L)
            Collections.shuffle(shuffled, Random(seed))
            queue.addAll(shuffled)
            cycle++
            known = byId.keys
        }
        var day = if (sameMonth) saved!!.plusDays(1) else date.withDayOfMonth(1)
        var today = emptyList<String>()
        while (day <= date) {
            val picked = linkedSetOf<String>()
            while (picked.size < minOf(14, byId.size)) {
                if (queue.isEmpty()) refill()
                val id = queue.removeAt(0)
                if (!picked.add(id)) queue.add(id)
            }
            today = picked.toList()
            day = day.plusDays(1)
        }
        next.set("$root.date", date.toString())
        next.set("$root.today", today)
        next.set("$root.queue", queue)
        next.set("$root.cycle", cycle)
        next.set("$root.known", byId.keys.toList())
        persist(next)
        yaml = next
        return today.mapNotNull(byId::get)
    }
    /** Freeze today and seven days ahead; only today's checkpoint becomes the live queue. */
    fun schedule(tab: String, date: LocalDate, pool: (LocalDate) -> List<OageShrineShopItemDefinition>): Map<LocalDate, List<OageShrineShopItemDefinition>> {
        val dates = (0L..7L).map(date::plusDays)
        if (yaml.getString("tabs.$tab.date") == date.toString() && dates.all { yaml.isString("forecast.$tab.$it.state") }) {
            return dates.associateWith { day ->
                val items = pool(day)
                val byId = items.associateBy(::identity)
                check(byId.size == items.size) { "日替わり候補の商品が重複しています" }
                yaml.getStringList("forecast.$tab.$day.items").mapNotNull(byId::get)
            }
        }
        val next = YamlConfiguration().also { it.loadFromString(yaml.saveToString()) }
        val simulation = OageShrineDailyRotation(file, true)
        simulation.yaml.loadFromString(yaml.saveToString())
        simulation.yaml.set("forecast", null)
        val result = linkedMapOf<LocalDate, List<OageShrineShopItemDefinition>>()
        val existing = yaml.getConfigurationSection("forecast.$tab")
        val savedDate = yaml.getString("tabs.$tab.date")?.let(LocalDate::parse)
        check(savedDate == null || date >= savedDate) { "共有時計が日替わり保存日より前です" }
        next.set("forecast.$tab", null)
        for (offset in 0L..7L) {
            val day = date.plusDays(offset)
            val candidates = pool(day)
            val snapshot = existing?.getString("$day.state")
            val selected: List<OageShrineShopItemDefinition>
            if (snapshot != null) {
                val cached = YamlConfiguration().also { it.loadFromString(snapshot) }
                simulation.yaml.set("tabs.$tab", cached.getConfigurationSection("tabs.$tab"))
                val byId = candidates.associateBy(::identity)
                check(byId.size == candidates.size) { "日替わり候補の商品が重複しています" }
                selected = simulation.yaml.getStringList("tabs.$tab.today").mapNotNull(byId::get)
            } else {
                selected = simulation.select(tab, candidates, day)
            }
            result[day] = selected
            next.set("forecast.$tab.$day.items", selected.map(::identity))
            next.set("forecast.$tab.$day.state", simulation.yaml.saveToString())
            if (offset == 0L) next.set("tabs.$tab", simulation.yaml.getConfigurationSection("tabs.$tab"))
        }
        if (next.saveToString() != yaml.saveToString()) persist(next)
        yaml = next
        return result
    }

    private fun persist(next: YamlConfiguration) {
        if (memoryOnly) return
        Files.createDirectories(file.absoluteFile.parentFile.toPath())
        val temp = Files.createTempFile(file.absoluteFile.parentFile.toPath(), "shrine-rotation-", ".tmp")
        try {
            Files.writeString(temp, next.saveToString(), Charsets.UTF_8)
            try { Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
    }
}
