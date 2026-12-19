package jp.awabi2048.cccontent


import jp.awabi2048.cccontent.features.npc.selection.ShrineCandidateMenu
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShrineCatalogNumberTest {
    @Test fun oldCatalogNumbersAreNeverChangedByAdditionalSelections() {
        fun lines(name: String) = requireNotNull(javaClass.classLoader.getResourceAsStream(name)).bufferedReader().use { it.readLines() }
        val before = lines("shrine-catalog-v7.tsv").map { it.split('\t') }.associate { it[1] to it[0].toInt() }
        val current = lines("selection/catalog.tsv").map { it.split('\t') }.associate { it[1] to it[0].toInt() }
        for ((id, number) in before) assertEquals(number, current[id], "HDB $id")
        val selections = ShrineCandidateMenu.parseSelections(lines("selection/seed-selected.tsv"))
        for (id in listOf("60623", "67562", "56", "127283", "25457", "51413", "51414", "117942", "15448", "48592")) assertTrue((3 to id) in selections)
        assertTrue((8 to "10") in selections)
        assertTrue((12 to "43382") in selections)
    }
}
