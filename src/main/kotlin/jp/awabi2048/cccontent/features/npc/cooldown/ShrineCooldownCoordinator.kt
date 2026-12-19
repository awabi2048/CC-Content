package jp.awabi2048.cccontent.features.npc.cooldown

import java.time.Instant
import java.util.UUID

class ShrineCooldownCoordinator(
    private val backend: ShrineCooldownBackend,
    private val journal: ShrineCooldownJournal,
    private val dispatch: (() -> Unit) -> Unit,
    private val warn: (String) -> Unit,
    private val now: () -> Instant = Instant::now
) {
    sealed interface Status {
        data object Ready : Status
        data class Waiting(val until: Instant, val seconds: Long) : Status
        data class Unavailable(val reason: String) : Status
    }
    @Volatile private var closed = false
    private val saving = mutableSetOf<String>()
    private val acting = mutableSetOf<Pair<UUID, ShrineCooldown>>()
    fun close() { closed = true }
    fun status(player: UUID, kind: ShrineCooldown): Status = try {
        check(!closed) { "機能を再読み込み中です" }
        val time = now()
        val pending = journal.entries().filter { it.player == player && it.kind == kind }.maxOfOrNull { it.until }
        val deadline = listOfNotNull(backend.read(player, kind, time), pending).maxOrNull()
        if (deadline == null || deadline <= time) Status.Ready
        else Status.Waiting(deadline, ((deadline.toEpochMilli() - time.toEpochMilli() + 999) / 1000).coerceAtLeast(1))
    } catch (error: Exception) { Status.Unavailable(error.message ?: "クールタイムを確認できません") }

    fun run(player: UUID, kind: ShrineCooldown, action: () -> Boolean): Boolean {
        check(status(player, kind) == Status.Ready) { description(status(player, kind)) }
        val key = player to kind
        check(acting.add(key)) { "処理中です" }
        val reservation = ShrineCooldownJournal.Entry(player, kind, now().plusSeconds(604800))
        var succeeded = false
        try {
            journal.put(reservation) // Refuse execution when the safety record cannot be persisted.
            succeeded = action()
            if (succeeded) {
                val completed = reservation.copy(until = now().plusSeconds(604800))
                try { journal.put(completed) } catch (e: Exception) { warn("期限の保護記録更新失敗: ${e.message}") }
                flush(completed)
            } else journal.remove(reservation)
            return succeeded
        } catch (e: Exception) {
            if (!succeeded) try { journal.remove(reservation) } catch (cleanup: Exception) { warn("失敗した処理の保護記録削除失敗: ${cleanup.message}") }
            throw e
        } finally { acting.remove(key) }
    }
    fun retryPending() {
        if (closed) return
        for (entry in journal.entries()) {
            if (entry.until <= now()) journal.remove(entry) else flush(entry)
        }
    }
    private fun flush(entry: ShrineCooldownJournal.Entry) {
        if (closed || !saving.add(entry.token)) return
        try {
            backend.write(entry.player, entry.kind, entry.until).whenComplete { _, error ->
                if (!closed) dispatch {
                    if (!closed) {
                        saving.remove(entry.token)
                        if (error == null) {
                            try { journal.remove(entry) } catch (e: Exception) { warn("LuckPerms保存済み記録の後処理失敗: ${e.message}") }
                        } else warn("LuckPermsへのクールタイム保存失敗。保護記録を維持し再試行します: ${error.message}")
                    }
                }
            }
        } catch (e: Exception) {
            saving.remove(entry.token); warn("LuckPermsへのクールタイム保存を再試行します: ${e.message}")
        }
    }
    companion object {
        fun description(status: Status): String = when (status) {
            Status.Ready -> "§a利用できます（成功後7日間は再利用できません）"
            is Status.Unavailable -> "§c${status.reason}"
            is Status.Waiting -> {
                val s = status.seconds
                "§e再利用まで あと${s / 86400}日${s % 86400 / 3600}時間${s % 3600 / 60}分${s % 60}秒"
            }
        }
    }
}
