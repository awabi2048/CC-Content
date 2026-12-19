package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.items.misc.HeadDatabaseExport
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HeadDatabaseExportTest {
    enum class Category { ANIMALS }
    class Head(@JvmField val id: String, @JvmField val name: String) {
        @JvmField val lore = "line1\nline2"
        @JvmField val tags = listOf("winter")
    }
    class Api {
        var calls = 0
        fun getHeads(category: Category): List<Head> { calls++; return (1..30).map { Head("$it", "head\t$it") } }
        fun getItemHead(id: String): Nothing = error("Must not create items")
        fun reload(): Nothing = error("Must not reload")
    }
    @Test fun samplesOneCategoryOnceWithoutCreatingItemsOrReloading() {
        val api = Api()
        val lines = HeadDatabaseExport.sample(api, "ANIMALS", 5)
        assertEquals(1, api.calls)
        assertEquals(7, lines.size)
        assertTrue(lines.first().contains("available=30"))
        assertTrue(lines.last().startsWith("5\t"))
        assertTrue(lines.last().contains("head\\t5"))
        assertTrue(lines.last().contains("line1\\nline2"))
    }
    @Test fun noLimitExportsEntireCategoryWithOneApiCall() {
        val api = Api()
        assertEquals(32, HeadDatabaseExport.sample(api, "ANIMALS", 0).size)
        assertEquals(1, api.calls)
    }
    @Test fun invalidInputsNeverCallApi() {
        val api = Api()
        for (count in listOf(-1, 21)) assertThrows(IllegalArgumentException::class.java) { HeadDatabaseExport.sample(api, "ANIMALS", count) }
        assertThrows(IllegalArgumentException::class.java) { HeadDatabaseExport.sample(api, "ONLINE_PLAYERS", 5) }
        assertEquals(0, api.calls)
    }
}
