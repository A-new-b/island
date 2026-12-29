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
    private const val CHUNKS = "@chunks:"
    private const val MAX_CHARS = 128 * 1024

    @Serializable
    private data class Position(
        val home: Anchor = Anchor(), val saved: Anchor = Anchor(), val shown: Set<String> = emptySet(),
        val homeSearch: String? = null, val savedSearch: String? = null
    )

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
        val shared = s.copy(profiles = emptyMap())
        record("shared", shared) { json.encodeToString(shared) }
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
        val profiles = map.keys.filterNot { it == "shared" || it.startsWith("@") }.associateWith { name ->
            val profile = json.decodeFromString<Profile>(payload(name))
            if (NAV + name !in map) profile else {
                val pos = json.decodeFromString<Position>(payload(NAV + name))
                profile.copy(home = pos.home, saved = pos.saved, shown = pos.shown,
                    homeSearch = pos.homeSearch, savedSearch = pos.savedSearch)
            }
        }
        return common.copy(profiles = profiles, limit = common.limit.coerceIn(1, 999), tab = common.tab.coerceIn(0, 2)).seeded()
    }
}
