package app.island.plus

import android.content.Context
import androidx.room.*
import kotlinx.serialization.Serializable

@Serializable
data class Work(
    val url: String, val title: String, val topic: String, val style: String,
    val reason: String, val photo: String, val demo: Boolean = false
) {
    @kotlinx.serialization.Transient private val address = Sources.describe(url)
    val id: String get() = address.id
    val source: String get() = address.source
    val kind: String get() = address.kind
    internal val eligibleForAi by lazy { KnowledgeEngine.eligible(this) }
    fun bookmark() = copy(reason = "", topic = "", style = "", photo = "lake")
}

@Serializable data class Line(val text: String, val mine: Boolean, val gull: Boolean = false,
                              val local: Boolean = false, val scope: String = "")
@Serializable data class Anchor(
    val key: String = "", val index: Int = 0, val offset: Int = 0, val opened: String = "",
    val wide: Boolean = false
) {
    fun indexIn(keys: List<String>) = keys.indexOf(key).takeIf { it >= 0 } ?: index.coerceIn(keys.indices)

    // Pixel offsets are only meaningful within the same card layout. Until the
    // next user scroll, preserve the original position for a rotation back.
    fun inLayout(keys: List<String>, wide: Boolean): Anchor {
        val changed = this.wide != wide
        val target = if (changed && opened.isNotBlank()) keys.indexOf(opened) else -1
        val i = if (target > 0) target else indexIn(keys)
        return Anchor(keys[i], i, if (changed) 0 else offset.coerceAtLeast(0),
            if (changed && target < 1) "" else opened, wide)
    }
}
@Serializable data class Signal(val topic: String, val kind: String, val weight: Int, val work: String = "")

