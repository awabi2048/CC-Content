package jp.awabi2048.cccontent.command

import org.bukkit.Location
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import jp.awabi2048.cccontent.featurestate.ContentFeatureCatalog
import jp.awabi2048.cccontent.featurestate.ContentFeatureState
import jp.awabi2048.cccontent.featurestate.FeatureStateResultType
import jp.awabi2048.cccontent.features.rank.command.RankCommand
import jp.awabi2048.cccontent.util.ContentLocalizationKeys

enum class ContentOperationalState {
    ENABLED,
    DISABLED,
    WARNING,
    FAILURE
}

data class ContentFeatureStatus(
    val configuredEnabled: Boolean,
    val operationalState: ContentOperationalState
)

/**
 * /cc-content メインコマンド
 * サブコマンド処理の分岐を担当
 */
class CCCommand(
    private val displayParticleCommand: DisplayParticleCommand,
    private val structureCommand: StructureCommand? = null,
    private val onReload: (() -> List<String>)? = null,
    private val onRestart: (() -> Unit)? = null,
    private val onClearBlockPlacementData: (() -> Unit)? = null,
    private val placementRecordingEnabledProvider: (() -> Boolean)? = null,
    private val onSetPlacementRecordingEnabled: ((Boolean, CommandSender) -> Unit)? = null,
    private val onClearFishingGrounds: (() -> Boolean)? = null,
    private val mobDefinitionIdsProvider: (() -> Collection<String>)? = null,
    private val onSummonMob: ((String, Location) -> Entity?)? = null,
    private val onUpdateDay: ((String?) -> Boolean)? = null,
    private val onCompleteOageDaily: ((Player) -> Boolean)? = null,
    private val npcMenuIdsProvider: (() -> Collection<String>)? = null,
    private val onOpenNpcMenu: ((String, Player) -> Boolean)? = null,
    private val onNpcMenuMaintenance: ((String, String) -> Boolean)? = null,
    private val contentStatusProvider: (() -> Map<String, ContentFeatureStatus>)? = null,
    private val onSetContentEnabled: ((String, Boolean) -> Unit)? = null,
    private val rankCommandProvider: (() -> RankCommand?)? = null,
    private val onSetDeliveryItem: ((String, String, Player) -> Unit)? = null,
    private val onShopPreview: ((String, String, String, Player) -> Unit)? = null,
    private val shopPreviewTargets: (() -> Map<String, List<String>>)? = null,
    private val onExportHeads: ((CommandSender, String, Int) -> Unit)? = null,
    private val onPreviewCandidates: ((Player, Int) -> Unit)? = null,
    private val onApplySelectedHeads: ((CommandSender) -> Unit)? = null,
    private val onConfirmSelectedHeads: ((CommandSender, String) -> Unit)? = null,
    private val onCancelSelectedHeads: ((CommandSender) -> Unit)? = null,
) : CommandExecutor, TabCompleter {
    
    override fun onCommand(
        sender: CommandSender,
        cmd: Command,
        label: String,
        args: Array<String>
    ): Boolean {
        // コマンド引数がない場合
        if (args.isEmpty()) {
            showHelp(sender)
            return true
        }
        
        // サブコマンド処理
        return when (args[0].lowercase()) {
            "reload" -> {
                handleReload(sender)
            }
            "restart" -> {
                handleRestart(sender)
            }
            "status" -> handleContentStatus(sender)
            "enable" -> handleContentStateChange(sender, args, true)
            "disable" -> handleContentStateChange(sender, args, false)
            "summon" -> {
                handleSummon(sender, args)
            }
            "particle" -> displayParticleCommand.execute(sender, args.drop(1).toTypedArray())
            "structure" -> {
                if (!hasAdminPermission(sender)) {
                    sender.sendMessage(ContentManagementI18n.text(sender, "no_permission"))
                    return true
                }
                val subArgs = args.drop(1).toTypedArray()
                structureCommand?.onCommand(sender, subArgs) ?: run {
                    sender.sendMessage("§cStructure command is not available")
                    true
                }
            }
            "debug" -> {
                handleDebug(sender, args)
            }
            "update_day" -> {
                handleUpdateDay(sender, args)
            }
            "npc-menu" -> {
                handleNpcMenu(sender, args)
            }
            "rank" -> {
                val rankCommand = rankCommandProvider?.invoke()
                if (rankCommand == null) {
                    sender.sendMessage("§cランク管理機能が利用できません")
                    true
                } else {
                    rankCommand.executeAdmin(sender, args.drop(1).toTypedArray())
                }
            }
            "help" -> {
                showHelp(sender)
                true
            }
            else -> {
                sender.sendMessage("§c不明なサブコマンド: ${args[0]}")
                showHelp(sender)
                true
            }
        }
    }

    private fun handleContentStatus(sender: CommandSender): Boolean {
        if (!hasManagementPermission(sender, "status")) {
            sender.sendMessage(ContentManagementI18n.text(sender, "no_permission"))
            return true
        }
        val statuses = contentStatusProvider?.invoke() ?: run {
            sender.sendMessage(ContentManagementI18n.text(sender, "save_failed", "reason" to "status provider unavailable"))
            return true
        }

        sender.sendMessage(ContentManagementI18n.text(sender, "status_header"))
        ContentFeatureCatalog.features.forEach { feature ->
            val state = checkNotNull(statuses[feature.id]) { "Missing runtime status: ${feature.id}" }
            sender.sendMessage(
                ContentManagementI18n.text(
                    sender,
                    "status_line",
                    "feature" to featureName(sender, feature.id),
                    "status" to stateText(sender, state.operationalState)
                )
            )
        }
        return true
    }

    private fun handleContentStateChange(sender: CommandSender, args: Array<String>, enabled: Boolean): Boolean {
        val permission = if (enabled) "enable" else "disable"
        if (!hasManagementPermission(sender, permission)) {
            sender.sendMessage(ContentManagementI18n.text(sender, "no_permission"))
            return true
        }
        if (args.size != 2) {
            sender.sendMessage(ContentManagementI18n.text(sender, "usage"))
            return true
        }

        val statuses = contentStatusProvider?.invoke() ?: run {
            sender.sendMessage(ContentManagementI18n.text(sender, "save_failed", "reason" to "status provider unavailable"))
            return true
        }
        val enabledIds = statuses.filterValues { it.configuredEnabled }.keys
        val state = ContentFeatureState(enabledIds)
        val result = if (enabled) state.enable(args[1]) else state.disable(args[1])
        val featureId = result.featureId

        when (result.resultType) {
            FeatureStateResultType.UNKNOWN_FEATURE -> {
                sender.sendMessage(ContentManagementI18n.text(sender, "unknown_feature", "feature" to args[1]))
            }
            FeatureStateResultType.NO_CHANGE -> {
                checkNotNull(featureId)
                sender.sendMessage(
                    ContentManagementI18n.text(
                        sender,
                        "already_set",
                        "feature" to featureName(sender, featureId),
                        "status" to stateText(sender, if (enabled) ContentOperationalState.ENABLED else ContentOperationalState.DISABLED)
                    )
                )
            }
            FeatureStateResultType.MISSING_DEPENDENCY -> {
                checkNotNull(featureId)
                sender.sendMessage(
                    ContentManagementI18n.text(
                        sender,
                        "enable_dependency_required",
                        "feature" to featureName(sender, featureId),
                        "dependencies" to featureNames(sender, result.relatedFeatureIds)
                    )
                )
            }
            FeatureStateResultType.ENABLED_DEPENDENCY -> {
                checkNotNull(featureId)
                sender.sendMessage(
                    ContentManagementI18n.text(
                        sender,
                        "disable_dependent_required",
                        "feature" to featureName(sender, featureId),
                        "dependents" to featureNames(sender, result.relatedFeatureIds)
                    )
                )
            }
            FeatureStateResultType.CHANGED -> {
                checkNotNull(featureId)
                if (enabled) {
                    val unavailableDependencies = ContentFeatureCatalog.resolve(featureId)
                        ?.dependencies
                        .orEmpty()
                        .filter { statuses[it]?.operationalState != ContentOperationalState.ENABLED }
                    if (unavailableDependencies.isNotEmpty()) {
                        sender.sendMessage(
                            ContentManagementI18n.text(
                                sender,
                                "enable_dependency_unavailable",
                                "feature" to featureName(sender, featureId),
                                "dependencies" to featureNames(sender, unavailableDependencies)
                            )
                        )
                        return true
                    }
                }
                val targetState = if (enabled) ContentOperationalState.ENABLED else ContentOperationalState.DISABLED
                sender.sendMessage(
                    ContentManagementI18n.text(
                        sender,
                        "change_started",
                        "feature" to featureName(sender, featureId),
                        "status" to stateText(sender, targetState)
                    )
                )
                try {
                    checkNotNull(onSetContentEnabled) { "content state writer unavailable" }.invoke(featureId, enabled)
                    sender.sendMessage(
                        ContentManagementI18n.text(
                            sender,
                            "change_success",
                            "feature" to featureName(sender, featureId),
                            "status" to stateText(sender, targetState)
                        )
                    )
                } catch (e: Exception) {
                    sender.sendMessage(ContentManagementI18n.text(sender, "save_failed", "reason" to (e.message ?: e.javaClass.simpleName)))
                    e.printStackTrace()
                }
            }
        }
        return true
    }

    private fun hasManagementPermission(sender: CommandSender, operation: String): Boolean =
        sender.hasPermission("cc-content.$operation") || sender.hasPermission("cc-content.admin") || sender.isOp

    private fun hasAdminPermission(sender: CommandSender): Boolean =
        sender.hasPermission("cc-content.admin") || sender.isOp

    // CC-Systemカタログにcontent_management.feature.cropsが存在しない場合でも/ccc statusを継続するため、
    // 不足時はContentFeatureCatalogのdisplayNameへフォールバックする。本来はCC-System側へのキー追加が必要であり、
    // ここでは欠損を警告ログとして記録し、コマンド自体のERROR化を防ぐ暫定橋渡しとする。
    private fun featureName(sender: CommandSender, featureId: String): String {
        val key = ContentLocalizationKeys.optionalText("content_management.feature.$featureId", "content_management.")
        if (key != null) return ContentManagementI18n.text(sender, key)
        Bukkit.getLogger().warning("[CC-Content] missing localization key: content_management.feature.$featureId (CC-Systemカタログへの追加が必要です。一時的にdisplayNameを使用します)")
        return ContentFeatureCatalog.resolve(featureId)?.displayName ?: featureId
    }

    private fun featureNames(sender: CommandSender, featureIds: List<String>): String =
        featureIds.joinToString("、") { featureName(sender, it) }

    private fun stateText(sender: CommandSender, state: ContentOperationalState): String =
        ContentManagementI18n.text(sender, "state.${state.name.lowercase()}")

    private fun handleSummon(sender: CommandSender, args: Array<String>): Boolean {
        if (!sender.hasPermission("cc-content.admin")) {
            sender.sendMessage("§c権限がありません")
            return false
        }

        if (onSummonMob == null || mobDefinitionIdsProvider == null) {
            sender.sendMessage("§cモブ召喚機能が利用できません")
            return false
        }

        if (args.size != 2 && args.size != 5) {
            sender.sendMessage("§c使用法: /ccc summon <mob_definition_id> [<x> <y> <z>]")
            return false
        }

        val definitionId = args[1]
        if (!mobDefinitionIdsProvider.invoke().contains(definitionId)) {
            sender.sendMessage("§c未定義の mob_definition です: $definitionId")
            return false
        }

        val location = if (args.size == 2) {
            CommandLocationResolver.senderLocation(sender)?.clone() ?: run {
                sender.sendMessage("§c座標省略は位置を持つ実行者のみ使用できます")
                return false
            }
        } else {
            try {
                CommandLocationResolver.resolve(sender, args[2], args[3], args[4])
            } catch (e: IllegalArgumentException) {
                sender.sendMessage("§c${e.message}")
                return false
            }
        }

        val entity = onSummonMob.invoke(definitionId, location)
        if (entity == null) {
            sender.sendMessage("§cモブの召喚に失敗しました: $definitionId")
            return false
        }

        sender.sendMessage(
            "§aモブを召喚しました: id=${definitionId}, type=${entity.type}, world=${location.world?.name}, x=${formatCoord(location.x)}, y=${formatCoord(location.y)}, z=${formatCoord(location.z)}"
        )
        return true
    }

    private fun handleDebug(sender: CommandSender, args: Array<String>): Boolean {
        if (!sender.hasPermission("cc-content.admin")) {
            sender.sendMessage("§c権限がありません")
            return false
        }

        if (args.size < 2) {
            sender.sendMessage(ContentManagementI18n.text(sender, "debug.usage"))
            return false
        }

        val mode = args[1].lowercase()

        return when (mode) {
            "clear_block_placement_data" -> handleClearBlockPlacementData(sender, args)
            "placement_recording" -> handlePlacementRecording(sender, args)
            "clear_fishing_grounds" -> handleClearFishingGrounds(sender, args)
            "complete_oage_daily" -> handleCompleteOageDaily(sender, args)
            else -> {
                sender.sendMessage(ContentManagementI18n.text(sender, "debug.unknown_mode", "mode" to mode))
                false
            }
        }
    }

    private fun handleClearFishingGrounds(sender: CommandSender, args: Array<String>): Boolean {
        if (args.size != 2) {
            sender.sendMessage(ContentManagementI18n.text(sender, "debug.fishing_ground.usage"))
            return false
        }
        if (onClearFishingGrounds?.invoke() != true) {
            sender.sendMessage(ContentManagementI18n.text(sender, "debug.fishing_ground.unavailable"))
            return false
        }
        sender.sendMessage(ContentManagementI18n.text(sender, "debug.fishing_ground.cleared"))
        return true
    }

    private fun handlePlacementRecording(sender: CommandSender, args: Array<String>): Boolean {
        if (args.size != 3) {
            sender.sendMessage(ContentManagementI18n.text(sender, "debug.placement_recording.usage"))
            return false
        }
        val provider = placementRecordingEnabledProvider
        val setter = onSetPlacementRecordingEnabled
        if (provider == null || setter == null) {
            sender.sendMessage(ContentManagementI18n.text(sender, "debug.placement_recording.unavailable"))
            return false
        }

        return when (args[2].lowercase()) {
            "status" -> {
                sender.sendMessage(
                    ContentManagementI18n.text(
                        sender,
                        "debug.placement_recording.status",
                        "status" to placementRecordingStateText(sender, provider.invoke())
                    )
                )
                true
            }
            "enable", "disable" -> {
                val enabled = args[2].equals("enable", ignoreCase = true)
                setter.invoke(enabled, sender)
                sender.sendMessage(
                    ContentManagementI18n.text(
                        sender,
                        "debug.placement_recording.changed",
                        "status" to placementRecordingStateText(sender, enabled)
                    )
                )
                true
            }
            else -> {
                sender.sendMessage(ContentManagementI18n.text(sender, "debug.placement_recording.usage"))
                false
            }
        }
    }

    private fun placementRecordingStateText(sender: CommandSender, enabled: Boolean): String =
        ContentManagementI18n.text(
            sender,
            "debug.placement_recording.state.${if (enabled) "enabled" else "disabled"}"
        )

    private fun handleCompleteOageDaily(sender: CommandSender, args: Array<String>): Boolean {
        if (!sender.hasPermission("cc-content.admin")) {
            sender.sendMessage("§c権限がありません")
            return false
        }
        if (onCompleteOageDaily == null) {
            sender.sendMessage("§cおあげちゃんアルバイトのデバッグ機能が利用できません")
            return false
        }
        if (args.size !in 2..3) {
            sender.sendMessage("§c使用法: /ccc debug complete_oage_daily [player]")
            return false
        }
        val target = if (args.size == 3) {
            Bukkit.getPlayerExact(args[2]) ?: run {
                sender.sendMessage("§cプレイヤーが見つかりません: ${args[2]}")
                return false
            }
        } else {
            sender as? Player ?: run {
                sender.sendMessage("§cプレイヤー名を指定してください")
                return false
            }
        }
        if (!onCompleteOageDaily.invoke(target)) {
            sender.sendMessage("§cおあげちゃんアルバイトを完了扱いにできませんでした")
            return false
        }
        sender.sendMessage("§aおあげちゃんアルバイトを完了扱いにしました: ${target.name}")
        return true
    }

    private fun handleNpcMenu(sender: CommandSender, args: Array<String>): Boolean {
        if (args.getOrNull(2)?.equals("apply-selected-heads", ignoreCase = true) == true) {
            if (!hasAdminPermission(sender)) { sender.sendMessage("§c権限がありません"); return true }
            val action = args.getOrNull(3)?.lowercase()
            val valid = args[1] == "oage_shrine" && when(action) {
                null -> args.size == 3
                "cancel" -> args.size == 4
                "confirm" -> args.size == 5 && args[4].matches(Regex("[a-f0-9]{12}"))
                else -> false
            }
            if (!valid) { sender.sendMessage("§c使用法: /ccc npc-menu oage_shrine apply-selected-heads [confirm <確認番号>|cancel]"); return true }
            runCatching {
                when(action) {
                    "confirm" -> checkNotNull(onConfirmSelectedHeads) { "適用機能が利用できません" }.invoke(sender, args[4])
                    "cancel" -> checkNotNull(onCancelSelectedHeads) { "適用機能が利用できません" }.invoke(sender)
                    else -> checkNotNull(onApplySelectedHeads) { "適用機能が利用できません" }.invoke(sender)
                }
            }.onFailure { sender.sendMessage("§c選定データ適用失敗: ${it.message}") }
            return true
        }
        if (args.getOrNull(2)?.equals("preview-candidates", ignoreCase = true) == true) {
            if (!hasAdminPermission(sender)) { sender.sendMessage("§c権限がありません"); return true }
            if (args.size != 4 || args[1] != "oage_shrine") {
                sender.sendMessage("§c使用法: /ccc npc-menu oage_shrine preview-candidates <1〜12月>"); return true
            }
            val player = sender as? Player ?: run { sender.sendMessage("§cプレイヤーから実行してください"); return true }
            runCatching {
                val month = args[3].toIntOrNull() ?: error("月は1〜12で指定してください")
                require(month in 1..12) { "月は1〜12で指定してください" }
                checkNotNull(onPreviewCandidates) { "候補確認機能が利用できません" }.invoke(player, month)
            }.onFailure { sender.sendMessage("§c候補確認を開けません: ${it.message}") }
            return true
        }
        if (args.getOrNull(2)?.equals("export-heads", ignoreCase = true) == true) {
            if (!hasAdminPermission(sender)) { sender.sendMessage("§c権限がありません"); return true }
            if (args.size !in 4..5 || args[1] != "oage_shrine") {
                sender.sendMessage("§c使用法: /ccc npc-menu oage_shrine export-heads <category> [1〜20件・省略時カテゴリ全件]")
                return true
            }
            runCatching {
                val count = if (args.size == 5) args[4].toIntOrNull() ?: error("件数は整数で指定してください") else 0
                require(args.size == 4 || count in 1..20) { "件数は1〜20で指定してください" }
                checkNotNull(onExportHeads) { "書き出し機能が利用できません" }.invoke(sender, args[3], count)
            }.onFailure { sender.sendMessage("§c${it.message}") }
            return true
        }
        if (args.getOrNull(2)?.equals("preview", ignoreCase = true) == true) {
            if (!hasAdminPermission(sender)) { sender.sendMessage("§c権限がありません"); return true }
            if (args.size != 5) {
                sender.sendMessage("§c使用法: /ccc npc-menu oage_shrine preview <tab_id> <season_id>")
                return true
            }
            val player = sender as? Player ?: run { sender.sendMessage("§cプレビューはプレイヤーから実行してください"); return true }
            try {
                checkNotNull(onShopPreview) { "プレビュー機能が利用できません" }.invoke(args[1], args[3], args[4], player)
            } catch (error: Exception) { sender.sendMessage("§cプレビューを開けません: ${error.message}") }
            return true
        }
        if (args.getOrNull(2)?.equals("set-delivery-item", ignoreCase = true) == true) {
            if (!hasAdminPermission(sender)) {
                sender.sendMessage("§c権限がありません")
                return true
            }
            if (args.size != 4) {
                sender.sendMessage("§c使用法: /ccc npc-menu oage_shrine set-delivery-item boxed_daiginjo")
                return true
            }
            val player = sender as? Player ?: run {
                sender.sendMessage("§c完成品のヘッドを持ったプレイヤーから実行してください。")
                return true
            }
            try {
                checkNotNull(onSetDeliveryItem) { "奉納品の登録機能が利用できません" }.invoke(args[1], args[3], player)
                sender.sendMessage("§a奉納品 ${args[3]} を登録しました。持っているアイテムは消費しません。")
            } catch (error: Exception) {
                sender.sendMessage("§c奉納品を登録できませんでした: ${error.message}")
                Bukkit.getLogger().warning("[CC-Content] 奉納品の登録失敗: ${error.message}")
            }
            return true
        }
        if (!sender.hasPermission("cc-content.npc.menu.open")) {
            sender.sendMessage("§c権限がありません")
            return true
        }

        if (onOpenNpcMenu == null) {
            sender.sendMessage("§cNPCメニュー機能が利用できません")
            return true
        }

        if (args.size !in 2..3) {
            sender.sendMessage("§c使用法: /ccc npc-menu <menu_id> [player]")
            return true
        }

        val menuId = args[1]
        val maintenanceAction = args.getOrNull(2)?.lowercase()
        if (maintenanceAction == "reset-delivery") {
            sender.sendMessage("§e奉納は利用成功から7日間の個別クールタイムへ変更しました。reset-delivery は廃止済みです。cronから削除してください。")
            return true
        }
        if (maintenanceAction == "reset-part-time" || maintenanceAction == "reset-shop-daily" || maintenanceAction == "reset-shop-weekly") {
            if (onNpcMenuMaintenance == null || !onNpcMenuMaintenance.invoke(menuId, maintenanceAction)) {
                sender.sendMessage("§cNPCメニューのリセットに失敗しました: $maintenanceAction")
                return true
            }
            sender.sendMessage("§aNPCメニューの状態をリセットしました: $maintenanceAction")
            return true
        }

        val target = if (args.size == 3) {
            Bukkit.getPlayerExact(args[2]) ?: run {
                sender.sendMessage("§cプレイヤーが見つかりません: ${args[2]}")
                return true
            }
        } else {
            sender as? Player ?: run {
                sender.sendMessage("§cプレイヤー名を指定してください")
                return true
            }
        }

        if (!onOpenNpcMenu.invoke(menuId, target)) {
            sender.sendMessage("§cNPCメニューを開けませんでした: $menuId")
        }
        return true
    }

    private fun handleUpdateDay(sender: CommandSender, args: Array<String>): Boolean {
        if (!sender.hasPermission("cc-content.admin")) {
            sender.sendMessage("§c権限がありません")
            return false
        }

        if (onUpdateDay == null) {
            sender.sendMessage("§c日付更新機能が利用できません")
            return false
        }

        if (args.size > 2) {
            sender.sendMessage("§c使用法: /ccc update_day [arena]")
            return false
        }

        val target = args.getOrNull(1)?.lowercase()
        if (target != null && target != "arena") {
            sender.sendMessage("§c不明な更新対象です: $target")
            sender.sendMessage("§7現在指定できるのは arena のみです")
            return false
        }

        if (target == null) {
            sender.sendMessage("§6日付更新を実行中...")
        } else {
            sender.sendMessage("§6日付更新を実行中: $target")
        }

        val result = onUpdateDay.invoke(target)
        if (!result) {
            sender.sendMessage("§c日付更新に失敗しました")
            return false
        }

        sender.sendMessage(if (target == null) "§a日付更新を完了しました" else "§a日付更新を完了しました: $target")
        return true
    }

    private fun handleClearBlockPlacementData(sender: CommandSender, args: Array<String>): Boolean {
        if (!sender.hasPermission("cc-content.admin")) {
            sender.sendMessage("§c権限がありません")
            return false
        }

        if (args.size != 2) {
            sender.sendMessage("§c使用法: /ccc debug clear_block_placement_data")
            return false
        }

        if (onClearBlockPlacementData == null) {
            sender.sendMessage("§cブロック設置データ削除機能が利用できません")
            return false
        }

        try {
            sender.sendMessage("§6ブロック設置データを削除中...")
            onClearBlockPlacementData.invoke()
            sender.sendMessage("§aブロック設置データを削除しました")
            return true
        } catch (e: Exception) {
            sender.sendMessage("§c削除中にエラーが発生しました: ${e.message}")
            e.printStackTrace()
            return false
        }
    }
    
    /**
     * reload コマンドを処理
     */
    private fun handleReload(sender: CommandSender): Boolean {
        // 権限確認
        if (!sender.hasPermission("cc-content.admin")) {
            sender.sendMessage("§c権限がありません")
            return false
        }
        
        if (onReload == null) {
            sender.sendMessage("§cリロード機能が利用できません")
            return false
        }

        try {
            sender.sendMessage("§6config を再読込中...")
            val warnings = onReload.invoke()
            sender.sendMessage("§aconfig を再読込しました")
            warnings.forEach { sender.sendMessage("§e[設定警告] $it") }
            return true
        } catch (e: Exception) {
            e.message.orEmpty().lineSequence().forEach { sender.sendMessage("§c$it") }
            e.printStackTrace()
            return false
        }
    }

    private fun handleRestart(sender: CommandSender): Boolean {
        if (!sender.hasPermission("cc-content.admin")) {
            sender.sendMessage("§c権限がありません")
            return false
        }

        if (onRestart == null) {
            sender.sendMessage("§c再起動機能が利用できません")
            return false
        }

        try {
            sender.sendMessage("§6CC-Content を再起動中...")
            onRestart.invoke()
            sender.sendMessage("§aCC-Content を再起動しました")
            return true
        } catch (e: Exception) {
            sender.sendMessage("§c再起動中にエラーが発生しました: ${e.message}")
            e.printStackTrace()
            return false
        }
    }
    
    private fun showHelp(sender: CommandSender) {
         sender.sendMessage("""
              §6§l=== CC-Content コマンド一覧 ===
              §f/cc give <player> <feature.id> [amount]
              §7  - 登録済みアイテムを統合管理コマンドから付与します
              
                 §f/ccc reload
                 §7  - config 配下の設定を再読込します

                 §f/ccc restart
                 §7  - プラグインを再起動相当に再初期化します

               §f/ccc summon <mob_definition_id> [<x> <y> <z>]
               §7  - 共通 mob_definition からモブを召喚します
               §7  - 座標省略時は実行者の現在地で召喚します
               §7  - 例: /ccc summon zombie_leap_only ~ ~ ~
               §7  - 例: /ccc summon zombie_leap_only

               §f/ccc particle <pattern> [<x> <y> <z>] [<dx> <dy> <dz> <speed> <count> [normal|force]]
               §7  - 素材・拡縮・回転・運動を組み合わせた単一BlockDisplay粒子を表示します

               §f/ccc debug clear_block_placement_data
               §7  - プレイヤー設置ブロック判定データを削除します

              §f/ccc debug complete_oage_daily [player]
              §7  - おあげちゃんアルバイトを完了扱いにします

              §f/ccc update_day [arena]
              §7  - 日付更新処理を実行します

              §f/ccc npc-menu <menu_id> [player]
              §7  - NPCメニューを開きます

              §f/ccc npc-menu oage_shrine set-delivery-item boxed_daiginjo
              §7  - メインハンドの完成品ヘッドを奉納品として登録します（管理者用）

              §f/ccc npc-menu oage_shrine apply-selected-heads [confirm <確認番号>|cancel] （変更確認後に適用）
              §f/ccc npc-menu oage_shrine preview-candidates <month> （ヘッド選定）
              §f/ccc npc-menu oage_shrine export-heads <category> [count]
              §f/ccc npc-menu oage_shrine preview <tab_id> <season_id>
              §7  - 季節の商品を時計変更なしで閲覧します（管理者用・交換不可）
               
               §f/arenaa §7- アリーナ管理コマンド
               §f/sukima_dungeon §7- スキマダンジョンコマンド
           """.trimIndent())
      }
     
     override fun onTabComplete(
         sender: CommandSender,
         cmd: Command,
         alias: String,
         args: Array<String>
     ): List<String> {
         if (args.isEmpty()) return emptyList()
         
          // サブコマンド補完（/cc-content [ここ]）
          if (args.size == 1) {
              val prefix = args[0].lowercase()
               val candidates = mutableListOf("help")
                 if (hasManagementPermission(sender, "status")) candidates.add("status")
                 if (hasManagementPermission(sender, "enable")) candidates.add("enable")
                 if (hasManagementPermission(sender, "disable")) candidates.add("disable")
                 if (sender.hasPermission(DisplayParticleCommand.PERMISSION)) candidates.add("particle")
                 if (sender.hasPermission("cc-content.admin")) {
                     candidates.add("rank")
                     candidates.add("reload")
                     candidates.add("restart")
                     candidates.add("summon")
                     candidates.add("structure")
                     candidates.add("debug")
                     candidates.add("update_day")
                }
                if (sender.hasPermission("cc-content.npc.menu.open")) {
                    candidates.add("npc-menu")
                }
                return candidates.filter { it.startsWith(prefix) }
            }
         
         // サブコマンドの引数補完
         return when (args[0].lowercase()) {
             "enable", "disable" -> {
                 if (args.size != 2) return emptyList()
                 val permission = if (args[0].equals("enable", ignoreCase = true)) "enable" else "disable"
                 if (!hasManagementPermission(sender, permission)) return emptyList()
                 val statuses = contentStatusProvider?.invoke().orEmpty()
                 val targetEnabled = args[0].equals("enable", ignoreCase = true)
                 ContentFeatureCatalog.features
                     .asSequence()
                     .filter { feature ->
                         val enabled = statuses[feature.id]?.configuredEnabled == true
                         enabled != targetEnabled
                     }
                     .map { it.id }
                     .filter { it.startsWith(args[1], ignoreCase = true) }
                     .toList()
             }
               "debug" -> {
                   if (!hasAdminPermission(sender)) return emptyList()
                   when (args.size) {
                      2 -> listOf(
                          "clear_block_placement_data",
                          "placement_recording",
                          "clear_fishing_grounds",
                          "complete_oage_daily"
                      )
                          .filter { it.startsWith(args[1].lowercase()) }
                      3 -> {
                          when (args[1].lowercase()) {
                              "placement_recording" -> listOf("enable", "disable", "status")
                                  .filter { it.startsWith(args[2].lowercase()) }
                              "complete_oage_daily" -> Bukkit.getOnlinePlayers().map { it.name }.filter { it.startsWith(args[2], ignoreCase = true) }
                             else -> emptyList()
                         }
                     }
                      else -> emptyList()
                   }
               }
               "update_day" -> {
                   if (!hasAdminPermission(sender)) return emptyList()
                   when (args.size) {
                       2 -> listOf("arena").filter { it.startsWith(args[1], ignoreCase = true) }
                       else -> emptyList()
                   }
               }
              "summon" -> {
                   if (!hasAdminPermission(sender)) return emptyList()
                   when (args.size) {
                      2 -> mobDefinitionIdsProvider?.invoke().orEmpty().sorted().filter { it.startsWith(args[1], ignoreCase = true) }
                      3, 4, 5 -> listOf("~", "~1", "~-1").filter { it.startsWith(args[args.lastIndex]) }
                      else -> emptyList()
                  }
              }
              "particle" -> displayParticleCommand.complete(sender, args.drop(1).toTypedArray())
              "structure" -> {
                  if (!hasAdminPermission(sender)) return emptyList()
                  val subArgs = args.drop(1).toTypedArray()
                  structureCommand?.onTabComplete(sender, cmd, subArgs).orEmpty()
              }
               "npc-menu" -> {
                   if (!sender.hasPermission("cc-content.npc.menu.open") && !hasAdminPermission(sender)) return emptyList()
                   when (args.size) {
                       2 -> npcMenuIdsProvider?.invoke().orEmpty().sorted().filter { it.startsWith(args[1], ignoreCase = true) }
                       3 -> (listOf("reset-part-time", "reset-shop-daily", "reset-shop-weekly") + (if (hasAdminPermission(sender) && args[1] == "oage_shrine") listOf("set-delivery-item", "preview", "export-heads", "preview-candidates", "apply-selected-heads") else emptyList()) + Bukkit.getOnlinePlayers().map { it.name }).filter { it.startsWith(args[2], ignoreCase = true) }
                       4 -> if (hasAdminPermission(sender) && args[1] == "oage_shrine") {
                           when (args[2].lowercase()) {
                               "apply-selected-heads" -> listOf("confirm", "cancel").filter { it.startsWith(args[3], ignoreCase = true) }
                               "set-delivery-item" -> listOf("boxed_daiginjo").filter { it.startsWith(args[3], ignoreCase = true) }
                               "preview-candidates" -> (1..12).map { it.toString() }.filter { it.startsWith(args[3]) }
                               "export-heads" -> jp.awabi2048.cccontent.items.misc.HeadDatabaseExport.categories.filter { it.startsWith(args[3], ignoreCase = true) }
                               "preview" -> shopPreviewTargets?.invoke().orEmpty().keys.filter { it.startsWith(args[3], ignoreCase = true) }
                               else -> emptyList()
                           }
                       } else emptyList()
                       5 -> if (hasAdminPermission(sender) && args[1] == "oage_shrine" && args[2].equals("preview", ignoreCase = true)) shopPreviewTargets?.invoke().orEmpty()[args[3]].orEmpty().filter { it.startsWith(args[4], ignoreCase = true) } else emptyList()
                       else -> emptyList()
                   }
               }
              "rank" -> {
                  if (!hasAdminPermission(sender)) return emptyList()
                  rankCommandProvider?.invoke()
                      ?.completeAdmin(sender, args.drop(1).toTypedArray())
                      .orEmpty()
              }
              else -> emptyList()
          }
      }

    private fun formatCoord(value: Double): String {
        return String.format(java.util.Locale.ROOT, "%.2f", value)
    }

}
