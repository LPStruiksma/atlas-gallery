package nl.atlas.gallery.featuredesign

/**
 * Select a bounded recent preview without sorting or mutating the category
 * roster. Missing/nonpositive dates sort last; equal dates keep input order.
 * Work is O(n * limit), with at most limit retained rows.
 */
internal fun <T> recentCollectionMembers(
    rows: Iterable<T>,
    limit: Int,
    latestAtMillis: (T) -> Long?
): List<T> {
    if (limit <= 0) return emptyList()
    val selected = ArrayList<Pair<T, Long>>(limit)
    for (row in rows) {
        val date = latestAtMillis(row)?.takeIf { it > 0L } ?: Long.MIN_VALUE
        val index = selected.indexOfFirst { date > it.second }
            .let { if (it < 0) selected.size else it }
        if (index >= limit) continue
        if (selected.size == limit) selected.removeAt(limit - 1)
        selected.add(index, row to date)
    }
    return selected.map { it.first }
}
