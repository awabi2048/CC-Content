package jp.awabi2048.cccontent.features.npc.shop

import jp.awabi2048.cccontent.gui.ManagedMenuPresenter

import com.awabi2048.ccsystem.CCSystem
import com.awabi2048.ccsystem.api.gui.GuiLoreLine
import com.awabi2048.ccsystem.api.gui.GuiLoreBlock
import com.awabi2048.ccsystem.api.gui.GuiLoreSpec
import jp.awabi2048.cccontent.economy.ContentEconomyBridge
import jp.awabi2048.cccontent.gui.GuiMenuItems
import jp.awabi2048.cccontent.gui.MenuEventGuards
import jp.awabi2048.cccontent.gui.OwnedMenuHolder
import jp.awabi2048.cccontent.util.ContentLocaleResolver
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

class OageShrineShopMenuService(
    private val plugin: JavaPlugin,
    private val state: OageShrineShopState,
    private val backToParent: (Player) -> Unit = ManagedMenuPresenter::close
) : Listener {
    private var tabs: List<OageShrineShopTabDefinition> = emptyList()
    private val rotation = OageShrineDailyRotation(java.io.File(plugin.dataFolder, "data/npc/oage_shrine_rotation.yml"))

    private fun month(): Int = CCSystem.getAPI().getSharedClockService().currentDate().monthValue

    private fun activeItems(tab: OageShrineShopTabDefinition): List<OageShrineShopItemDefinition> {
        val date = CCSystem.getAPI().getSharedClockService().currentDate()
        val pool = tab.activeItems(date.monthValue)
        return if (tab.dailyRotation) rotation.schedule(tab.tabId, date) { tab.activeItems(it.monthValue) }.getValue(date) else pool
    }
    private fun available(tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition): Boolean = runCatching {
        tabs.any { it === tab } && !tab.hasConflict(month()) && activeItems(tab).any { it === item }
    }.onFailure { plugin.logger.warning("日替わり商品の確認失敗: ${it.message}") }.getOrDefault(false)

    fun reload() {
        val loaded = OageShrineShopConfig.load(plugin).tabs
        val aliases = plugin.getResource("config/npc/oage_shrine_legacy_hdb.tsv")?.bufferedReader(Charsets.UTF_8)?.use { reader ->
            reader.readLines().filter { it.isNotBlank() }.associate { line -> val p = line.split('\t'); p[0] to p[1] }
        }.orEmpty()
        state.migrateYearlyHeadKeys(loaded, aliases)
        rotation.reload()
        tabs = loaded
    }

    fun applySelectedCatalog(preset: String, expectedHash: String? = null): Int {
        val file = java.io.File(plugin.dataFolder, OageShrineShopConfig.CONFIG_PATH)
        val before = file.readText(Charsets.UTF_8)
        check(expectedHash == null || jp.awabi2048.cccontent.features.npc.selection.HeadSelectionApplyController.digest(before) == expectedHash) { "確認後に販売設定が変更されました" }
        val merged = OageShrineSelectedCatalog.merge(before, preset)
        val replacement = requireNotNull(OageShrineShopConfig.parse(merged, file.path).data).tabs
        state.migrateYearlyHeadKeys(tabs + replacement)
        val backup = java.io.File(file.parentFile, "backups/oage_shrine-before-selection-${System.currentTimeMillis()}-${UUID.randomUUID()}.yml")
        java.nio.file.Files.createDirectories(backup.parentFile.toPath())
        java.nio.file.Files.copy(file.toPath(), backup.toPath())
        fun save(text: String) {
            val temp = java.nio.file.Files.createTempFile(file.parentFile.toPath(), "shrine-config-", ".tmp")
            try {
                java.nio.file.Files.writeString(temp, text, Charsets.UTF_8)
                try { java.nio.file.Files.move(temp, file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
                catch (_: java.nio.file.AtomicMoveNotSupportedException) { java.nio.file.Files.move(temp, file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            } finally { java.nio.file.Files.deleteIfExists(temp) }
        }
        save(merged)
        try { reload() } catch (error: Exception) { save(before); reload(); throw error }
        plugin.logger.info("選定ヘッドを適用しました。旧設定: $backup")
        return replacement.first { it.tabId == "seasonal_head" }.seasons.flatMap { it.items }.map(OageShrineDailyRotation::identity).distinct().size
    }

    fun open(player: Player) {
        openShop(player, tabs.firstOrNull()?.tabId ?: return)
    }

    fun previewTargets(): Map<String, List<String>> = OageShrineShopPreview.targets(tabs)

    fun openPreview(player: Player, tabId: String, seasonId: String) {
        require(player.isOp || player.hasPermission("cc-content.admin")) { "管理者専用の機能です" }
        val target = OageShrineShopPreview.select(tabs, tabId, seasonId)
        val holder = PreviewHolder(player.uniqueId)
        val inventory = Bukkit.createInventory(holder, SIZE, legacy("§8プレビュー: ${target.label.replace('&', '§')}"))
        holder.backingInventory = inventory
        GuiMenuItems.fillFramed(inventory)
        inventory.setItem(4, GuiMenuItems.icon(Material.SPYGLASS, "§e閲覧専用プレビュー", listOf(
            GuiLoreLine.Text("§7${target.label.replace('&', '§')}"),
            GuiLoreLine.Text(if (target.months.isEmpty()) "§7常設" else "§7表示月: ${target.months.joinToString(", ")}"),
            GuiLoreLine.Text("§c購入・アイテム取得はできません")
        )))
        inventory.setItem(SHOP_BACK_SLOT, GuiMenuItems.backButton("§c閉じる"))
        (PREVIOUS_SLOTS + NEXT_SLOTS).forEach { inventory.setItem(it, GuiMenuItems.backgroundPane(Material.LIGHT_GRAY_STAINED_GLASS_PANE)) }
        val tabIndex = tabs.indexOf(target.tab)
        TAB_SLOTS.getOrNull(tabIndex)?.let { inventory.setItem(it, GuiMenuItems.icon(Material.PLAYER_HEAD, "§d${target.label.replace('&', '§')}")) }
        CONTENT_SLOTS.forEachIndexed { index, slot ->
            val item = target.items.getOrNull(index)
            if (item == null) inventory.setItem(slot, emptyShopItem())
            else {
                val resolved = runCatching {
                    item.source.resolve(plugin, player)?.clone()?.also { stack ->
                        val meta = requireNotNull(stack.itemMeta)
                        OageShrineShopItemAppearance.apply(meta, item)
                        val lore = meta.lore().orEmpty().toMutableList()
                        lore += legacy("§7初穂料: ${ContentEconomyBridge.formatAcorn(item.price)}")
                        lore += legacy("§7商品ID: ${item.goodsId}")
                        lore += legacy("§cプレビュー専用・交換不可")
                        meta.lore(lore)
                        stack.itemMeta = meta
                    }
                }.onFailure { plugin.logger.warning("[Oage Shrine Preview] ${item.goodsId}: ${it.message}") }.getOrNull()
                inventory.setItem(slot, resolved ?: GuiMenuItems.icon(Material.BEDROCK, "§c商品を取得できません", listOf(GuiLoreLine.Text("§7商品ID: ${item.goodsId}"), GuiLoreLine.Text("§7アイテムID: ${item.itemId}"))))
            }
        }
        ManagedMenuPresenter.open(player, inventory)
    }

    fun openShop(player: Player, tabId: String) = openShopDate(player, tabId, null)

    private fun openShopDate(player: Player, tabId: String, requestedDate: java.time.LocalDate?) {
        val tab = tabs.firstOrNull { it.tabId == tabId } ?: tabs.firstOrNull() ?: return
        val today = CCSystem.getAPI().getSharedClockService().currentDate()
        val date = if (tab.dailyRotation) (requestedDate ?: today).coerceIn(today, today.plusDays(7)) else today
        val holder = ShopHolder(player.uniqueId, tab, date)
        val inventory = Bukkit.createInventory(holder, SIZE, legacy(text(player, "title.shop")))
        holder.backingInventory = inventory
        try {
            render(player, holder, inventory)
        } catch (error: Exception) {
            plugin.logger.severe("[Oage Shrine] 商品の描画・購入数の確認に失敗しました: ${error.message}")
            player.sendMessage("§c授与所を表示できません。管理者に連絡してください。")
            return
        }
        ManagedMenuPresenter.open(player, inventory)
    }

    fun reopenShop(player: Player, tabId: String) {
        openShop(player, tabId)
    }

    fun openPurchaseConfirm(player: Player, resolved: OageShrineShopResolvedItem) {
        if (!available(resolved.tab, resolved.item) || state.canPurchase(player.uniqueId, resolved.tab, resolved.item) != PurchaseLimitState.ALLOWED) {
            playError(player)
            openShop(player, resolved.tab.tabId)
            return
        }
        val holder = ConfirmHolder(player.uniqueId, resolved)
        val inventory = Bukkit.createInventory(holder, CONFIRM_SIZE, legacy(text(player, "shop.confirm.title")))
        holder.backingInventory = inventory
        applyConfirmFrame(inventory)
        inventory.setItem(CONFIRM_PREVIEW_SLOT, resolved.previewItem)
        inventory.setItem(CONFIRM_CONFIRM_SLOT, confirmButton(player, resolved))
        inventory.setItem(CONFIRM_CANCEL_SLOT, cancelButton(player))
        ManagedMenuPresenter.open(player, inventory)
    }

    fun confirmPurchase(player: Player, resolved: OageShrineShopResolvedItem) {
        if (!available(resolved.tab, resolved.item)) {
            player.sendMessage("§c商品が更新されました。商品を選び直してください。")
            openShop(player, resolved.tab.tabId)
            return
        }
        if (ContentEconomyBridge.get(plugin) == null) {
            playError(player)
            player.sendMessage(text(player, "messages.no_economy"))
            return
        }

        if (state.canPurchase(player.uniqueId, resolved.tab, resolved.item) != PurchaseLimitState.ALLOWED) {
            playError(player)
            player.sendMessage(text(player, "messages.limit_reached"))
            return
        }

        if (!ContentEconomyBridge.has(plugin, player, resolved.item.price)) {
            playError(player)
            player.sendMessage(text(player, "messages.insufficient_funds"))
            return
        }

        if (!canAcceptReward(player, resolved.purchaseItem)) {
            playError(player)
            player.sendMessage(text(player, "messages.inventory_full"))
            return
        }

        try {
            state.recordPurchase(player.uniqueId, resolved.tab, resolved.item)
        } catch (error: Exception) {
            plugin.logger.severe("[Oage Shrine] 購入数の保存に失敗しました: ${error.message}")
            player.sendMessage("§c購入数を保存できないため交換を中止しました。管理者に連絡してください。")
            return
        }
        if (!ContentEconomyBridge.withdraw(plugin, player, resolved.item.price)) {
            state.cancelPurchase(player.uniqueId, resolved.tab, resolved.item)
            playError(player)
            player.sendMessage(text(player, "messages.no_economy"))
            return
        }

        val inventoryBefore = player.inventory.storageContents.map { it?.clone() }.toTypedArray()
        val leftovers = player.inventory.addItem(resolved.purchaseItem.clone())
        if (leftovers.isNotEmpty()) {
            player.inventory.storageContents = inventoryBefore
            ContentEconomyBridge.deposit(plugin, player, resolved.item.price)
            state.cancelPurchase(player.uniqueId, resolved.tab, resolved.item)
            playError(player)
            player.sendMessage(text(player, "messages.inventory_full"))
            return
        }

        playClick(player)
        openShop(player, resolved.tab.tabId)
        player.sendMessage(text(player, "messages.purchase_complete", "name" to resolved.displayName, "price" to ContentEconomyBridge.formatPrice(resolved.item.price)))
    }

    @EventHandler
    fun onInventoryClick(event: InventoryClickEvent) {
        when (val holder = event.view.topInventory.holder) {
            is PreviewHolder -> {
                val player = MenuEventGuards.ownedTopClick(event, holder, "OageShrineShopMenuService.preview_click") ?: return
                if (event.rawSlot == SHOP_BACK_SLOT) ManagedMenuPresenter.close(player)
            }
            is ShopHolder -> {
                val player = MenuEventGuards.ownedTopClick(event, holder, "OageShrineShopMenuService.onInventoryClick: shop_click") ?: return

                when (event.rawSlot) {
                    DAY_PREVIOUS_SLOT, DAY_NEXT_SLOT -> {
                        if (!holder.tab.dailyRotation) return
                        val today = CCSystem.getAPI().getSharedClockService().currentDate()
                        val target = holder.date.plusDays(if (event.rawSlot == DAY_PREVIOUS_SLOT) -1 else 1)
                        if (target < today || target > today.plusDays(7)) return
                        playClick(player)
                        openShopDate(player, holder.tab.tabId, target)
                    }
                    in PREVIOUS_SLOTS -> changeTab(player, holder.tab, -1)
                    in NEXT_SLOTS -> changeTab(player, holder.tab, 1)
                    SHOP_BACK_SLOT -> {
                        playClick(player)
                        backToParent(player)
                    }
                    in TAB_SLOTS -> {
                        val index = TAB_SLOTS.indexOf(event.rawSlot)
                        val target = tabs.getOrNull(index) ?: return
                        playClick(player)
                        openShop(player, target.tabId)
                    }
                    else -> {
                        if (holder.date != CCSystem.getAPI().getSharedClockService().currentDate()) return
                        val resolved = holder.items[event.rawSlot] ?: return
                        openPurchaseConfirm(player, resolved)
                    }
                }
            }
            is ConfirmHolder -> {
                val player = MenuEventGuards.ownedTopClick(event, holder, "OageShrineShopMenuService.onInventoryClick: confirm_click") ?: return
                when (event.rawSlot) {
                    CONFIRM_CONFIRM_SLOT -> confirmPurchase(player, holder.resolved)
                    CONFIRM_CANCEL_SLOT -> {
                        playClick(player)
                        openShop(player, holder.resolved.tab.tabId)
                    }
                }
            }
        }
    }

    @EventHandler
    fun onInventoryDrag(event: InventoryDragEvent) {
        when (val holder = event.view.topInventory.holder) {
            is PreviewHolder -> MenuEventGuards.cancelOwnedTopDrag(event, holder, "OageShrineShopMenuService.preview_drag")
            is ShopHolder -> MenuEventGuards.cancelOwnedTopDrag(event, holder, "OageShrineShopMenuService.onInventoryDrag: shop_drag")
            is ConfirmHolder -> MenuEventGuards.cancelOwnedTopDrag(event, holder, "OageShrineShopMenuService.onInventoryDrag: confirm_drag")
        }
    }

    private fun render(player: Player, holder: ShopHolder, inventory: Inventory) {
        GuiMenuItems.fillFramed(inventory)
        inventory.setItem(4, icon(player, "main.shop", Material.CHEST))
        inventory.setItem(SHOP_BACK_SLOT, backButton(player))
        renderTabs(player, holder.tab, inventory, holder.date.monthValue)

        val today = CCSystem.getAPI().getSharedClockService().currentDate()
        val viewingFuture = holder.date != today
        val schedule = if (holder.tab.dailyRotation) rotation.schedule(holder.tab.tabId, today) { holder.tab.activeItems(it.monthValue) } else null
        if (schedule != null) {
            for ((slot, offset) in listOf(DAY_PREVIOUS_SLOT to -1L, DAY_NEXT_SLOT to 1L)) {
                val target = holder.date.plusDays(offset)
                inventory.setItem(slot, if (target < today || target > today.plusDays(7)) GuiMenuItems.backgroundPane(Material.LIGHT_GRAY_STAINED_GLASS_PANE)
                    else GuiMenuItems.icon(Material.ARROW, "§d${if (offset < 0) "戻る" else "進む"}［$target］"))
            }
        }
        if (holder.tab.hasConflict(holder.date.monthValue)) {
            inventory.setItem(22, GuiMenuItems.icon(Material.BEDROCK, "§c授与品を表示できません", listOf(GuiLoreLine.Text("§c不具合が発生しています。管理者に連絡をお願いします。"))))
            return
        }

        val active = schedule?.get(holder.date).orEmpty().takeIf { schedule != null } ?: holder.tab.activeItems(today.monthValue)
        if (holder.tab.dailyRotation) inventory.setItem(4, GuiMenuItems.icon(Material.CLOCK, "§e${if (viewingFuture) "予告の授与品" else "本日の授与品"}: ${active.size}種類", listOf(
            GuiLoreLine.Text("§7${holder.date} / ${holder.tab.displayNameForMonth(holder.date.monthValue).replace('&', '§')}"),
            GuiLoreLine.Text("§7日替わり・全プレイヤー共通"),
            GuiLoreLine.Text(if (viewingFuture) "§c閲覧専用・当日になるまで交換できません" else "§7当日分のみ交換できます")
        )))
        if (active.isEmpty()) {
            inventory.setItem(22, GuiMenuItems.icon(Material.BEDROCK, if (holder.tab.dailyRotation) "§7この日の授与品はありません" else "§7今月の授与品はありません"))
            return
        }
        val resolvedItems = active.map { resolveItem(player, holder.tab, it, viewingFuture) }
        holder.items = CONTENT_SLOTS.zip(resolvedItems).mapNotNull { (slot, item) -> item?.let { slot to it } }.toMap()
        CONTENT_SLOTS.forEachIndexed { index, slot ->
            val failed = index < active.size && holder.items[slot] == null
            inventory.setItem(slot, holder.items[slot]?.previewItem ?: if (failed) GuiMenuItems.icon(Material.BEDROCK, "§c商品を取得できません", listOf(GuiLoreLine.Text("§c管理者に連絡してください。"))) else emptyShopItem())
        }
    }

    private fun renderTabs(player: Player, activeTab: OageShrineShopTabDefinition, inventory: Inventory, displayMonth: Int) {
        TAB_SLOTS.forEachIndexed { index, slot ->
            val tab = tabs.getOrNull(index) ?: return@forEachIndexed
            inventory.setItem(slot, GuiMenuItems.icon(Material.PLAYER_HEAD, (if (tab === activeTab) "§d§l" else "§f") + tab.displayNameForMonth(if (tab === activeTab) displayMonth else month()).replace('&', '§'), listOf(GuiLoreLine.Text(if (tab === activeTab) "§7表示中のタブです" else "§7クリックして移動"))))
        }
        val index = tabs.indexOf(activeTab)
        for ((slots, offset) in listOf(PREVIOUS_SLOTS to -1, NEXT_SLOTS to 1)) {
            val target = tabs.getOrNull(index + offset)
            val button = if (target == null) GuiMenuItems.backgroundPane(Material.LIGHT_GRAY_STAINED_GLASS_PANE)
            else GuiMenuItems.icon(Material.PINK_STAINED_GLASS_PANE, "§d${if (offset < 0) "戻る" else "進む"}［${target.displayNameForMonth(month()).replace('&', '§')}］")
            slots.forEach { inventory.setItem(it, button.clone()) }
        }
    }

    private fun changeTab(player: Player, current: OageShrineShopTabDefinition, offset: Int) {
        val index = tabs.indexOf(current)
        if (index < 0) return
        val target = tabs.getOrNull(index + offset) ?: return
        playClick(player)
        openShop(player, target.tabId)
    }

    private fun resolveItem(player: Player, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition, readOnly: Boolean = false): OageShrineShopResolvedItem? {
        val sourceItem = item.source.resolve(plugin, player) ?: return null
        val purchaseItem = sourceItem.clone()
        val purchaseMeta = purchaseItem.itemMeta ?: return null
        OageShrineShopItemAppearance.apply(purchaseMeta, item)
        purchaseItem.itemMeta = purchaseMeta
        val displayName = displayNameFrom(purchaseItem) ?: "§f${item.goodsId}"
        val fixedLore = purchaseMeta.lore()?.map { LegacyComponentSerializer.legacySection().serialize(it) }.orEmpty()

        val previewItem = purchaseItem.clone()
        val previewMeta = previewItem.itemMeta ?: return null
        if (!readOnly && item.source is HeadDatabaseShopItemSource) {
            val remaining = state.remainingToday(player.uniqueId, tab, item)
            previewItem.amount = remaining?.coerceIn(1, minOf(64, previewItem.maxStackSize)) ?: 1
            previewMeta.setEnchantmentGlintOverride(remaining == 0)
        }
        previewMeta.lore(if (readOnly) fixedLore.map(::legacy) + listOf(legacy("§7初穂料: ${ContentEconomyBridge.formatAcorn(item.price)}"), legacy("§c閲覧専用・当日になるまで交換できません")) else buildShopLore(player, fixedLore, item.price, tab, item))
        previewItem.itemMeta = previewMeta

        return OageShrineShopResolvedItem(tab, item, purchaseItem, previewItem, displayName, fixedLore)
    }

    private fun buildShopLore(player: Player, headLore: List<String>, price: Double, tab: OageShrineShopTabDefinition, item: OageShrineShopItemDefinition): List<Component> {
        fun amount(value: Int?): String = value?.let { "残り ${it}個" } ?: "制限なし"
        return CCSystem.getAPI().getLoreService().render(
            GuiLoreSpec.Blocks(listOf(
                GuiLoreBlock(headLore.map(GuiLoreLine::Text)),
                GuiLoreBlock(buildList {
                    add(GuiLoreLine.Data(text(player, "shop.item.offering_label"), ContentEconomyBridge.formatAcorn(price), "§e"))
                    add(GuiLoreLine.Data("年内の交換上限", amount(state.remainingYearlyItem(player.uniqueId, tab, item)), "§b"))
                    add(GuiLoreLine.Data("今日の交換上限", amount(state.remainingToday(player.uniqueId, tab, item)), "§b"))
                    add(GuiLoreLine.Data("今日のページ内交換上限", amount(state.remainingDailyTab(player.uniqueId, tab)), "§b"))
                    if (tab.purchaseLimitWeekly != null) add(GuiLoreLine.Data("今週のページ内交換可能数", amount(state.remainingWeeklyTab(player.uniqueId, tab)), "§b"))
                    if (tab.purchaseLimitYearly != null) add(GuiLoreLine.Data("年間のページ内交換可能数", amount(state.remainingYearlyTab(player.uniqueId, tab)), "§b"))
                    if (state.canPurchase(player.uniqueId, tab, item) != PurchaseLimitState.ALLOWED) add(GuiLoreLine.Text("§c交換上限に達しています"))
                })
            ))
        )
    }

    private fun confirmButton(player: Player, resolved: OageShrineShopResolvedItem): ItemStack {
        return GuiMenuItems.icon(
            Material.LIME_CONCRETE,
            text(player, "shop.confirm.confirm_button.name"),
            list(player, "shop.confirm.confirm_button.lore").map(GuiLoreLine::Text) + listOf(
                GuiLoreLine.Text(resolved.displayName),
                GuiLoreLine.Data(text(player, "shop.item.offering_label"), ContentEconomyBridge.formatAcorn(resolved.item.price), "§e")
            )
        )
    }

    private fun cancelButton(player: Player): ItemStack {
        return GuiMenuItems.icon(
            Material.RED_CONCRETE,
            text(player, "shop.confirm.cancel_button.name"),
            list(player, "shop.confirm.cancel_button.lore").map(GuiLoreLine::Text)
        )
    }

    private fun applyConfirmFrame(inventory: Inventory) {
        CCSystem.getAPI().getGuiLayoutService().applyStandardFrame(inventory)
    }

    private fun emptyShopItem(): ItemStack = GuiMenuItems.backgroundPane(Material.WHITE_STAINED_GLASS_PANE)

    private fun icon(player: Player, key: String, material: Material): ItemStack =
        GuiMenuItems.icon(material, text(player, "$key.name"), list(player, "$key.lore").map(GuiLoreLine::Text))

    private fun backButton(player: Player): ItemStack =
        GuiMenuItems.backButton(text(player, "back.name"), list(player, "back.lore").map(GuiLoreLine::Text))

    private fun text(player: Player, key: String, vararg placeholders: Pair<String, Any?>): String {
        val locale = ContentLocaleResolver.resolve(player)
        return CCSystem.getAPI().getLocalized(locale, jp.awabi2048.cccontent.util.ContentLocalizationKeys.text("gui.npc.oage_shrine.$key", "gui.npc.oage_shrine."), placeholdersMap(*placeholders)).replace('&', '§')
    }

    private fun list(player: Player, key: String, vararg placeholders: Pair<String, Any?>): List<String> {
        val locale = ContentLocaleResolver.resolve(player)
        return CCSystem.getAPI().getLocalized(locale, jp.awabi2048.cccontent.util.ContentLocalizationKeys.textList("gui.npc.oage_shrine.$key", "gui.npc.oage_shrine."), placeholdersMap(*placeholders)).map { it.replace('&', '§') }
    }

    private fun placeholdersMap(vararg placeholders: Pair<String, Any?>): Map<String, Any> {
        return placeholders.associate { (key, value) -> key to (value ?: "null") }
    }

    private fun playClick(player: Player) {
        ManagedMenuPresenter.success(player)
    }

    private fun playError(player: Player) {
        ManagedMenuPresenter.rejected(player)
    }

    private fun canAcceptReward(player: Player, item: ItemStack): Boolean {
        if (player.inventory.firstEmpty() >= 0) return true
        return player.inventory.storageContents.filterNotNull().any { existing -> existing.isSimilar(item) && existing.amount + item.amount <= existing.maxStackSize }
    }

    private fun legacy(text: String): Component = LegacyComponentSerializer.legacySection().deserialize(text).decoration(TextDecoration.ITALIC, false)

    private fun displayNameFrom(item: ItemStack): String? = item.itemMeta?.displayName()?.let { LegacyComponentSerializer.legacySection().serialize(it) }

    private class ShopHolder(
        ownerId: UUID,
        val tab: OageShrineShopTabDefinition,
        val date: java.time.LocalDate
    ) : OwnedMenuHolder(ownerId) {
        var items: Map<Int, OageShrineShopResolvedItem> = emptyMap()
    }

    private class PreviewHolder(ownerId: UUID) : OwnedMenuHolder(ownerId)

    private class ConfirmHolder(
        ownerId: UUID,
        val resolved: OageShrineShopResolvedItem
    ) : OwnedMenuHolder(ownerId)

    companion object {
        val SIZE: Int get() = CCSystem.getAPI().getGuiLayoutService().settings54().size
        val CONFIRM_SIZE: Int get() = CCSystem.getAPI().getGuiLayoutService().confirmation45().size
        val SHOP_BACK_SLOT: Int get() = CCSystem.getAPI().getGuiLayoutService().settings54().backSlot
        val CONFIRM_PREVIEW_SLOT: Int get() = CCSystem.getAPI().getGuiLayoutService().confirmation45().previewSlot
        val CONFIRM_CONFIRM_SLOT: Int get() = CCSystem.getAPI().getGuiLayoutService().confirmation45().confirmSlot
        val CONFIRM_CANCEL_SLOT: Int get() = CCSystem.getAPI().getGuiLayoutService().confirmation45().cancelSlot
        val TAB_SLOTS = (46..52).toList()
        const val DAY_PREVIOUS_SLOT = 38
        const val DAY_NEXT_SLOT = 42
        val PREVIOUS_SLOTS = listOf(9, 18, 27, 36)
        val NEXT_SLOTS = listOf(17, 26, 35, 44)
        val CONTENT_SLOTS = (19..25).toList() + (28..34).toList()
    }
}
