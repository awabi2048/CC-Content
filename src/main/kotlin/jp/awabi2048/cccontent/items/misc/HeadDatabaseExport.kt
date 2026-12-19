package jp.awabi2048.cccontent.items.misc

import org.bukkit.command.CommandSender
import org.bukkit.plugin.java.JavaPlugin
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Metadata only: never calls getHead/getItemHead, reload, or a download API. */
object HeadDatabaseExport {
    val categories = listOf("ALPHABET", "ANIMALS", "BLOCKS", "DECORATION", "FOOD_DRINKS", "HUMANS", "HUMANOID", "MISCELLANEOUS", "MONSTERS", "PLANTS")
    private val busy = AtomicBoolean(false)

    fun sample(api: Any, category: String, count: Int): List<String> {
        require(category in categories) { "未対応のカテゴリです" }
        require(count == 0 || count in 1..20) { "件数は1〜20で指定してください" }
        val method = api.javaClass.methods.firstOrNull {
            it.name == "getHeads" && it.parameterCount == 1 && it.parameterTypes[0].isEnum
        } ?: error("getHeads(CategoryEnum) APIがありません")
        val value = method.parameterTypes[0].enumConstants.firstOrNull { (it as Enum<*>).name == category }
            ?: error("HDBに指定カテゴリがありません")
        val heads = method.invoke(api, value) as? Collection<*> ?: error("HDBから一覧を取得できません（読み込み完了後に手動で再実行してください）")
        val outputCount = if (count == 0) heads.size else minOf(count, heads.size)
        return buildList {
            add("category=$category; available=${heads.size}; requested=$count; exported=${outputCount}")
            add("HDB ID\tname\tlore\ttags")
            heads.asSequence().take(outputCount).forEach { head ->
                checkNotNull(head) { "HDB一覧に空のデータがあります" }
                fun field(name: String) = head.javaClass.getField(name).get(head)
                add(listOf(field("id"), field("name"), field("lore"), field("tags")).joinToString("\t") { clean(it) })
            }
            if (heads.isEmpty()) add("一覧が空です。HDBの準備状況を確認してください。自動再試行はしません。")
        }
    }

    private fun clean(value: Any?): String = value?.toString().orEmpty().take(8192)
        .replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t")
        .filter { !it.isISOControl() }

    fun execute(plugin: JavaPlugin, sender: CommandSender, rawCategory: String, count: Int) {
        val category = rawCategory.uppercase(java.util.Locale.ROOT)
        require(category in categories) { "カテゴリ: ${categories.joinToString(", ")}" }
        require(count == 0 || count in 1..20) { "件数は1〜20で指定してください" }
        check(busy.compareAndSet(false, true)) { "書き出し処理が実行中です" }
        try {
            // HDB/Bukkit access stays on the command's server thread; only file I/O is asynchronous.
            val result = runCatching { sample(HeadDatabaseBridge.exportApi(plugin), category, count) }
            val lines = listOf("CC-Content HDB sample ${Instant.now()}",
                "HDB更新・再読み込み・自動再試行は実行しません。",
                "カテゴリ一覧APIを1回呼び出し、指定カテゴリを保存します（件数指定時のみ先頭件数に制限）。API内部の通信有無は保証できません。") +
                result.getOrElse { listOf("FAILED: ${clean(it.cause?.message ?: it.message)}") }
            val path = plugin.dataFolder.toPath().resolve("exports/head-database/heads-$category-${UUID.randomUUID()}.txt")
            plugin.server.scheduler.runTaskAsynchronously(plugin, Runnable {
                try {
                    Files.createDirectories(path.parent)
                    Files.write(path, lines, Charsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                    val message = "HDB書き出し${if (result.isSuccess) "完了" else "失敗（詳細はファイル参照）"}: $path"
                    plugin.logger.info(message)
                    if (plugin.isEnabled) plugin.server.scheduler.runTask(plugin, Runnable { sender.sendMessage(message) })
                } catch (error: Exception) {
                    plugin.logger.warning("HDBファイル保存失敗: $path: ${error.message}")
                    if (plugin.isEnabled) plugin.server.scheduler.runTask(plugin, Runnable { sender.sendMessage("§cHDBファイル保存に失敗しました。サーバーログを確認してください") })
                } finally { busy.set(false) }
            })
        } catch (error: Exception) { busy.set(false); throw error }
    }
}
