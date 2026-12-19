package jp.awabi2048.cccontent.features.npc.cooldown

import net.luckperms.api.LuckPerms
import net.luckperms.api.node.Node
import net.luckperms.api.node.types.PermissionNode
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture

// Explicit negative personal nodes only. OP, wildcards and group permissions cannot bypass a timer.
enum class ShrineCooldown(val node: String) {
    DELIVERY("cccontent.cooldown.oage_shrine.delivery"),
    RECOVERY("shitugukanjyutu_timer")
}

interface ShrineCooldownBackend {
    fun read(player: UUID, kind: ShrineCooldown, now: Instant): Instant?
    fun write(player: UUID, kind: ShrineCooldown, until: Instant): CompletableFuture<Unit>
}

class LuckPermsShrineCooldownBackend(private val apiProvider: () -> LuckPerms?) : ShrineCooldownBackend {
    private fun api() = checkNotNull(apiProvider()) { "LuckPermsが利用できないため実行できません" }
    override fun read(player: UUID, kind: ShrineCooldown, now: Instant): Instant? {
        val user = checkNotNull(api().userManager.getUser(player)) { "LuckPermsのプレイヤーデータを準備中です。開き直してください" }
        return activeDeadline(user.data().toCollection(), kind.node, now)
    }
    override fun write(player: UUID, kind: ShrineCooldown, until: Instant): CompletableFuture<Unit> {
        val api = api()
        return api.userManager.loadUser(player).thenCompose { user ->
            val existing = activeDeadline(user.data().toCollection(), kind.node, Instant.now())
            val deadline = if (existing != null && existing > until) existing else until
            user.data().clear { it.key == kind.node && !it.value && it.hasExpiry() }
            user.data().add(PermissionNode.builder(kind.node).value(false).expiry(deadline).build())
            api.userManager.saveUser(user)
        }.thenApply { Unit }
    }
    companion object {
        fun activeDeadline(nodes: Collection<Node>, key: String, now: Instant): Instant? = nodes.asSequence()
            .filter { it.key == key && !it.value && it.hasExpiry() }
            .mapNotNull { it.expiry }.filter { it > now }.maxOrNull()
    }
}