@Serializable
data class Profile(
    val feed: List<Work> = emptyList(),
    val source: String = "全部", val format: String = "全部", val topic: String = "全部",
    val wish: String = "想看真实的创作过程、亲身实践和有用的生活经验。",
    val avoid: String = "贩卖焦虑、营销软文、标题党",
    val query: String = "", val hidden: Map<String, String> = emptyMap(),
    val less: Set<String> = emptySet(), val messages: List<Line> = emptyList(),
    val memories: List<String> = emptyList(), val signals: List<Signal> = emptyList(),
    val paused: Boolean = false, val seen: Set<String> = emptySet(),
    val home: Anchor = Anchor(), val saved: Anchor = Anchor(), val batch: Int = 0,
    val exhausted: Boolean = false, val lastAuto: String = "",
    val homeSearch: String? = null, val savedSearch: String? = null,
    val reserve: List<Work> = emptyList(), val shown: Set<String> = emptySet(),
    val previous: ReturnList? = null, val autoClaimed: Boolean = false,
    val interests: List<InterestBatch> = emptyList(), val relatedReturn: RelatedReturn? = null
) {
    fun withSearch(savedTab: Boolean, term: String?) = if (savedTab)
        copy(savedSearch = term?.take(120), saved = Anchor())
    else copy(homeSearch = term?.take(120), home = Anchor())

    fun feedback(w: Work, reduce: Boolean, auto: Boolean): Profile {
        val next = if (reduce) copy(less = less + w.style) else copy(hidden = hidden + (w.id to w.title))
        val signal = if (reduce) Signal(w.topic, "少看", 0, w.style) else Signal(w.topic, "隐藏", -2, w.id)
        return if (reduce && w.style in less || !reduce && w.id in hidden) this else next.note(auto, signal)
    }

    fun weights() = signals.groupBy { it.topic }.mapValues { (_, events) ->
        events.sumOf { it.weight }.coerceIn(-10, 10)
    }
    fun note(auto: Boolean, signal: Signal): Profile {
        if (!auto || paused || signal.topic.isBlank()) return this
        if (signal.kind == "点开" && signals.any { it.kind == "点开" && it.work == signal.work }) return this
        val updated = if (signal.kind == "收藏") signals.filterNot { it.work == signal.work && it.kind == "收藏" } else signals
        return copy(signals = (updated + signal).takeLast(200))
    }
    fun accepts(w: Work) = (source == "全部" || w.source == source) &&
        (format == "全部" || w.kind == format) && (topic == "全部" || w.topic == topic)

    fun preference(auto: Boolean): String = buildString {
        append("明确避开：").append(avoid.take(160))
        append("；减少表达：").append(less.joinToString().take(100))
        append("；想看：").append(wish.take(200))
        append("；主动记忆：").append(memories.takeLast(4).joinToString().take(160))
        if (auto) append("；仅作参考的兴趣权重：").append(weights().entries.sortedByDescending { it.value }.take(6))
        if (format != "全部") append("；形式：").append(format)
        if (topic != "全部") append("；话题：").append(topic)
        if (auto && interests.isNotEmpty()) {
            val words = InterestRules.terms(interests)
            if (words.isNotEmpty()) append("；用户确认的兴趣词：").append(words.joinToString("、"))
        }
    }

    fun permitted(candidates: List<Work>, guard: DemoMatch = DemoMatch(query)): List<Work> {
        val bans = avoid.split('、', '，', ',', '\n', '；').map(String::trim).filter(String::isNotBlank)
        val blocked = guard.avoidList(bans)
        return candidates.distinctBy { it.id }.filter { w ->
            w.id !in hidden && !guard.excludes(w) && !blocked(w)
        }
    }

    fun rank(candidates: List<Work>, auto: Boolean, intent: String = query,
             includeInterestBonus: Boolean = true): List<Work> {
        val guard = DemoMatch(intent)
        val scores = if (auto) weights() else emptyMap()
        val terms = if (auto && includeInterestBonus && interests.isNotEmpty()) InterestRules.terms(interests) else emptyList()
        val accepted = permitted(candidates, guard)
        val fresh = if (auto && interests.isNotEmpty()) OriginKeys.exclude(accepted, interests.flatMap { it.items }) else accepted
        return fresh.map { w ->
            val match = if (guard.boosts(w.topic)) 60 else 0
            val interest = if (w.topic.isNotBlank() && wish.contains(w.topic, true)) 5 else 0
            val imported = if (terms.isEmpty()) 0 else InterestRules.bonus(w, terms)
            w to (match + interest + imported + (scores[w.topic] ?: 0) - (if (w.style in less) 18 else 0))
        }.sortedByDescending { it.second }.map { it.first }
    }
}

@Serializable
data class IslandState(
    val auto: Boolean = false, val gull: Boolean = false, val overlay: Boolean = false,
    val quiet: Boolean = false, val automatic: Boolean = false, val limit: Int = 30,
    val profiles: Map<String, Profile> = emptyMap(),
    val bookmarks: List<Work> = emptyList(), val tab: Int = 0,
    val real: Boolean = false, val tutorialSeen: Boolean = false,
    val library: LibraryState = LibraryState(),
    val provider: AiProvider = AiProvider.BAILIAN,
    val models: Map<String, String> = emptyMap()
) {
    val slot: String get() = (if (real) "live" else "sample") + (if (auto) "-learn" else "-manual")
    val profile: Profile get() = profiles[slot] ?: Profile()
    fun update(p: Profile) = copy(profiles = profiles + (slot to p))
    fun afterLaunch(work: Work, success: Boolean, chooser: Boolean = false): IslandState {
        val p = profile
        if (p.relatedReturn?.anchor?.opened == work.id) {
            if (!success || chooser || work.demo == real) return this
            val seen = (p.seen + work.id).toList().takeLast(300).toSet()
            return update(p.copy(seen = seen).note(auto, Signal(work.topic, "点开", 1, work.id)))
        }
        if (tab !in 0..1) return this
        val anchor = if (tab == 0) p.home else p.saved
        if (anchor.opened != work.id) return this
        if (!success) {
            val clean = anchor.copy(opened = "")
            return update(if (tab == 0) p.copy(home = clean) else p.copy(saved = clean))
        }
        if (chooser || tab == 1 || work.demo == real) return this
        val seen = (p.seen + work.id).toList().takeLast(300).toSet()
        return update(p.copy(seen = seen).note(auto, Signal(work.topic, "点开", 1, work.id)))
    }
    fun seeded(): IslandState = if (real || slot in profiles) this else
        update(Profile(feed = Demo.items.take(6), batch = 1))
    internal fun beforeOpen(w: Work, anchor: Anchor, list: RelatedReturn? = null): IslandState {
        val target = anchor.copy(opened = w.id)
        val p = profile
        return update(when {
            list != null -> p.copy(relatedReturn = list.copy(anchor = target))
            tab == 0 -> p.copy(home = target, relatedReturn = null)
            else -> p.copy(saved = target, relatedReturn = null)
        })
    }

    fun toggleBookmark(work: Work): IslandState {
        val exists = bookmarks.any { it.id == work.id }
        val items = if (exists) bookmarks.filterNot { it.id == work.id } else listOf(work.bookmark()) + bookmarks
        var p = profile
        if (auto && !p.paused && work.demo != real) {
            p = if (exists) p.copy(signals = p.signals.filterNot { it.kind == "收藏" && it.work == work.id })
                else p.note(true, Signal(work.topic, "收藏", 4, work.id))
        }
        // The anchor is keyed by work. Keep it across insertions and unrelated removals.
        // If the opened work was removed, indexIn falls back to the nearest valid neighbour.
        val saved = if (exists && p.saved.opened == work.id) p.saved.copy(opened = "") else p.saved
        val next = if (exists) library.file(work.id, emptySet()) else library
        return copy(bookmarks = items, library = next).update(p.copy(saved = if (items.isEmpty()) Anchor() else saved))
    }
}

