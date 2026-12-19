package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.selection.ShrineCandidateMenu
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShrineCandidateMenuTest {
    @Test fun bundledCandidatesHaveNoPageCapOrDuplicateMonthIds() {
        val resource = requireNotNull(javaClass.classLoader.getResourceAsStream("selection/candidates.tsv"))
        val rows = ShrineCandidateMenu.parse(resource.bufferedReader(Charsets.UTF_8).use { it.readLines() })
        assertEquals((1..12).toSet(), rows.map { it.month }.toSet())
        assertTrue(rows.size > 1680)
        for (month in 1..12) {
            val items = rows.filter { it.month == month }
            assertTrue(items.isNotEmpty())
            assertEquals(items.size, items.map { it.id }.toSet().size)
            assertTrue(items.none { it.id == "—" })
            assertTrue(items.chunked(ShrineCandidateMenu.slots.size).all { it.size <= 14 })
        }
        assertTrue(rows.any { it.month == 1 && it.id == "13473" && it.theme == "お正月" })
        assertTrue(rows.any { it.month == 4 && it.id == "99518" && it.theme == "こどもの日・こいのぼり" })
        assertTrue(rows.any { it.month == 12 && it.id == "13473" })
    }
    @Test fun controlSlotsNeverOverlapGoodsOrEachOther() {
        val goods = ShrineCandidateMenu.slots.toSet()
        val months = ShrineCandidateMenu.monthSlots.toSet()
        val controls = setOf(3,4,5,9,18,27,17,26,35,53)
        assertEquals(14, goods.size)
        assertEquals(12, months.size)
        assertTrue(goods.intersect(months + controls).isEmpty())
        assertTrue(months.intersect(controls).isEmpty())
    }
    @Test fun invalidCandidateMonthsAndIdsAreRejected() {
        for (line in listOf("13\ttheme\t1\tname", "0\ttheme\t1\tname", "1\ttheme\tbad\tname"))
            assertThrows(IllegalArgumentException::class.java) { ShrineCandidateMenu.parse(listOf(line)) }
    }
    @Test fun preferredHeadsAndExpandedThemesAreIncluded() {
        val resource = requireNotNull(javaClass.classLoader.getResourceAsStream("selection/candidates.tsv"))
        val rows = ShrineCandidateMenu.parse(resource.bufferedReader(Charsets.UTF_8).use { it.readLines() })
        for (month in listOf(1, 2)) assertTrue(rows.filter { it.month == month }.map { it.id }.containsAll(listOf("30", "67946", "60307", "92103")))
        for (month in listOf(2, 3)) assertTrue(rows.any { it.month == month && it.id == "11916" })
        for (month in listOf(1, 12)) assertTrue(rows.any { it.month == month && it.id == "11908" })
        for (month in listOf(9, 10)) assertTrue(rows.any { it.month == month && it.theme == "芸術の秋" && it.name.contains("Paint Bucket") })
        for (month in listOf(3, 4)) assertTrue(rows.any { it.month == month && it.theme == "新生活" && it.name.contains("Cardboard Box") })
        assertTrue(rows.any { it.month == 12 && it.name.startsWith("Candle") })
        for (month in listOf(11, 12)) assertTrue(rows.any { it.month == month && it.name == "Santa Plushie" })
    }
    @Test fun copyLinkCopiesOnlyNumericIdAndReturnLinkUsesSameMonth() {
        val message = ShrineCandidateMenu.copyMessage(ShrineCandidateMenu.Candidate(2, "ひな祭り", "11916", "Geisha Doll (blue)"))
        val copy = requireNotNull(message.children()[0].clickEvent())
        assertEquals(net.kyori.adventure.text.event.ClickEvent.Action.COPY_TO_CLIPBOARD, copy.action())
        assertEquals(net.kyori.adventure.text.event.ClickEvent.copyToClipboard("11916"), copy)
        val back = requireNotNull(message.children().last().clickEvent())
        assertEquals(net.kyori.adventure.text.event.ClickEvent.Action.RUN_COMMAND, back.action())
        assertEquals(net.kyori.adventure.text.event.ClickEvent.runCommand("/ccc npc-menu oage_shrine preview-candidates 2"), back)
    }    @Test fun selectedStatusTakesPrecedenceOverThemeAndId() {
        fun item(theme: String, id: String) = ShrineCandidateMenu.Candidate(1, theme, id, id)
        val entries = listOf(item("A", "2"), item("B", "80"), item("A", "10"), item("A", "9"), item("B", "1"))
        val selected = setOf(1 to "80", 1 to "10", 1 to "9")
        assertEquals(listOf("9", "10", "80", "2", "1"), ShrineCandidateMenu.sortCandidates(entries, selected, listOf("A", "B")).map { it.id })
    }
}
