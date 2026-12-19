package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.cooldown.*
import net.luckperms.api.node.Node
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.Proxy
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture

class ShrineCooldownTest {
    @TempDir lateinit var directory: Path
    private val player = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private var time = Instant.parse("2026-12-05T00:00:00Z")
    private class Backend : ShrineCooldownBackend {
        var available = true
        var failure = false
        var delayed: CompletableFuture<Unit>? = null
        val deadlines = mutableMapOf<Pair<UUID, ShrineCooldown>, Instant>()
        var writes = 0
        override fun read(player: UUID, kind: ShrineCooldown, now: Instant): Instant? {
            check(available) { "LuckPerms unavailable" }
            return deadlines[player to kind]
        }
        override fun write(player: UUID, kind: ShrineCooldown, until: Instant): CompletableFuture<Unit> {
            writes++
            if (failure) return CompletableFuture.failedFuture(IllegalStateException("save failed"))
            deadlines[player to kind] = maxOf(deadlines[player to kind] ?: until, until)
            return delayed ?: CompletableFuture.completedFuture(Unit)
        }
    }
    private fun journal() = ShrineCooldownJournal(directory.resolve("cooldown_pending.yml").toFile())
    private fun coordinator(backend: Backend, journal: ShrineCooldownJournal = journal()) =
        ShrineCooldownCoordinator(backend, journal, { it() }, { }, { time })

