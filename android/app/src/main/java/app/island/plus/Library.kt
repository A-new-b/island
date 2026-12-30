package app.island.plus

import kotlinx.serialization.Serializable

/** Folder membership is shared. Reading history and knowledge belong to a single profile. */
@Serializable
data class LibraryState(
    val folders: Map<String, Set<String>> = emptyMap(),
    val shelves: Map<String, Shelf> = emptyMap()
)

@Serializable
data class Shelf(
    val history: List<Visit> = emptyList(),
    val days: Int = 30,
    val paused: Boolean = false,
    val entries: List<KnowledgeEntry> = emptyList(),
    val excluded: Set<String> = emptySet(),
    val autoProvider: String = "",
    val attempted: String = ""
)

@Serializable
data class Visit(val work: Work, val at: Long, val count: Int)

@Serializable
data class KnowledgeEntry(val work: Work, val topics: List<String>, val tags: List<String>, val summary: String)

val IslandState.shelf: Shelf get() = library.shelves[slot] ?: Shelf()

fun IslandState.withShelf(s: Shelf): IslandState {
    if (s == shelf) return this
    return copy(library = library.copy(shelves = library.shelves + (slot to s)))
}

private const val DAY_MS = 86_400_000L
private val validDays = 1..3650

private fun Shelf.pruned(now: Long): Shelf {
    val span = days.coerceIn(validDays) * DAY_MS
    if (now < Long.MIN_VALUE + span) return this
    val cutoff = now - span
    if (history.none { it.at <= cutoff }) return this
    return copy(history = history.filter { it.at > cutoff })
}

/** Run on resume even for inactive profiles. Never expire bookmarks or knowledge. */
fun IslandState.pruneHistory(now: Long = System.currentTimeMillis()): IslandState {
    val shelves = library.shelves.mapValues { (_, s) -> s.pruned(now) }
    return if (shelves == library.shelves) this else copy(library = library.copy(shelves = shelves))
}

fun IslandState.setHistoryDays(days: Int): IslandState {
    if (days !in validDays) return this
    val now = System.currentTimeMillis()
    // Extending the retention period must not bring back already expired visits.
    return withShelf(shelf.pruned(now).copy(days = days).pruned(now))
}

/** A successful handoff is an open, not evidence of having watched a work. */
fun IslandState.recordVisit(work: Work, now: Long = System.currentTimeMillis()): IslandState {
    val s = shelf.pruned(now)
    if (s.paused) return withShelf(s)
    val count = s.history.firstOrNull { it.work.id == work.id }?.count ?: 0
    val latest = Visit(work, now, count.coerceIn(0, Int.MAX_VALUE - 1) + 1)
    val rest = s.history.filterNot { it.work.id == work.id }
    // A phone clock can move backwards. Put a new visit before equal timestamps.
    val history = (listOf(latest) + rest).sortedByDescending { it.at }
    return withShelf(s.copy(history = history))
}

fun IslandState.removeVisit(id: String): IslandState =
    withShelf(shelf.copy(history = shelf.history.filterNot { it.work.id == id }))

fun IslandState.clearHistory(): IslandState = withShelf(shelf.copy(history = emptyList()))

private fun String.folderName(): String? = trim().takeIf { name ->
    name.isNotEmpty() && name.codePointCount(0, name.length) <= 40 &&
        name.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }
}

private fun LibraryState.match(name: String): String? =
    folders.keys.firstOrNull { it.equals(name.trim(), ignoreCase = true) }

fun IslandState.createFolder(name: String): IslandState {
    val clean = name.folderName() ?: return this
    if (library.match(clean) != null) return this
    return copy(library = library.copy(folders = library.folders + (clean to emptySet<String>())))
}

fun IslandState.renameFolder(old: String, name: String): IslandState {
    val original = library.match(old) ?: return this
    val clean = name.folderName() ?: return this
    val other = library.match(clean)
    if (other != null && other != original) return this
    val folders = library.folders.mapKeys { (key, _) -> if (key == original) clean else key }
    return copy(library = library.copy(folders = folders))
}

fun IslandState.deleteFolder(name: String): IslandState {
    val key = library.match(name) ?: return this
    return copy(library = library.copy(folders = library.folders - key))
}

internal fun LibraryState.file(id: String, names: Set<String>): LibraryState {
    val updated = folders.mapValues { (name, ids) ->
        when {
            name in names && id !in ids -> ids + id
            name !in names && id in ids -> ids - id
            else -> ids
        }
    }
    return if (updated == folders) this else copy(folders = updated)
}

fun IslandState.assignFolders(work: Work, names: Set<String>): IslandState {
    // A folder may have been deleted while the picker was open. Never erase other assignments on a stale save.
    val keys = names.map { library.match(it) ?: return this }.toSet()
    val saved = if (bookmarks.any { it.id == work.id }) this else toggleBookmark(work)
    return saved.copy(library = saved.library.file(work.id, keys))
}
