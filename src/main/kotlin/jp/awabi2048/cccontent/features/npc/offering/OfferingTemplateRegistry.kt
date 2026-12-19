package jp.awabi2048.cccontent.features.npc.offering

import org.bukkit.inventory.ItemStack
import java.util.UUID

class OfferingTemplateRegistry(private val storage: OfferingTemplateStorage) {
    private var template: ItemStack? = null
    private var identity: OfferingHeadIdentity? = null
    var revision: String = "builtin"
        private set

    fun reload() {
        val data = storage.load()
        val candidate = data?.let { ItemStack.deserializeBytes(it).also { item -> item.amount = 1 } }
        val signature = candidate?.let { requireNotNull(OfferingHeadIdentity.from(it)) { "登録済みの奉納品に有効なヘッドの見た目がありません" } }
        template = candidate
        identity = signature
        revision = if (candidate == null) "builtin" else UUID.randomUUID().toString()
    }
    fun register(item: ItemStack) {
        val candidate = item.clone().also { it.amount = 1 }
        val signature = requireNotNull(OfferingHeadIdentity.from(candidate)) { "HeadDatabaseの完成品ヘッドをメインハンドに持ってください。" }
        val bytes = candidate.serializeAsBytes()
        storage.save(bytes)
        template = candidate
        identity = signature
        revision = UUID.randomUUID().toString()
    }
    fun preview(): ItemStack? = template?.clone()
    /** null means no registration exists: retain the old built-in path only in that case. */
    fun matches(item: ItemStack): Boolean? = identity?.let { it == OfferingHeadIdentity.from(item) }
}
