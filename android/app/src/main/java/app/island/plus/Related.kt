package app.island.plus

import kotlinx.serialization.Serializable

/** Only the public result list and viewport are checkpointed when leaving the app.
 * Never copy the imported seed, account or original material into the current profile. */
@Serializable
data class RelatedReturn(
    val items: List<Work>, val anchor: Anchor, val source: String,
    val fromImports: Boolean = false
)

internal data class RelatedUi(
    val seed: InterestSeed? = null,
    val source: String = "全部",
    val fromImports: Boolean = false,
    val items: List<Work> = emptyList(),
    val anchor: Anchor = Anchor(),
    val message: String = "",
    val choosing: Boolean = true
) {
    val specific get() = seed?.source in Related.platforms
    val label get() = if (source == "全部") "跨平台" else "只看 $source"
    fun checkpoint(at: Anchor) = RelatedReturn(items, at, source, fromImports)
}

internal object Related {
    val platforms = setOf("B站", "YouTube", "小红书", "微信公众号", "博客", "GitHub")

    fun resume(r: RelatedReturn) = RelatedUi(source = r.source, items = r.items, anchor = r.anchor,
        fromImports = r.fromImports, choosing = false)

    fun seed(work: Work): InterestSeed {
        val w = if (work.demo) Demo.items.firstOrNull { it.id == work.id } ?: work else work
        val candidate = InterestSeed(w.id, SeedText.clean(w.title, 96), w.source)
        val suggested = InterestRules.suggest(candidate)
        val specific = suggested + listOf(w.topic)
        val valid = InterestRules.selected(candidate.copy(tags = specific))
        val fallback = if (w.title.isNotBlank()) when (w.kind) {
            "项目" -> "开源项目"
            else -> "同类作品"
        } else ""
        return candidate.copy(tags = valid.ifEmpty { listOf(fallback) })
    }

    fun query(seed: InterestSeed): String = InterestRules.similarQuery(seed).let { summary ->
        if (summary.isBlank() || seed.title.isBlank() && seed.tags.all { it in setOf("开源项目", "同类作品") }) ""
        else "$summary。推荐理由说明用途或主题的具体关联，优先不同作者，避免重复仓库和转发。"
    }

    suspend fun search(client: BailianClient, token: String, seed: InterestSeed, source: String,
                       p: Profile, charge: () -> Unit): List<Work> {
        val text = query(seed)
        require(text.isNotBlank() && (source == "全部" || source in platforms && source == seed.source))
        val candidates = client.search(token, text, "", source, emptyList(), charge)
        return select(seed, source, p, candidates, demo = false)
    }

    fun select(seed: InterestSeed, source: String, p: Profile, candidates: List<Work>, demo: Boolean): List<Work> {
        val terms = InterestRules.selected(seed)
        if (terms.isEmpty()) return emptyList()
        val possible = candidates.filter { it.demo == demo && (source == "全部" || it.source == source) }
        val available = p.permitted(possible, DemoMatch(""))
        val distinct = OriginKeys.exclude(available, listOf(seed))
        // On-device samples need local evidence. Online hits already have a cited, topic-specific reason.
        return distinct.mapNotNull { w ->
            val linked = terms.filter { term ->
                InterestRules.relevance(w, listOf(term)) > 0 ||
                    (term.length > 1 && w.reason.contains(term, ignoreCase = true))
            }
            if (demo && linked.isEmpty()) null else {
                val score = linked.size * 20 + InterestRules.relevance(w, terms) -
                    (if (w.id in p.seen) 2 else 0) - (if (w.style in p.less) 16 else 0)
                val lead = if (demo) "同样关注「${linked.first()}」。" else ""
                w.copy(reason = lead + w.reason) to score
            }
        }.sortedByDescending { it.second }.take(Browse.BATCH).map { it.first }
    }
}
