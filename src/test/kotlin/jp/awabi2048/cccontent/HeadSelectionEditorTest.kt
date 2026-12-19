package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.selection.*
import jp.awabi2048.cccontent.features.npc.shop.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.nio.file.Files

class HeadSelectionEditorTest {
    @TempDir lateinit var dir: Path
    private val numbers = mapOf("30" to (1 to "Chocolate"), "29429" to (2 to "Pending"))
    private val seed = mapOf((1 to "30") to "バレンタイン", (2 to "30") to "バレンタイン")
    private fun store() = HeadSelectionStore(dir.resolve("selection.yml").toFile(), numbers, seed)
    @Test fun togglesAreDurableSharedAndNeverResurrectedFromSeed() {
        val first = store()
        assertFalse(first.toggle(1, "30", "Chocolate", "バレンタイン", setOf(1,2)))
        val reloaded = store()
        assertTrue(reloaded.snapshot().selections.isEmpty())
        assertEquals(1, reloaded.snapshot().catalog.getValue("30").number)
        assertTrue(reloaded.toggle(3, "99", "New head", "新生活", setOf(3,4)))
        assertEquals(3, store().snapshot().catalog.getValue("99").number)
        assertTrue((3 to "99") in store().snapshot().selections && (4 to "99") in store().snapshot().selections)
        assertTrue(reloaded.toggle(1, "30", "Chocolate", "バレンタイン", setOf(1,2)))
        assertEquals(1, store().snapshot().catalog.getValue("30").number)
    }
    @Test fun failedSaveDoesNotChangeSelectionOrAllocateCatalogNumber() {
        val state = store()
        val before = state.snapshot()
        val target = dir.resolve("selection.yml")
        Files.delete(target); Files.createDirectory(target); Files.writeString(target.resolve("block"), "block replacement")
        assertThrows(Exception::class.java) { state.toggle(1, "99", "New", "Theme", setOf(1)) }
        assertEquals(before, state.snapshot())
    }
    @Test fun navigationKeepsOldOrderAndReopeningSortsWithLatestSelection() {
        val state = store()
        val a = ShrineCandidateMenu.Candidate(1, "バレンタイン", "30", "Chocolate")
        val b = ShrineCandidateMenu.Candidate(1, "バレンタイン", "9", "New")
        val candidates = mapOf(1 to listOf(b,a))
        val themes = mapOf(1 to listOf("バレンタイン"))
        val view = HeadSelectionSession(state.snapshot(), candidates, themes)
        assertEquals(listOf("30", "9"), view.entries(1).map { it.id })
        state.toggle(1, "30", "Chocolate", "バレンタイン", setOf(1,2))
        state.toggle(1, "9", "New", "バレンタイン", setOf(1,2))
        assertEquals(listOf("30", "9"), view.entries(1).map { it.id })
        assertEquals(listOf("9", "30"), HeadSelectionSession(state.snapshot(), candidates, themes).entries(1).map { it.id })
    }
    @Test fun editedSelectionsBuildValidPresetAndRepeatedMergeDoesNotDuplicateProducts() {
        val state = store()
        state.toggle(3, "99", "New", "新生活", setOf(3,4))
        state.toggle(3, "29429", "Pending", "新生活", setOf(3,4))
        val preset = HeadSelectionPreset.build(state.snapshot())
        val parsed = OageShrineShopConfig.parse(preset, "profile.yml")
        assertTrue(parsed.errors.isEmpty(), parsed.errors.toString())
        val tab = parsed.data!!.tabs.single()
        assertEquals(listOf("hdb=99"), tab.activeItems(3).map { it.itemId })
        assertEquals(3, tab.activeItems(3).single().purchaseLimitYearly)
        assertTrue(tab.activeItems(12).isEmpty())
        val merged = OageShrineSelectedCatalog.merge(preset, preset)
        val second = OageShrineSelectedCatalog.merge(merged, preset)
        val diff = HeadSelectionApplyController.diff(merged, second)
        assertTrue(diff.added.isEmpty() && diff.removed.isEmpty() && diff.monthChanges.isEmpty())
        assertEquals(1, OageShrineShopConfig.parse(second, "again.yml").data!!.tabs.single().activeItems(3).size)
    }
    @Test fun entirelyDeselectedProfileCanBeAppliedWithoutDeletingPurchaseHistory() {
        val state = store()
        state.toggle(1, "30", "Chocolate", "バレンタイン", setOf(1,2))
        val preset = HeadSelectionPreset.build(state.snapshot())
        val parsed = OageShrineShopConfig.parse(preset, "empty-profile.yml")
        assertTrue(parsed.errors.isEmpty(), parsed.errors.toString())
        assertTrue(parsed.data!!.tabs.single().activeItems(1).isEmpty())
    }
    @Test fun confirmationIsBoundToOperatorTokenRevisionAndConfigAndIsSingleUse() {
        var time = 0L
        val gate = HeadSelectionConfirmations { time }
        val plan = gate.issue("admin", "preset", "hash", 1)
        assertThrows(IllegalStateException::class.java) { gate.take("other", plan.token, "hash", 1) }
        assertThrows(IllegalStateException::class.java) { gate.take("admin", "wrong", "hash", 1) }
        assertEquals(plan, gate.take("admin", plan.token, "hash", 1))
        assertThrows(IllegalStateException::class.java) { gate.take("admin", plan.token, "hash", 1) }
        val changed = gate.issue("admin", "preset", "hash", 1)
        assertThrows(IllegalStateException::class.java) { gate.take("admin", changed.token, "hash", 2) }
        val config = gate.issue("admin", "preset", "hash", 1)
        assertThrows(IllegalStateException::class.java) { gate.take("admin", config.token, "changed", 1) }
        val expired = gate.issue("admin", "preset", "hash", 1)
        time = 300_000_000_001L
        assertThrows(IllegalStateException::class.java) { gate.take("admin", expired.token, "hash", 1) }
    }
    @Test fun cancellationAndNewPreviewInvalidateOldConfirmation() {
        val gate = HeadSelectionConfirmations { 0L }
        val old = gate.issue("admin", "one", "hash", 1)
        val latest = gate.issue("admin", "two", "hash", 1)
        assertThrows(IllegalStateException::class.java) { gate.take("admin", old.token, "hash", 1) }
        gate.cancel("admin")
        assertThrows(IllegalStateException::class.java) { gate.take("admin", latest.token, "hash", 1) }
    }
    @Test fun numericIdsAreCanonicalizedAndDuplicatesCannotCreateTwoProducts() {
        val candidates = ShrineCandidateMenu.parse(listOf("1\tTheme\t00030\tName", "1\tTheme\t30\tName"))
        assertEquals(1, candidates.distinctBy { it.month to it.id }.size)
        assertThrows(IllegalStateException::class.java) { ShrineCandidateMenu.parseSelections(listOf("1\t00030\t1\tseed", "1\t30\t1\tseed")) }
        assertThrows(IllegalArgumentException::class.java) { store().toggle(1, "00030", "Name", "Theme", setOf(1)) }
    }}