// Each profile is stored separately. Shared settings and neutral bookmarks never contain a model credential.
@Entity(tableName = "snapshots")
data class Snapshot(@PrimaryKey val slot: String, val payload: String)

/** Avoid selecting a legacy multi-megabyte value into a single Android CursorWindow. */
data class ReadableRow(val slot: String, val body: String?)

@Dao
interface Snapshots {
    @Query("SELECT slot, CASE WHEN length(CAST(payload AS BLOB)) <= 524288 THEN payload END AS body FROM snapshots")
    suspend fun readable(): List<ReadableRow>

    @Query("SELECT substr(payload, :start, :size) FROM snapshots WHERE slot = :slot")
    suspend fun portion(slot: String, start: Int, size: Int): String

    @Transaction
    suspend fun all(): List<Snapshot> {
        val headers = readable()
        if (headers.none { it.body == null }) return headers.map { Snapshot(it.slot, requireNotNull(it.body)) }
        val rows = headers.map { header ->
            val value = header.body ?: buildString {
                // SQLite indexes text by Unicode code points, starting at one.
                val step = 96 * 1024
                var start = 1
                while (true) {
                    val part = portion(header.slot, start, step)
                    append(part)
                    if (part.codePointCount(0, part.length) < step) break
                    start += step
                }
            }
            Snapshot(header.slot, value)
        }
        // Only replace the old representation if every profile has decoded successfully.
        val before = LocalFormat.Layout(rows)
        val after = LocalFormat.layout(LocalFormat.decode(rows))
        applyChanges(after.changed(before), after.removed(before))
        return after.rows.values.toList()
    }
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rows: List<Snapshot>)

    @Query("DELETE FROM snapshots WHERE slot IN (:names)") suspend fun drop(names: List<String>)

    @Transaction
    suspend fun applyChanges(changed: List<Snapshot>, removed: List<String>) {
        // Removing stale chunks and updating the manifest must be atomic.
        removed.chunked(400).forEach { drop(it) }
        if (changed.isNotEmpty()) put(changed)
    }
}

@Database(entities = [Snapshot::class], version = 1, exportSchema = true)
abstract class IslandDb : RoomDatabase() {
    abstract fun snapshots(): Snapshots
    companion object {
        @Volatile private var instance: IslandDb? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, IslandDb::class.java, "island.db")
                .build().also { instance = it }
        }
    }
}
