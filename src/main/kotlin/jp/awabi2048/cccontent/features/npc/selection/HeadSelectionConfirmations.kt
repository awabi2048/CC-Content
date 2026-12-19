package jp.awabi2048.cccontent.features.npc.selection

import java.util.UUID

internal class HeadSelectionConfirmations(private val now: () -> Long = System::nanoTime) {
    data class Plan(val preset: String, val configHash: String, val revision: Long, val expires: Long, val token: String)
    private val pending = mutableMapOf<String, Plan>()
    fun issue(key: String, preset: String, hash: String, revision: Long): Plan {
        pending.entries.removeIf { now() > it.value.expires }
        val plan = Plan(preset, hash, revision, now() + 300_000_000_000L, UUID.randomUUID().toString().replace("-", "").take(12))
        pending[key] = plan
        return plan
    }
    fun take(key: String, token: String, hash: String, revision: Long): Plan {
        val plan = pending[key] ?: error("確認待ちの適用がありません。先に変更内容を表示してください")
        check(plan.token == token) { "確認番号が一致しません。最新の確認メッセージを使用してください" }
        pending.remove(key)
        check(now() <= plan.expires) { "確認期限が切れました。変更内容を再表示してください" }
        check(plan.revision == revision) { "選定内容が変更されました。変更内容を再表示してください" }
        check(plan.configHash == hash) { "販売設定が変更されました。変更内容を再表示してください" }
        return plan
    }
    fun cancel(key: String) { pending.remove(key) }
}
