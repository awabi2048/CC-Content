package jp.awabi2048.cccontent.features.npc.shop

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.error.MarkedYAMLException
import org.yaml.snakeyaml.nodes.*
import java.io.File
import java.nio.file.Path

/** Inspect the node tree before loading; preserves duplicate keys and source locations. */
object OageShrineShopConfig {
    const val CONFIG_PATH = "config/npc/oage_shrine.yml"
    const val MAX_ITEMS = 14
    const val MAX_TABS = 7
    data class ConfigData(val tabs: List<OageShrineShopTabDefinition>, val warnings: List<String> = emptyList())
    data class Inspection(val data: ConfigData?, val errors: List<String>, val warnings: List<String>)

    fun ensureDefaultFile(plugin: JavaPlugin) {
        if (!File(plugin.dataFolder, CONFIG_PATH).exists()) plugin.saveResource(CONFIG_PATH, false)
    }
    fun load(plugin: JavaPlugin): ConfigData {
        ensureDefaultFile(plugin)
        val result = inspect(File(plugin.dataFolder, CONFIG_PATH).toPath())
        check(result.errors.isEmpty()) { result.errors.joinToString("\n") }
        result.warnings.forEach { plugin.logger.warning(it) }
        return requireNotNull(result.data)
    }
    @JvmStatic fun validateConfigFile(path: Path): List<String> = inspect(path).errors
    fun validate(yaml: YamlConfiguration): List<String> = parse(yaml.saveToString(), CONFIG_PATH).errors
    @JvmStatic fun inspect(path: Path): Inspection = try {
        parse(path.toFile().readText(Charsets.UTF_8), path.toString())
    } catch (error: Exception) {
        Inspection(null, listOf("$path:1: 読込失敗: ${error.message}"), emptyList())
    }
    @JvmStatic fun parse(source: String, file: String): Inspection = Inspector(file).parse(source)