    @Test fun successStartsExactlySevenDaysAndExpiresWhileOffline() {
        val b = Backend(); val c = coordinator(b)
        assertTrue(c.run(player, ShrineCooldown.DELIVERY) { time = time.plusSeconds(3); true })
        assertEquals(time.plusSeconds(604800), b.deadlines[player to ShrineCooldown.DELIVERY])
        assertEquals(604800, (c.status(player, ShrineCooldown.DELIVERY) as ShrineCooldownCoordinator.Status.Waiting).seconds)
        time = time.plusSeconds(604800)
        assertEquals(ShrineCooldownCoordinator.Status.Ready, c.status(player, ShrineCooldown.DELIVERY))
    }
    @Test fun deliveryAndRecoveryDoNotShareCooldowns() {
        val c = coordinator(Backend())
        c.run(player, ShrineCooldown.DELIVERY) { true }
        assertEquals(ShrineCooldownCoordinator.Status.Ready, c.status(player, ShrineCooldown.RECOVERY))
        c.run(player, ShrineCooldown.RECOVERY) { true }
        assertTrue(c.status(player, ShrineCooldown.RECOVERY) is ShrineCooldownCoordinator.Status.Waiting)
    }
    @Test fun failedOperationDoesNotStartCooldownOrSaveToLuckPerms() {
        val b = Backend(); val j = journal(); val c = coordinator(b, j)
        assertFalse(c.run(player, ShrineCooldown.RECOVERY) { false })
        assertEquals(0, b.writes)
        assertTrue(j.entries().isEmpty())
        assertEquals(ShrineCooldownCoordinator.Status.Ready, c.status(player, ShrineCooldown.RECOVERY))
    }
    @Test fun exceptionRemovesReservationAndKeepsActionUnavailableOnlyIfBackendFails() {
        val b = Backend(); val j = journal(); val c = coordinator(b, j)
        assertThrows(Exception::class.java) { c.run(player, ShrineCooldown.DELIVERY) { error("grant failed") } }
        assertTrue(j.entries().isEmpty())
        assertEquals(0, b.writes)
    }
    @Test fun unavailableLuckPermsNeverExecutesAction() {
        val b = Backend().also { it.available = false }; val c = coordinator(b)
        var ran = false
        assertTrue(c.status(player, ShrineCooldown.RECOVERY) is ShrineCooldownCoordinator.Status.Unavailable)
        assertThrows(Exception::class.java) { c.run(player, ShrineCooldown.RECOVERY) { ran = true; true } }
        assertFalse(ran)
    }
    @Test fun repeatedClickCannotExecuteAgain() {
        val c = coordinator(Backend()); var runs = 0
        c.run(player, ShrineCooldown.DELIVERY) { runs++; true }
        assertThrows(Exception::class.java) { c.run(player, ShrineCooldown.DELIVERY) { runs++; true } }
        assertEquals(1, runs)
    }
    @Test fun nestedOperationIsBlockedByPersistedReservation() {
        val c = coordinator(Backend())
        c.run(player, ShrineCooldown.DELIVERY) {
            assertThrows(Exception::class.java) { c.run(player, ShrineCooldown.DELIVERY) { fail("duplicate action") } }
            true
        }
    }
    @Test fun saveFailureSurvivesRestartAndRetriesSameDeadline() {
        val b = Backend().also { it.failure = true }; val j = journal(); val c = coordinator(b, j)
        c.run(player, ShrineCooldown.RECOVERY) { true }
        val deadline = j.entries().single().until
        val reloaded = journal(); val restarted = coordinator(b, reloaded)
        assertTrue(restarted.status(player, ShrineCooldown.RECOVERY) is ShrineCooldownCoordinator.Status.Waiting)
        time = time.plusSeconds(60); b.failure = false
        restarted.retryPending()
        assertTrue(reloaded.entries().isEmpty())
        assertEquals(deadline, b.deadlines[player to ShrineCooldown.RECOVERY])
    }
    @Test fun successfulSaveRemovesSafetyJournalEntry() {
        val j = journal(); coordinator(Backend(), j).run(player, ShrineCooldown.DELIVERY) { true }
        assertTrue(journal().entries().isEmpty())
    }
    @Test fun shutdownIgnoresStaleSaveAcknowledgement() {
        val b = Backend().also { it.delayed = CompletableFuture() }; val j = journal(); val c = coordinator(b, j)
        c.run(player, ShrineCooldown.DELIVERY) { true }
        c.close(); b.delayed!!.complete(Unit)
        assertEquals(1, journal().entries().size)
    }
    @Test fun journalWriteFailurePreventsChargeOrReward() {
        val j = journal(); val target = directory.resolve("cooldown_pending.yml").toFile()
        target.mkdir(); target.resolve("block").writeText("block")
        var ran = false
        assertThrows(Exception::class.java) { coordinator(Backend(), j).run(player, ShrineCooldown.DELIVERY) { ran = true; true } }
        assertFalse(ran)
    }
    @Test fun migrationKeepsOneFixedDeadlineAndDoesNotExtendOnRestart() {
        val j = journal()
        assertTrue(j.importLegacy(listOf(player), time))
        val deadline = time.plusSeconds(604800)
        assertEquals(deadline, j.entries().single().until)
        time = time.plusSeconds(86400)
        assertFalse(journal().importLegacy(listOf(player), time))
        assertEquals(deadline, journal().entries().single().until)
    }
    private fun node(key: String, value: Boolean, until: Instant?): Node = Proxy.newProxyInstance(Node::class.java.classLoader, arrayOf(Node::class.java)) { _, method, _ ->
        when (method.name) { "getKey" -> key; "getValue" -> value; "hasExpiry" -> until != null; "getExpiry" -> until; else -> error("Unexpected permission evaluation: ${method.name}") }
    } as Node
    @Test fun explicitLegacyFalseNodeIsRespectedButOpAndWildcardsCannotBypass() {
        val key = ShrineCooldown.RECOVERY.node
        val deadline = time.plusSeconds(600)
        val nodes = listOf(node("*", true, null), node(key, true, null), node(key, false, deadline))
        assertEquals(deadline, LuckPermsShrineCooldownBackend.activeDeadline(nodes, key, time))
    }
    @Test fun permanentFalseExpiredAndOtherNodesDoNotCreateTimers() {
        val key = ShrineCooldown.DELIVERY.node
        val nodes = listOf(node(key, false, null), node(key, false, time.minusSeconds(1)), node(key, true, time.plusSeconds(999)), node("unrelated", false, time.plusSeconds(999)))
        assertNull(LuckPermsShrineCooldownBackend.activeDeadline(nodes, key, time))
    }
    @Test fun longestActiveExpiryWins() {
        val key = ShrineCooldown.RECOVERY.node
        assertEquals(time.plusSeconds(30), LuckPermsShrineCooldownBackend.activeDeadline(listOf(node(key, false, time.plusSeconds(5)), node(key, false, time.plusSeconds(30))), key, time))
    }
    @Test fun displayShowsRemainingDaysHoursMinutesAndSeconds() {
        val text = ShrineCooldownCoordinator.description(ShrineCooldownCoordinator.Status.Waiting(time, 90061))
        assertTrue(text.contains("1日1時間1分1秒"), text)
    }
}
