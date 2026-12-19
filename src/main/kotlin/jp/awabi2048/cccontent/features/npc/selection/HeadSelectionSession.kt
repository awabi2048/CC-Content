package jp.awabi2048.cccontent.features.npc.selection

/** A view keeps its original order through paging; a reopened view gets a fresh snapshot. */
internal class HeadSelectionSession(
    private val snapshot: HeadSelectionStore.Snapshot,
    private val candidates: Map<Int, List<ShrineCandidateMenu.Candidate>>,
    private val themes: Map<Int, List<String>>,
) {
    private val orders = mutableMapOf<Int, List<ShrineCandidateMenu.Candidate>>()
    fun entries(month: Int): List<ShrineCandidateMenu.Candidate> = orders.getOrPut(month) {
        val base = candidates[month].orEmpty().map { candidate -> candidate.copy(theme = snapshot.selections[month to candidate.id] ?: candidate.theme) }
        val ids = base.map { it.id }.toSet()
        val missing = snapshot.selections.filterKeys { it.first == month && it.second !in ids }.map { (key, theme) -> ShrineCandidateMenu.Candidate(month, theme, key.second, snapshot.catalog.getValue(key.second).name) }
        ShrineCandidateMenu.sortCandidates(base + missing, snapshot.selections.keys, themes[month].orEmpty())
    }
}