    private class Inspector(val file: String) {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val keyLines = java.util.IdentityHashMap<Node, Int>()
        val limitKeys = setOf("purchase_limit_daily", "purchase_limit_weekly", "purchase_limit_yearly")
        fun line(node: Node?): Int = (keyLines[node] ?: node?.startMark?.line ?: 0) + 1
        fun issue(node: Node?, path: String, message: String) = "$file:${line(node)}: $path: $message"
        fun fail(node: Node?, path: String, message: String) { errors += issue(node, path, message) }
        fun scalar(node: Node?): String? = (node as? ScalarNode)?.takeUnless { it.tag == Tag.NULL }?.value
        fun map(node: Node?, path: String): Map<String, Node> {
            if (node !is MappingNode) { fail(node, path, "項目と値の組で指定してください"); return emptyMap() }
            val result = linkedMapOf<String, Node>()
            node.value.forEach { tuple ->
                val key = scalar(tuple.keyNode)
                if (key == null || key == "<<") fail(tuple.keyNode, path, "複合キー・YAMLマージは使用できません")
                else {
                    keyLines[tuple.valueNode] = tuple.keyNode.startMark.line
                    val previous = result.put(key, tuple.valueNode)
                    if (previous != null) fail(tuple.keyNode, "$path.$key", "IDまたは項目が重複しています (最初の定義: ${line(previous)}行)")
                }
            }
            return result
        }
        fun checkTree(node: Node, path: String, seen: MutableSet<Node>) {
            if (!seen.add(node)) { fail(node, path, "YAMLエイリアスは使用できません"); return }
            when (node) {
                is MappingNode -> { map(node, path); node.value.forEach { checkTree(it.valueNode, "$path.${scalar(it.keyNode)}", seen) } }
                is SequenceNode -> node.value.forEachIndexed { i, child -> checkTree(child, "$path[$i]", seen) }
                is ScalarNode -> if (node.tag !in setOf(Tag.STR, Tag.INT, Tag.FLOAT, Tag.BOOL, Tag.NULL)) fail(node, path, "未対応のYAML型です")
            }
        }
        fun id(value: String, node: Node, path: String) {
            if (!value.matches(Regex("[a-zA-Z0-9_-]+"))) fail(node, path, "IDは英数字・_・-で指定してください")
        }
        fun unknown(fields: Map<String, Node>, allowed: Set<String>, path: String) {
            fields.filterKeys { it !in allowed }.forEach { (key, node) -> fail(node, "$path.$key", "不明な項目です") }
        }
        fun limits(fields: Map<String, Node>, path: String): List<Int?> = listOf("daily", "weekly", "yearly").map {
            val key = "purchase_limit_$it"
            val node = fields[key]
            val value = scalar(node)?.toIntOrNull()
            if (node != null && (value == null || value < 1)) fail(node, "$path.$key", "1以上の整数を指定してください")
            value
        }
        fun items(node: Node?, path: String, season: String, rotation: Boolean = false): List<OageShrineShopItemDefinition> {
            val fields = map(node, path)
            if (fields.isEmpty() && !rotation) fail(node, path, "商品を1件以上指定してください")
            val identities = mutableMapOf<String, Node>()
            return fields.entries.mapIndexed { index, (goodsId, itemNode) ->
                val p = "$path.$goodsId"
                id(goodsId, itemNode, p)
                if (index == (if (rotation) 10000 else MAX_ITEMS)) fail(itemNode, p, if (rotation) "日替わり候補は10000件以下で指定してください" else "商品数が表示枠 ($MAX_ITEMS) を超えています")
                val f = map(itemNode, p)
                unknown(f, limitKeys + setOf("price", "item_id", "name", "lore"), p)
                val price = scalar(f["price"])?.toDoubleOrNull()
                if (price == null || !price.isFinite() || price <= 0) fail(f["price"] ?: itemNode, "$p.price", "0より大きい有限の数値が必要です")
                val itemId = scalar(f["item_id"])?.trim().orEmpty()
                if (itemId.isBlank()) fail(f["item_id"] ?: itemNode, "$p.item_id", "アイテムIDが必要です")
                val sourceItem = parseSource(itemId)
                val identity = when (sourceItem) {
                    is HeadDatabaseShopItemSource -> "hdb:${sourceItem.hdbId.trimStart('0').ifEmpty { "0" }}"
                    is CustomItemShopItemSource -> {
                        val matches = jp.awabi2048.cccontent.items.CustomItemManager.getAllItemIds().filter { it == sourceItem.rawId || it.endsWith(".${sourceItem.rawId}") }
                        "custom:${matches.singleOrNull() ?: sourceItem.rawId}"
                    }
                }
                if (sourceItem is HeadDatabaseShopItemSource && !sourceItem.hdbId.matches(Regex("[0-9]+"))) fail(f["item_id"], "$p.item_id", "HeadDatabase IDは数字で指定してください")
                identities.putIfAbsent(identity, itemNode)?.let { original -> fail(itemNode, p, "同じページ内で商品 $itemId が重複しています (最初の定義: ${line(original)}行)") }
                val lore = when (val l = f["lore"]) {
                    null -> null
                    is ScalarNode -> if (l.tag == Tag.NULL) null else listOf(l.value)
                    is SequenceNode -> l.value.map { child -> scalar(child) ?: "".also { fail(child, "$p.lore", "文字列で指定してください") } }
                    else -> emptyList<String>().also { fail(l, "$p.lore", "文字列または文字列リストで指定してください") }
                }
                val l = limits(f, p)
                if (f["name"] != null && f["name"] !is ScalarNode) fail(f["name"], "$p.name", "文字列で指定してください")
                OageShrineShopItemDefinition(goodsId, price ?: 1.0, l[0], l[1], itemId, scalar(f["name"])?.takeIf { it.isNotBlank() }, sourceItem, l[2], season, lore)
            }
        }
        fun parse(source: String): Inspection {
            val rootNode = try {
                Yaml(LoaderOptions().apply { maxAliasesForCollections = 0; nestingDepthLimit = 40 }).compose(source.reader())
            } catch (e: MarkedYAMLException) {
                return Inspection(null, listOf("$file:${(e.problemMark?.line ?: 0) + 1}: YAML書式エラー: ${e.problem}"), emptyList())
            } catch (e: Exception) {
                return Inspection(null, listOf("$file:1: YAML書式エラー: ${e.message}"), emptyList())
            }
            if (rootNode == null) return Inspection(null, listOf("$file:1: 設定が空です"), emptyList())
            checkTree(rootNode, "root", java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Node, Boolean>()))
            if (errors.isNotEmpty()) return Inspection(null, errors, warnings)
            val root = map(rootNode, "root")
            unknown(root, setOf("config_version", "tabs"), "root")
            if ("config_version" in root && scalar(root["config_version"]) != "1") fail(root["config_version"], "config_version", "対応する設定バージョンは1です")
            val tabNodes = map(root["tabs"], "tabs")
            if (tabNodes.isEmpty()) fail(rootNode, "tabs", "タブを1件以上指定してください")
            val tabs = tabNodes.entries.mapIndexed { index, (tabId, tabNode) ->
                val p = "tabs.$tabId"
                id(tabId, tabNode, p)
                if (index == MAX_TABS) fail(tabNode, p, "タブ数が下部の表示枠 ($MAX_TABS) を超えています")
                val f = map(tabNode, p)
                unknown(f, limitKeys + setOf("display_name", "items", "seasons", "tab_id", "daily_rotation"), p)
                if ("tab_id" in f && scalar(f["tab_id"]) != tabId) fail(f["tab_id"], "$p.tab_id", "タブのキーと同じIDを指定するかtab_idを省略してください")
                if (("items" in f) == ("seasons" in f)) fail(tabNode, p, "items または seasons のどちらか一方を指定してください")
                val rotationNode = f["daily_rotation"]
                val rotation = scalar(rotationNode)?.toBooleanStrictOrNull() ?: false
                if (rotationNode != null && (rotationNode.tag != Tag.BOOL || scalar(rotationNode)?.toBooleanStrictOrNull() == null)) fail(rotationNode, "$p.daily_rotation", "true または false で指定してください")
                val blockedMonths = mutableSetOf<Int>()
                val seasons = f["seasons"]?.let { seasonNode ->
                    val groups = map(seasonNode, "$p.seasons")
                    if (groups.isEmpty()) fail(seasonNode, "$p.seasons", "季節を1件以上指定してください")
                    val monthOwners = mutableMapOf<Int, Node>()
                    groups.map { (seasonId, groupNode) ->
                        val sp = "$p.seasons.$seasonId"
                        id(seasonId, groupNode, sp)
                        val sf = map(groupNode, sp)
                        unknown(sf, setOf("months", "items", "display_name"), sp)
                        if (sf["display_name"] != null && sf["display_name"] !is ScalarNode) fail(sf["display_name"], "$sp.display_name", "文字列で指定してください")
                        val monthNode = sf["months"]
                        val months = if (monthNode is SequenceNode) monthNode.value.mapNotNull { child ->
                            val m = scalar(child)?.toIntOrNull()
                            if (m == null || m !in 1..12) { fail(child, "$sp.months", "月は1〜12の整数で指定してください"); null }
                            else {
                                monthOwners.putIfAbsent(m, child)?.let { previous -> blockedMonths += m; warnings += issue(child, "$sp.months", "$m 月が重複しています (最初の定義: ${previous.startMark.line + 1}行)。該当月の販売を停止します") }
                                m
                            }
                        }.toSet() else emptySet<Int>().also { fail(monthNode ?: groupNode, "$sp.months", "月をリスト形式 [1, 2, 3] で指定してください") }
                        if (months.isEmpty()) fail(monthNode ?: groupNode, "$sp.months", "月を1つ以上指定してください")
                        OageShrineShopSeason(seasonId, months, items(sf["items"], "$sp.items", seasonId, rotation), scalar(sf["display_name"])?.takeIf { it.isNotBlank() })
                    }
                }.orEmpty()
                val l = limits(f, p)
                OageShrineShopTabDefinition(tabId, l[0], l[1], f["items"]?.let { items(it, "$p.items", "default", rotation) }.orEmpty(), l[2], scalar(f["display_name"]) ?: if (tabId == "seasonal_head") "季節のヘッド" else tabId, seasons, blockedMonths, rotation)
            }
            return Inspection(if (errors.isEmpty()) ConfigData(tabs, warnings) else null, errors, warnings)
        }
    }
    private fun parseSource(value: String): OageShrineShopItemSource {
        val head = Regex("^(?:head_database:|hdb=|hdb:)(.*)$", RegexOption.IGNORE_CASE).matchEntire(value)
        return if (head != null) HeadDatabaseShopItemSource(head.groupValues[1].trim())
        else CustomItemShopItemSource(value.replace(Regex("^custom_item:", RegexOption.IGNORE_CASE), "").trim())
    }
}
