package app.island.plus

import android.content.Context
import androidx.room.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class Work(
    val url: String, val title: String, val topic: String, val style: String,
    val reason: String, val photo: String, val demo: Boolean = false
) {
    @kotlinx.serialization.Transient val id: String = Sources.identity(url) ?: url
    @kotlinx.serialization.Transient val source: String = Sources.name(url)
    @kotlinx.serialization.Transient val kind: String = Sources.kind(url)
    fun bookmark() = copy(reason = "", topic = "", style = "", photo = "lake")
}

@Serializable data class Line(val text: String, val mine: Boolean, val gull: Boolean = false,
                              val local: Boolean = false, val scope: String = "")
@Serializable data class Anchor(val key: String = "", val index: Int = 0, val offset: Int = 0, val opened: String = "") {
    fun indexIn(keys: List<String>) = keys.indexOf(key).takeIf { it >= 0 } ?: index.coerceIn(keys.indices)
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
        return candidates.distinctBy { it.id }.filter { w ->
            w.id !in hidden && !guard.excludes(w) &&
                bans.none { term -> listOf(w.title, w.style, w.topic).any { it.contains(term, true) } }
        }
    }

    fun rank(candidates: List<Work>, auto: Boolean, intent: String = query): List<Work> {
        val guard = DemoMatch(intent)
        val scores = if (auto) weights() else emptyMap()
        val terms = if (auto && interests.isNotEmpty()) InterestRules.terms(interests) else emptyList()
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
    val real: Boolean = false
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
    fun toggleBookmark(work: Work): IslandState {
        val exists = bookmarks.any { it.id == work.id }
        val items = if (exists) bookmarks.filterNot { it.id == work.id } else listOf(work.bookmark()) + bookmarks
        var p = profile
        if (auto && !p.paused && work.demo != real) {
            p = if (exists) p.copy(signals = p.signals.filterNot { it.kind == "收藏" && it.work == work.id })
                else p.note(true, Signal(work.topic, "收藏", 4, work.id))
        }
        return copy(bookmarks = items).update(p.copy(saved = Anchor()))
    }
}

// Each profile is stored separately. Shared settings and neutral bookmarks never contain a model credential.
@Entity(tableName = "snapshots")
data class Snapshot(@PrimaryKey val slot: String, val payload: String)

@Dao
interface Snapshots {
    @Query("SELECT * FROM snapshots") suspend fun all(): List<Snapshot>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rows: List<Snapshot>)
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

object LocalFormat {
    private val json = Json { ignoreUnknownKeys = true }
    fun encode(s: IslandState): List<Snapshot> =
        listOf(Snapshot("shared", json.encodeToString(s.copy(profiles = emptyMap())))) +
            s.profiles.map { Snapshot(it.key, json.encodeToString(it.value)) }

    fun decode(rows: List<Snapshot>): IslandState {
        val common = rows.find { it.slot == "shared" }?.let { json.decodeFromString<IslandState>(it.payload) } ?: IslandState()
        return common.copy(profiles = rows.filterNot { it.slot == "shared" }
            .associate { it.slot to json.decodeFromString<Profile>(it.payload) },
            limit = common.limit.coerceIn(1, 999), tab = common.tab.coerceIn(0, 2)).seeded()
    }
}
