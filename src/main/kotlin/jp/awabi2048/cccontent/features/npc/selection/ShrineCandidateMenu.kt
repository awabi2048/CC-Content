package jp.awabi2048.cccontent.features.npc.selection

import jp.awabi2048.cccontent.gui.*
import jp.awabi2048.cccontent.items.misc.HeadDatabaseBridge
import com.awabi2048.ccsystem.api.gui.GuiLoreLine
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.enchantments.Enchantment
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.ItemFlag
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.util.UUID

/** Persistent admin editor. Only the visible page resolves HDB item stacks. */
class ShrineCandidateMenu(private val plugin: JavaPlugin) : Listener {
    data class Candidate(val month: Int, val theme: String, val id: String, val name: String)
    data class Selection(val catalogNumber: Int, val reason: String)
    companion object {
        val slots = (10..16).toList() + (19..25).toList()
        val monthSlots = (36..41).toList() + (45..50).toList()
        fun sortCandidates(entries: List<Candidate>, selected: Set<Pair<Int, String>>, themes: List<String>): List<Candidate> =
            entries.sortedWith(compareBy<Candidate> { if ((it.month to it.id) in selected) 0 else 1 }
                .thenBy { themes.indexOf(it.theme).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }.thenBy { it.id.toLong() })
        fun parseSelections(lines: List<String>): Map<Pair<Int, String>, Selection> = buildMap {
            lines.filter { it.isNotBlank() }.forEach {
                val p = it.removePrefix("\uFEFF").split('\t', limit = 4)
                require(p.size == 4 && p[0].toInt() in 1..12 && p[1].toLongOrNull() != null && p[2].toInt() > 0)
                check(put(p[0].toInt() to p[1].toLong().toString(), Selection(p[2].toInt(), p[3])) == null) { "選定IDが月内で重複しています" }
            }
        }
        fun copyMessage(candidate: Candidate): Component = Component.text("HDB ID: ")
            .append(Component.text(candidate.id, NamedTextColor.AQUA).clickEvent(ClickEvent.copyToClipboard(candidate.id))
                .hoverEvent(HoverEvent.showText(Component.text("クリックでIDをコピー"))))
            .append(Component.text(" [IDをクリックしてコピー] "))
            .append(Component.text("[候補一覧に戻る]", NamedTextColor.GREEN)
                .clickEvent(ClickEvent.runCommand("/ccc npc-menu oage_shrine preview-candidates ${candidate.month}")))
        fun parse(lines: List<String>): List<Candidate> = lines.mapIndexedNotNull { index, line ->
            val clean = line.removePrefix("\uFEFF")
            if (clean.isBlank() || clean.startsWith("#")) return@mapIndexedNotNull null
            val p = clean.split('\t')
            require(p.size == 4 && p[0].toIntOrNull() in 1..12 && p[1].isNotBlank() && p[2].matches(Regex("[0-9]+")) && p[2].toLongOrNull() != null) { "${index + 1}行: 月・テーマ・HDB ID・名前をタブ区切りで指定してください" }
            Candidate(p[0].toInt(), p[1], p[2].toLong().toString(), p[3].ifBlank { "HDB ${p[2]}" })
        }
    }
    private fun resource(name: String) = requireNotNull(plugin.getResource("selection/$name")).bufferedReader(Charsets.UTF_8).use { it.readLines() }
    private val themeOrder by lazy { resource("themes.tsv").filter { it.isNotBlank() }.map { it.split('\t') }.groupBy({ it[0].toInt() }, { it[1] }) }
    private val candidates by lazy {
        val file = File(plugin.dataFolder, "config/npc/head_candidates.tsv")
        if (!file.exists()) { file.parentFile.mkdirs(); file.writeText("# 月・テーマ・HDB ID・表示名をタブ区切りで追加できます。\n# 同梱候補と同じ月・IDはこのファイルの内容を優先します。\n", Charsets.UTF_8) }
        val local = try { parse(file.readLines(Charsets.UTF_8)) } catch (error: Exception) { error("${file.path}: ${error.message}") }
        val old = listOf("new-frogs.tsv", "new-frogs-v7.tsv", "grape-search.tsv").flatMap { name ->
            val cache = File(plugin.dataFolder, "temporary/$name")
            if (!cache.exists()) emptyList() else runCatching { parse(cache.readLines(Charsets.UTF_8)).map { it.copy(theme = if (it.month == 8) "秋の果樹園" else "梅雨の生き物・水辺") } }.getOrElse { plugin.logger.warning("旧候補キャッシュ読込失敗: ${cache.path}: ${it.message}"); emptyList() }
        }
        (local + parse(resource("candidates.tsv")) + old).filter { it.id !in (11912..11917).map(Int::toString) || it.month in 2..3 }.distinctBy { it.month to it.id }.groupBy { it.month }
    }
    private val store by lazy {
        val numbers = resource("catalog.tsv").filter { it.isNotBlank() }.map { it.split('\t') }.associate { it[1] to (it[0].toInt() to it[2]) }
        val seed = parseSelections(resource("seed-selected.tsv"))
        val lookup = candidates.values.flatten().associateBy { it.month to it.id }
        HeadSelectionStore(File(plugin.dataFolder, "data/npc/head_selection.yml"), numbers, seed.mapValues { (key, _) -> lookup[key]?.theme ?: "追加選定" })
    }
    fun selectionSnapshot(): HeadSelectionStore.Snapshot = store.snapshot()
    private val lastPages = mutableMapOf<UUID, Pair<Int, Int>>()
    private val headCache = object : LinkedHashMap<String, ItemStack>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ItemStack>?) = size > 512
    }
    private class Holder(owner: UUID, val month: Int, val page: Int, val session: HeadSelectionSession) : OwnedMenuHolder(owner) {
        val gifts = mutableMapOf<Int, ItemStack>()
        val entries = mutableMapOf<Int, Candidate>()
    }
    private fun allowed(p: Player) = p.isOp || p.hasPermission("cc-content.admin")
    fun open(player: Player, month: Int, requestedPage: Int? = null) {
        require(allowed(player)) { "管理者専用です" }
        require(month in 1..12) { "月は1〜12で指定してください" }
        val session = HeadSelectionSession(store.snapshot(), candidates, themeOrder)
        show(player, month, requestedPage ?: lastPages[player.uniqueId]?.takeIf { it.first == month }?.second ?: 0, session)
    }
    private fun head(id: String): ItemStack? {
        headCache[id]?.let { return it.clone() }
        val resolved = HeadDatabaseBridge.getHead(plugin, id) ?: return null
        headCache[id] = resolved.clone().apply { amount = 1 }
        return resolved.clone().apply { amount = 1 }
    }
    private fun paint(holder: Holder, slot: Int, candidate: Candidate, snapshot: HeadSelectionStore.Snapshot, position: Int, total: Int) {
        val selected = (holder.month to candidate.id) in snapshot.selections
        val original = holder.gifts[slot]
        val icon = original?.clone() ?: ItemStack(Material.BARRIER)
        icon.amount = 1
        val number = snapshot.catalog[candidate.id]?.number
        icon.editMeta { meta ->
            meta.setEnchantmentGlintOverride(selected)
            if (selected) {
                meta.addEnchant(Enchantment.UNBREAKING, 1, true)
                meta.addItemFlags(ItemFlag.HIDE_ENCHANTS)
            }
            meta.displayName(Component.text("${if (selected) "選定済み" else "未選定"} ${snapshot.selections[holder.month to candidate.id] ?: candidate.theme}: ${candidate.name}"))
            meta.lore(listOf(
                Component.text("HDB ID: ${candidate.id}"),
                Component.text(if (number == null) "固定番号: 未登録" else "固定番号: $number / ${snapshot.catalog.size}"),
                Component.text("表示位置: $position/$total"),
                Component.text("左クリック: 選定・解除"),
                Component.text("右クリック: コピー用IDをチャットに表示"),
                Component.text("Shift＋右クリック: 確認用に1個取得"),
                Component.text(if (candidate.id in snapshot.blocked) "販売保留（確認GUIで選定しても販売対象外）" else "閉じて開き直すと選定済み順に並び替え"),
                Component.text(if (original == null) "HDBアイテムを取得できません" else "選定は保存済み・販売への反映は適用コマンド")
            ))
        }
        holder.backingInventory.setItem(slot, icon)
    }
    private fun show(player: Player, month: Int, requested: Int, session: HeadSelectionSession) {
        if (!allowed(player)) return
        val entries = session.entries(month)
        val pages = maxOf(1, (entries.size + 13) / 14)
        val page = requested.coerceIn(0, pages - 1)
        val holder = Holder(player.uniqueId, month, page, session)
        val inventory = Bukkit.createInventory(holder, 54, Component.text("ヘッド選定 ${month}月 ${page + 1}/$pages"))
        holder.backingInventory = inventory
        lastPages[player.uniqueId] = month to page
        for (slot in 0..53) inventory.setItem(slot, GuiMenuItems.backgroundPane(Material.LIGHT_GRAY_STAINED_GLASS_PANE))
        val current = store.snapshot()
        entries.drop(page * 14).take(14).forEachIndexed { index, candidate ->
            val slot = slots[index]
            holder.entries[slot] = candidate
            head(candidate.id)?.let { holder.gifts[slot] = it }
            paint(holder, slot, candidate, current, page * 14 + index + 1, entries.size)
        }
        if (month > 1) listOf(9,18,27).forEach { inventory.setItem(it, GuiMenuItems.backgroundPane(Material.PINK_STAINED_GLASS_PANE, "戻る[${month - 1}月]")) }
        if (month < 12) listOf(17,26,35).forEach { inventory.setItem(it, GuiMenuItems.backgroundPane(Material.PINK_STAINED_GLASS_PANE, "進む[${month + 1}月]")) }
        monthSlots.forEachIndexed { index, slot ->
            val m = index + 1
            val themes = (themeOrder[m].orEmpty() + candidates[m].orEmpty().map { it.theme }.distinct() + current.selections.filterKeys { it.first == m }.values).distinct()
            inventory.setItem(slot, GuiMenuItems.icon(if (m == month) Material.ENCHANTED_BOOK else Material.BOOK, "${m}月", themes.map { GuiLoreLine.Text("§7$it") }))
        }
        if (page > 0) inventory.setItem(3, GuiMenuItems.icon(Material.ARROW, "前の候補ページ"))
        if (page + 1 < pages) inventory.setItem(5, GuiMenuItems.icon(Material.ARROW, "次の候補ページ"))
        inventory.setItem(4, GuiMenuItems.icon(Material.PAPER, "選定は即時保存・並び替えは閉じた後"))
        inventory.setItem(53, GuiMenuItems.backButton("閉じる"))
        ManagedMenuPresenter.open(player, inventory)
    }
    private fun refreshOpenViews() {
        val snapshot = store.snapshot()
        for (player in plugin.server.onlinePlayers) {
            val holder = player.openInventory.topInventory.holder as? Holder ?: continue
            val session = holder.session
            for ((slot, candidate) in holder.entries) paint(holder, slot, candidate, snapshot, holder.page * 14 + slots.indexOf(slot) + 1, session.entries(holder.month).size)
        }
    }
    @EventHandler fun click(event: InventoryClickEvent) {
        val holder = event.view.topInventory.holder as? Holder ?: return
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        if (player.uniqueId != holder.ownerId || !allowed(player) || event.rawSlot !in 0..53) return
        val slot = event.rawSlot
        if (slot == 53) {
            val top = event.view.topInventory
            plugin.server.scheduler.runTask(plugin, Runnable { if (player.isOnline && player.openInventory.topInventory === top) ManagedMenuPresenter.close(player) })
            return
        }
        val session = holder.session
        val month = monthSlots.indexOf(slot).takeIf { it >= 0 }?.plus(1)
        val next = when {
            month != null -> month to 0
            slot in listOf(9,18,27) && holder.month > 1 -> holder.month - 1 to 0
            slot in listOf(17,26,35) && holder.month < 12 -> holder.month + 1 to 0
            slot == 3 && holder.page > 0 -> holder.month to holder.page - 1
            slot == 5 && (holder.page + 1) * 14 < session.entries(holder.month).size -> holder.month to holder.page + 1
            else -> null
        }
        if (next != null) {
            val top = event.view.topInventory
            plugin.server.scheduler.runTask(plugin, Runnable { if (player.isOnline && player.openInventory.topInventory === top) show(player, next.first, next.second, session) })
            return
        }
        val candidate = holder.entries[slot] ?: return
        when (event.click) {
            ClickType.LEFT -> runCatching {
                val selectedTheme = store.snapshot().selections[holder.month to candidate.id] ?: candidate.theme
                val knownMonths = themeOrder.filterValues { selectedTheme in it }.keys.toSet()
                val eligible = if (holder.month in knownMonths) knownMonths else setOf(holder.month)
                store.toggle(holder.month, candidate.id, candidate.name, selectedTheme, eligible)
                plugin.server.scheduler.runTask(plugin, Runnable { refreshOpenViews() })
            }.onFailure { player.sendMessage("§c選定の保存に失敗しました: ${it.message}"); plugin.logger.warning("ヘッド選定保存失敗: ${it.message}") }
            ClickType.RIGHT -> {
                val top = event.view.topInventory
                plugin.server.scheduler.runTask(plugin, Runnable { if (player.isOnline && player.openInventory.topInventory === top && allowed(player)) { ManagedMenuPresenter.close(player); player.sendMessage(copyMessage(candidate)) } })
            }
            ClickType.SHIFT_RIGHT -> {
                val gift = holder.gifts[slot]?.clone() ?: return
                if (player.inventory.firstEmpty() == -1) { player.sendMessage("§c空き枠を1つ作ってください"); return }
                player.inventory.addItem(gift.apply { amount = 1 }).values.forEach { player.world.dropItemNaturally(player.location, it) }
            }
            else -> Unit
        }
    }
    fun shutdown() { plugin.server.onlinePlayers.filter { it.openInventory.topInventory.holder is Holder }.forEach { ManagedMenuPresenter.close(it) }; lastPages.clear(); headCache.clear() }
    @EventHandler fun quit(event: org.bukkit.event.player.PlayerQuitEvent) { lastPages.remove(event.player.uniqueId) }
    @EventHandler fun drag(event: InventoryDragEvent) { if (event.view.topInventory.holder is Holder) event.isCancelled = true }
}
