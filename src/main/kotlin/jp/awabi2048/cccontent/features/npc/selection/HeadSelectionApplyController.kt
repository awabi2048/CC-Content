package jp.awabi2048.cccontent.features.npc.selection

import jp.awabi2048.cccontent.features.npc.shop.OageShrineShopConfig
import jp.awabi2048.cccontent.features.npc.shop.OageShrineSelectedCatalog
import jp.awabi2048.cccontent.features.npc.shop.HeadDatabaseShopItemSource
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** No mutation occurs until an operator confirms the exact reviewed config and selection revision. */
class HeadSelectionApplyController(
    private val plugin: JavaPlugin,
    private val editor: ShrineCandidateMenu,
    private val apply: (String, String) -> Int,
) {
    data class Diff(val before: Set<String>, val after: Set<String>, val added: Set<String>, val removed: Set<String>, val monthChanges: Set<String>, val oldMonths: Map<String, Set<Int>>, val newMonths: Map<String, Set<Int>>)
    private val confirmations = HeadSelectionConfirmations()
    companion object {
        fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        fun diff(before: String, after: String): Diff {
            fun memberships(text: String): Map<String, Set<Int>> {
                val parsed = OageShrineShopConfig.parse(text, "selection-diff.yml")
                require(parsed.errors.isEmpty()) { parsed.errors.joinToString("\n") }
                val tab = parsed.data!!.tabs.firstOrNull { it.tabId == "seasonal_head" } ?: return emptyMap()
                val result = linkedMapOf<String, MutableSet<Int>>()
                for (month in 1..12) for (item in tab.activeItems(month)) {
                    val key = (item.source as? HeadDatabaseShopItemSource)?.let { "hdb=${it.hdbId.trimStart('0').ifEmpty { "0" }}" } ?: item.itemId
                    result.getOrPut(key) { linkedSetOf() }.add(month)
                }
                return result
            }
            val old = memberships(before); val next = memberships(after)
            return Diff(old.keys, next.keys, next.keys - old.keys, old.keys - next.keys, (old.keys intersect next.keys).filter { old[it] != next[it] }.toSet(), old, next)
        }
    }
    private fun key(sender: CommandSender) = if (sender is Player) sender.uniqueId.toString() else "${sender.javaClass.name}:${sender.name}"
    private fun authorize(sender: CommandSender) { require(sender.isOp || sender.hasPermission("cc-content.admin")) { "管理者専用です" } }
    fun prepare(sender: CommandSender) {
        authorize(sender)
        val snapshot = editor.selectionSnapshot()
        val preset = HeadSelectionPreset.build(snapshot)
        val file = File(plugin.dataFolder, OageShrineShopConfig.CONFIG_PATH)
        val source = file.readText(Charsets.UTF_8)
        val merged = OageShrineSelectedCatalog.merge(source, preset)
        val changes = diff(source, merged)
        val report = File(plugin.dataFolder, "exports/head-selection/apply-${UUID.randomUUID()}.txt")
        report.parentFile.mkdirs()
        report.writeText(buildString {
            appendLine("季節タブを選定結果で置き換えます。他のタブは保持します。")
            appendLine("商品数: ${changes.before.size} → ${changes.after.size}")
            appendLine("追加 ${changes.added.size} / 削除 ${changes.removed.size} / 表示月変更 ${changes.monthChanges.size}")
            appendLine("設定適用時にバックアップを作成します。購入履歴はリセットしません。")
            appendLine("--- 追加 ---"); changes.added.sorted().forEach { appendLine("$it: ${changes.newMonths[it]}") }
            appendLine("--- 削除 ---"); changes.removed.sorted().forEach { appendLine("$it: ${changes.oldMonths[it]}") }
            appendLine("--- 表示月変更 ---"); changes.monthChanges.sorted().forEach { appendLine("$it: ${changes.oldMonths[it]} → ${changes.newMonths[it]}") }
            appendLine("--- 適用後の設定全文 ---"); append(merged)
        }, Charsets.UTF_8)
        val token = confirmations.issue(key(sender), preset, digest(source), snapshot.revision).token
        sender.sendMessage("季節タブを置き換えます: ${changes.before.size} → ${changes.after.size}種類（追加${changes.added.size}・削除${changes.removed.size}・表示月変更${changes.monthChanges.size}）")
        sender.sendMessage("変更内容: ${report.path}")
        sender.sendMessage("5分以内に /ccc npc-menu oage_shrine apply-selected-heads confirm $token で確定。cancel で中止。")
        if (sender is Player) sender.sendMessage(Component.text("[変更内容を確認して適用する]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/ccc npc-menu oage_shrine apply-selected-heads confirm $token")))
    }
    fun confirm(sender: CommandSender, token: String) {
        authorize(sender)
        val source = File(plugin.dataFolder, OageShrineShopConfig.CONFIG_PATH).readText(Charsets.UTF_8)
        val plan = confirmations.take(key(sender), token, digest(source), editor.selectionSnapshot().revision)
        val count = apply(plan.preset, plan.configHash)
        sender.sendMessage("選定済み$count 種類を適用しました。バックアップを作成し、購入履歴は保持しました。")
    }
    fun cancel(sender: CommandSender) { authorize(sender); confirmations.cancel(key(sender)); sender.sendMessage("選定データの適用を中止しました。販売設定は変更していません。") }
}
