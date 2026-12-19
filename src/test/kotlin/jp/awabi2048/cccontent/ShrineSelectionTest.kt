package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.selection.ShrineCandidateMenu

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShrineSelectionTest {
    private fun lines(name: String) = requireNotNull(javaClass.classLoader.getResourceAsStream("selection/$name")).bufferedReader(Charsets.UTF_8).use { it.readLines() }
    private fun selections() = ShrineCandidateMenu.parseSelections(lines("seed-selected.tsv"))
    @Test fun selectedIdsAreAllVisibleAndHaveStableCatalogNumbers() {
        val candidates = ShrineCandidateMenu.parse(lines("candidates.tsv"))
        val keys = candidates.map { it.month to it.id }.toSet()
        val selected = selections()
        assertTrue(keys.containsAll(selected.keys))
        val registry = lines("catalog.tsv").filter { it.isNotBlank() }.map { it.split('\t') }
        assertEquals(registry.size, registry.map { it[1] }.distinct().size)
        assertEquals((1..registry.size).toList(), registry.map { it[0].toInt() })
        assertEquals("46886", registry.first()[1])
        val numbers = registry.associate { it[1] to it[0].toInt() }
        for ((key, selection) in selected) assertEquals(numbers[key.second], selection.catalogNumber)
        assertTrue(selected.containsKey(12 to "69036"))
        assertTrue(selected.containsKey(12 to "24563"))
    }
    @Test fun sharedEventsContainBothMonthsUnionAndNewLifeUsesMarchApril() {
        val candidates = ShrineCandidateMenu.parse(lines("candidates.tsv"))
        val selected = selections()
        fun ids(month: Int, theme: String) = candidates.filter { it.month == month && it.theme == theme && (month to it.id) in selected }.map { it.id }.toSet()
        assertEquals(ids(1, "バレンタイン"), ids(2, "バレンタイン"))
        assertTrue((1 to "435") in selected) // Explicitly chosen only for February; shared with January.
        assertEquals(ids(3, "新生活"), ids(4, "新生活"))
        assertTrue(ids(3, "新生活").isNotEmpty())
        assertTrue(candidates.none { it.month == 2 && it.theme == "新生活" })
        assertTrue((2 to "11916") in selected && (3 to "11916") in selected)
        assertTrue((11 to "42567") in selected && (12 to "42567") in selected)
    }
    @Test fun genericSequenceIncludesMissingBouquetsButSunflowerDoesNotGainOtherFlowers() {
        val candidates = ShrineCandidateMenu.parse(lines("candidates.tsv"))
        val selected = selections()
        for (id in 56413..56429) assertTrue((2 to id.toString()) in selected, "Bouquet $id")
        for (id in 61026..61055) assertTrue((2 to id.toString()) in selected, "Tulip $id")
        assertTrue(candidates.filter { it.month == 7 && it.theme == "ひまわり" }.all { it.name.contains("sunflower", true) })
        assertTrue((7 to "56421") !in selected)
    }
    @Test fun selectionParserRejectsDuplicateMonthIdsAndInvalidCatalogNumber() {
        assertThrows(IllegalStateException::class.java) { ShrineCandidateMenu.parseSelections(listOf("1\t30\t1\tchosen", "1\t30\t1\tchosen")) }
        assertThrows(IllegalArgumentException::class.java) { ShrineCandidateMenu.parseSelections(listOf("1\t30\t0\tchosen")) }
    }
    @Test fun newFrogsAreSelectedAndGeishaIsLimitedToHinamatsuri() {
        val candidates = ShrineCandidateMenu.parse(lines("candidates.tsv"))
        val selected = selections()
        for (id in listOf("63167", "63168", "63169", "68631")) assertTrue((5 to id) in selected)
        for (id in 11912..11917) {
            assertTrue((2 to id.toString()) in selected && (3 to id.toString()) in selected)
            assertTrue((1 to id.toString()) !in selected && (12 to id.toString()) !in selected)
            assertTrue(candidates.none { it.id == id.toString() && it.month !in listOf(2, 3) })
        }
    }
    @Test fun previouslyUnselectedHeadsAreVisibleAgain() {
        val candidates = ShrineCandidateMenu.parse(lines("candidates.tsv"))
        assertTrue(candidates.any { it.month == 4 && it.id == "11766" })
        assertTrue(candidates.size > 1680)
    }
}
