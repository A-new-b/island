package app.island.plus

import kotlinx.serialization.Serializable

/** Keep at most one return point. Messages, corrections and favourites made during the detour survive. */
@Serializable
data class ReturnList(
    val feed: List<Work>, val home: Anchor, val query: String, val keyword: String?,
    val source: String, val format: String, val topic: String, val exhausted: Boolean,
    val reserve: List<Work>, val autoClaimed: Boolean, val shown: Set<String>
) {
    companion object {
        fun from(p: Profile) = ReturnList(p.feed, p.home, p.query, p.homeSearch,
            p.source, p.format, p.topic, p.exhausted, p.reserve, p.autoClaimed, p.shown)
    }
}

fun Profile.filters() = listOf(source, format, topic).filterNot { it == "全部" }.joinToString(" · ")

internal fun Anchor.canReturnTo(items: List<Work>, hidden: Set<String>): Boolean =
    if (index == 0) items.isNotEmpty() else key !in hidden && items.any { it.id == key }

fun Profile.resumeList(): Profile {
    val r = previous ?: return this
    return copy(feed = r.feed, query = r.query, home = r.home, homeSearch = r.keyword,
        source = r.source, format = r.format, topic = r.topic, exhausted = r.exhausted,
        reserve = r.reserve, autoClaimed = r.autoClaimed, shown = r.shown, previous = null, batch = batch + 1)
}

fun Profile.searchScope(ignoreOnce: Boolean): Profile {
    val base = resumeList()
    return if (!ignoreOnce || base.filters().isBlank()) base else
        base.copy(source = "全部", format = "全部", topic = "全部", previous = ReturnList.from(base),
            reserve = emptyList(), homeSearch = null)
}

/** Unseen works never leave this profile. Only a refresh of the same task can replenish its reserve. */
internal object Browse {
    const val LIMIT = 300
    private const val KEEP = 36
    const val BATCH = 6

    fun mayExtend(p: Profile) = !p.exhausted && p.feed.size < LIMIT

    fun matches(p: Profile, candidates: List<Work>, auto: Boolean, text: String, live: Boolean,
                requested: String? = RequestedSource.read(text)): List<Work> {
        val ranked = p.rank(candidates, auto, text)
        if (!live) return ranked.filter(DemoMatch(text)::matches)
        if (requested == null) return ranked
        return ranked.filter { it.source == requested }
    }

    fun display(p: Profile, works: List<Work>, text: String, append: Boolean, live: Boolean,
                exhausted: Boolean, freshTask: Boolean = false): Profile {
        val batch = works.distinctBy { it.id }.take(if (append) minOf(BATCH, (LIMIT - p.feed.size).coerceAtLeast(0)) else BATCH)
        val feed = if (append) p.feed + batch else batch
        val blocked = feed.mapTo(hashSetOf()) { it.id }
        val pool = when {
            !live || freshTask || p.query != text -> emptyList()
            append -> p.reserve
            else -> p.feed.filterNot { it.id in p.shown } + p.reserve
        }
        val reserve = pool.filterNot { it.id in blocked || it.id in p.seen || it.id in p.hidden }
            .distinctBy { it.id }.take(KEEP)
        return p.copy(feed = feed, query = text, home = if (append) p.home else Anchor(),
            homeSearch = if (append) p.homeSearch else null, batch = p.batch + 1,
            exhausted = exhausted || feed.size >= LIMIT, reserve = reserve, autoClaimed = false,
            shown = if (append) p.shown else emptySet())
    }

    /** A cache hit must not be followed by a paid request in the same gesture. */
    fun cached(p: Profile): Profile? {
        if (p.reserve.isEmpty() || p.feed.size >= LIMIT) return null
        val blocked = p.feed.mapTo(hashSetOf()) { it.id }
        val works = p.permitted(p.reserve).filter {
            !it.demo && it.id !in p.shown && it.id !in blocked && it.id !in p.seen && p.accepts(it)
        }.take(BATCH)
        return if (works.isEmpty()) null else display(p, works, p.query, append = true, live = true, exhausted = false)
    }
}

internal data class Relaxation(val query: String, val choices: List<Work>,
                               val requested: String? = RequestedSource.read(query)) {
    val label: String get() = if (choices.isEmpty()) "重新联网 · 用 1 次" else "另有 ${choices.size} 条 · 免次数"
}
