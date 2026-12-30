package app.island.plus

/** A temporary batch edit. Removing a topic does not erase the original preview or accepted batches. */
internal object TopicSelection {
    data class Group(val label: String, val count: Int, val example: String) {
        val key get() = label.lowercase()
    }

    fun groups(rows: List<InterestSeed>): List<Group> {
        val grouped = linkedMapOf<String, Group>()
        for (row in rows) for (tag in row.tags.distinctBy { it.lowercase() }) {
            val key = tag.lowercase()
            val previous = grouped[key]
            grouped[key] = if (previous != null) previous.copy(count = previous.count + 1)
            else Group(tag, 1, row.title.take(55).ifBlank { row.source })
        }
        return grouped.values.sortedByDescending { it.count }
    }

    fun visible(row: InterestSeed, excluded: Set<String>) = if (excluded.isEmpty()) row else
        row.copy(tags = row.tags.filterNot { it.lowercase() in excluded })

    fun remaining(rows: List<InterestSeed>, excluded: Set<String>) =
        rows.count { item -> item.tags.any { it.lowercase() !in excluded } }

    fun edit(ui: InterestUi, blocked: Set<String>): InterestUi {
        val keys = groups(ui.preview).mapTo(hashSetOf()) { it.key }
        val excluded = blocked.map { it.lowercase() }.filterTo(linkedSetOf()) { it in keys }
        return ui.copy(excluded = excluded, notice = "")
    }
}
