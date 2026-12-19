package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.command.CCCommand
import jp.awabi2048.cccontent.command.DisplayParticleCommand
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

class OfferingCommandTest {
    private val dummy = object : Command("ccc") {
        override fun execute(sender: CommandSender, label: String, args: Array<out String>): Boolean = false
    }
    private val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ -> error("Plugin must not be called: ${method.name}") } as Plugin
    private fun <T> sender(type: Class<T>, admin: Boolean, messages: MutableList<String>): T = type.cast(
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "hasPermission" -> admin
                "isOp" -> false
                "sendMessage" -> { messages += args?.firstOrNull()?.toString().orEmpty(); null }
                else -> error("Unexpected sender call: ${method.name}")
            }
        })
    @Test fun adminPlayerRegistrationUsesBothMenuAndOfferingIds() {
        val messages = mutableListOf<String>()
        val player = sender(Player::class.java, true, messages)
        var called = false
        val c = CCCommand(DisplayParticleCommand(plugin), onSetDeliveryItem = { menu, id, who ->
            assertEquals("oage_shrine", menu); assertEquals("boxed_daiginjo", id); assertSame(player, who); called = true
        })
        c.onCommand(player, dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "set-delivery-item", "boxed_daiginjo"))
        assertTrue(called)
        assertTrue(messages.any { it.contains("登録しました") })
    }
    @Test fun nonAdminCannotRegisterAnOffering() {
        val messages = mutableListOf<String>()
        val c = CCCommand(DisplayParticleCommand(plugin), onSetDeliveryItem = { _, _, _ -> fail("Must not register") })
        c.onCommand(sender(Player::class.java, false, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "set-delivery-item", "boxed_daiginjo"))
        assertTrue(messages.any { it.contains("権限がありません") })
    }
    @Test fun adminPreviewIsRoutedWithoutOpeningPurchasableMenu() {
        val messages = mutableListOf<String>()
        val player = sender(Player::class.java, true, messages)
        var called = false
        val c = CCCommand(DisplayParticleCommand(plugin), onOpenNpcMenu = { _, _ -> fail("Must not open live menu") }, onShopPreview = { menu, tab, season, who ->
            assertEquals("oage_shrine", menu); assertEquals("seasonal_head", tab); assertEquals("winter", season); assertSame(player, who); called = true
        })
        c.onCommand(player, dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "preview", "seasonal_head", "winter"))
        assertTrue(called)
    }
    @Test fun nonAdminPreviewIsRejected() {
        val messages = mutableListOf<String>()
        val c = CCCommand(DisplayParticleCommand(plugin), onShopPreview = { _, _, _, _ -> fail("Unauthorized preview") })
        c.onCommand(sender(Player::class.java, false, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "preview", "seasonal_head", "winter"))
        assertTrue(messages.any { it.contains("権限がありません") })
    }
    @Test fun consolePreviewIsRejected() {
        val messages = mutableListOf<String>()
        val c = CCCommand(DisplayParticleCommand(plugin), onShopPreview = { _, _, _, _ -> fail("Console preview") })
        c.onCommand(sender(CommandSender::class.java, true, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "preview", "seasonal_head", "winter"))
        assertTrue(messages.any { it.contains("プレイヤーから") })
    }
    @Test fun legacyCronResetCannotClearPersonalCooldowns() {
        val messages = mutableListOf<String>()
        var reset = false
        val c = CCCommand(DisplayParticleCommand(plugin), onOpenNpcMenu = { _, _ -> true }, onNpcMenuMaintenance = { _, _ -> reset = true; true })
        c.onCommand(sender(CommandSender::class.java, true, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "reset-delivery"))
        assertFalse(reset)
        assertTrue(messages.any { it.contains("廃止済み") })
    }
    @Test fun offeringIdIsRequired() {
        val messages = mutableListOf<String>()
        val c = CCCommand(DisplayParticleCommand(plugin), onSetDeliveryItem = { _, _, _ -> fail("Must not register") })
        c.onCommand(sender(Player::class.java, true, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "set-delivery-item"))
        assertTrue(messages.any { it.contains("使用法") && it.contains("boxed_daiginjo") })
    }
    @Test fun consoleCannotRegisterWithoutHoldingItem() {
        val messages = mutableListOf<String>()
        val c = CCCommand(DisplayParticleCommand(plugin), onSetDeliveryItem = { _, _, _ -> fail("Must not register") })
        c.onCommand(sender(CommandSender::class.java, true, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "set-delivery-item", "boxed_daiginjo"))
        assertTrue(messages.any { it.contains("ヘッドを持ったプレイヤー") })
    }
    @Test fun candidatePreviewRoutesOnlyValidAdminPlayerRequest() {
        var chosen = 0
        val c = CCCommand(DisplayParticleCommand(plugin), onPreviewCandidates = { _, month -> chosen = month })
        val messages = mutableListOf<String>()
        fun run(type: Class<out CommandSender>, admin: Boolean, month: String) {
            c.onCommand(sender(type, admin, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "preview-candidates", month))
        }
        run(Player::class.java, false, "1")
        run(CommandSender::class.java, true, "1")
        run(Player::class.java, true, "13")
        run(Player::class.java, true, "bad")
        assertEquals(0, chosen)
        run(Player::class.java, true, "12")
        assertEquals(12, chosen)
        assertEquals(listOf("1", "10", "11", "12"), c.onTabComplete(sender(Player::class.java, true, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "preview-candidates", "1")))
    }    @Test fun onlyAdminCanApplySelectedCatalogAndConsoleIsSupported() {
        var calls = 0
        val c = CCCommand(DisplayParticleCommand(plugin), onApplySelectedHeads = { calls++ })
        val messages = mutableListOf<String>()
        c.onCommand(sender(CommandSender::class.java, false, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "apply-selected-heads"))
        c.onCommand(sender(CommandSender::class.java, true, messages), dummy, "ccc", arrayOf("npc-menu", "other", "apply-selected-heads"))
        assertEquals(0, calls)
        c.onCommand(sender(CommandSender::class.java, true, messages), dummy, "ccc", arrayOf("npc-menu", "oage_shrine", "apply-selected-heads"))
        assertEquals(1, calls)
    }    @Test fun confirmationRequiresTokenAndDoesNotApplyAtPreviewTime() {
        var prepared = 0; var confirmed = 0; var cancelled = 0
        val messages = mutableListOf<String>()
        val admin = sender(CommandSender::class.java, true, messages)
        val c = CCCommand(DisplayParticleCommand(plugin), onApplySelectedHeads = { prepared++ }, onConfirmSelectedHeads = { _, token -> assertEquals("abcdef123456", token); confirmed++ }, onCancelSelectedHeads = { cancelled++ })
        val base = arrayOf("npc-menu", "oage_shrine", "apply-selected-heads")
        c.onCommand(admin, dummy, "ccc", base)
        assertEquals(1, prepared); assertEquals(0, confirmed)
        c.onCommand(admin, dummy, "ccc", base + "confirm")
        assertEquals(0, confirmed)
        c.onCommand(admin, dummy, "ccc", base + arrayOf("confirm", "abcdef123456"))
        assertEquals(1, confirmed)
        c.onCommand(admin, dummy, "ccc", base + "cancel")
        assertEquals(1, cancelled)
    }}
