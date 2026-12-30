package app.island.plus

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Existing V4 snapshots are still valid. Scrolling updates only a small per-profile row.
 * Split oversized UTF-16 strings well below the practical SQLite cursor row limit. */
object LocalFormat {
    private val json = Json { ignoreUnknownKeys = true }
    private const val PART = "@part:"
    private const val NAV = "@nav:"
    private const val FOLDERS = "@folders"
    private const val SHELF = "@shelf:"
    private const val HISTORY = "@history:"
    private const val ENTRIES = "@entries:"
    private const val CHUNKS = "@chunks:"
    private const val MAX_CHARS = 128 * 1024

    @Serializable
    private data class Position(
        val home: Anchor = Anchor(), val saved: Anchor = Anchor(), val shown: Set<String> = emptySet(),
        val homeSearch: String? = null, val savedSearch: String? = null
    )

    @Serializable
    private data class ShelfIndex(val settings: Shelf, val visits: Int, val entries: Int)

    internal data class Segment(val input: Any, val rows: List<Snapshot>)
    internal data class Layout(val segments: Map<String, Segment>, val rows: Map<String, Snapshot>) {
        constructor(saved: List<Snapshot>) : this(emptyMap(), saved.associateBy { it.slot })
        fun changed(before: Layout) = rows.values.filter { before.rows[it.slot] != it }
        fun removed(before: Layout) = (before.rows.keys - rows.keys).toList()
    }

    private fun pack(slot: String, payload: String): List<Snapshot> {
        if (payload.length <= MAX_CHARS) return listOf(Snapshot(slot, payload))
        val parts = mutableListOf<Snapshot>()
        var start = 0
        while (start < payload.length) {
            var end = minOf(start + MAX_CHARS, payload.length)
            if (end < payload.length && payload[end - 1].isHighSurrogate()) end--
            parts += Snapshot("$PART${parts.size}:$slot", payload.substring(start, end))
            start = end
        }
        return listOf(Snapshot(slot, "$CHUNKS${parts.size}")) + parts
    }

    internal fun layout(s: IslandState, previous: Layout = Layout(emptyList())): Layout {
        val sections = linkedMapOf<String, Segment>()
        fun record(name: String, data: Any, make: () -> String) {
            val old = previous.segments[name]
            sections[name] = if (old != null && old.input == data) old else Segment(data, pack(name, make()))
        }
        val shared = s.copy(profiles = emptyMap(), library = LibraryState())
        record("shared", shared) { json.encodeToString(shared) }
        // Reuse unchanged chunks on scroll. Updating a visit never rewrites the knowledge collection.
        val folders = s.library.folders
        if (folders.isNotEmpty()) record(FOLDERS, folders) { json.encodeToString(folders) }
        for ((slot, shelf) in s.library.shelves) {
            val index = ShelfIndex(shelf.copy(history = emptyList(), entries = emptyList()),
                shelf.history.size, shelf.entries.size)
            record(SHELF + slot, index) { json.encodeToString(index) }
            if (index.visits > 0) record(HISTORY + slot, shelf.history) { json.encodeToString(shelf.history) }
            if (index.entries > 0) record(ENTRIES + slot, shelf.entries) { json.encodeToString(shelf.entries) }
        }
        for ((slot, p) in s.profiles) {
            val body = p.copy(home = Anchor(), saved = Anchor(), shown = emptySet(), homeSearch = null, savedSearch = null)
            record(slot, body) { json.encodeToString(body) }
            val pos = Position(p.home, p.saved, p.shown, p.homeSearch, p.savedSearch)
            if (pos != Position()) record(NAV + slot, pos) { json.encodeToString(pos) }
        }
        return Layout(sections, sections.values.flatMap { it.rows }.associateBy { it.slot })
    }

    fun encode(s: IslandState): List<Snapshot> = layout(s).rows.values.toList()

    fun decode(rows: List<Snapshot>): IslandState {
        val map = rows.associate { it.slot to it.payload }
        fun payload(key: String): String {
            val text = map.getValue(key)
            if (!text.startsWith(CHUNKS)) return text
            val size = text.removePrefix(CHUNKS).toInt()
            require(size in 1..rows.size)
            return buildString {
                repeat(size) { append(map.getValue("$PART$it:$key")) }
            }
        }
        val common = if ("shared" in map) json.decodeFromString<IslandState>(payload("shared")) else IslandState()
        val folders = if (FOLDERS in map) json.decodeFromString<Map<String, Set<String>>>(payload(FOLDERS))
            else common.library.folders
        val shelves = map.keys.filter { it.startsWith(SHELF) }.associate { name ->
            val slot = name.removePrefix(SHELF)
            val index = json.decodeFromString<ShelfIndex>(payload(name))
            val history = if (index.visits == 0) emptyList()
                else json.decodeFromString<List<Visit>>(payload(HISTORY + slot))
            val entries = if (index.entries == 0) emptyList()
                else json.decodeFromString<List<KnowledgeEntry>>(payload(ENTRIES + slot))
            require(history.size == index.visits && entries.size == index.entries)
            slot to index.settings.copy(history = history, entries = entries)
        }
        // A missing index must not quietly discard its remaining data on the next save.
        for (name in map.keys) {
            when {
                name.startsWith(HISTORY) -> require(shelves.getValue(name.removePrefix(HISTORY)).history.isNotEmpty())
                name.startsWith(ENTRIES) -> require(shelves.getValue(name.removePrefix(ENTRIES)).entries.isNotEmpty())
            }
        }
        val profiles = map.keys.filterNot { it == "shared" || it.startsWith("@") }.associateWith { name ->
            val profile = json.decodeFromString<Profile>(payload(name))
            if (NAV + name !in map) profile else {
                val pos = json.decodeFromString<Position>(payload(NAV + name))
                profile.copy(home = pos.home, saved = pos.saved, shown = pos.shown,
                    homeSearch = pos.homeSearch, savedSearch = pos.savedSearch)
            }
        }
        val library = LibraryState(folders, common.library.shelves + shelves)
        return common.copy(profiles = profiles, library = library,
            limit = common.limit.coerceIn(1, 999), tab = common.tab.coerceIn(0, 2)).seeded()
    }
}
