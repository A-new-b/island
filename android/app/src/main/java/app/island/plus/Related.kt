package app.island.plus

import kotlinx.serialization.Serializable

/** Only the public result list and viewport are checkpointed when leaving the app.
 * Never copy the imported seed, account or original material into the current profile. */
@Serializable
data class RelatedReturn(
    val items: List<Work>, val anchor: Anchor, val source: String,
    val fromImports: Boolean = false
)

internal enum class RelatedBack(val description: String) {
    CANCEL("取消查找"), RESULTS("回到结果"), ORIGIN("返回原列表")
}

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
    fun backAction(busy: Boolean) = when {
        busy -> RelatedBack.CANCEL
        choosing && items.isNotEmpty() -> RelatedBack.RESULTS
        else -> RelatedBack.ORIGIN
    }
    fun hasResultsFor(scope: String) = scope == source && items.isNotEmpty()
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

    private val fallback = setOf("开源项目", "同类作品", "GitHub 项目")
    private val broad = fallback + setOf("生活", "创作", "其他", "编程")

    fun focus(seed: InterestSeed): List<String> {
        val labels = InterestRules.selected(seed)
        val topics = labels.filterNot { it in fallback }
        if (topics.isEmpty()) {
            val title = InterestRules.cleanText(seed, seed.title, 96)
            if (title.isEmpty() || title in fallback) return emptyList()
            return InterestRules.selected(seed.copy(tags = listOf(title)))
        }
        return topics.filterNot { it in broad }.ifEmpty { topics }
    }

    fun query(seed: InterestSeed): String {
        val terms = focus(seed)
        if (terms.isEmpty()) return ""
        val summary = InterestRules.similarQuery(seed.copy(tags = terms))
        if (summary.isBlank()) return ""
        return "$summary。推荐理由说明用途或主题的具体关联，优先不同作者，避免重复仓库和转发。没有关联时略过。"
    }

    suspend fun search(client: BailianClient, token: String, seed: InterestSeed, source: String,
                       p: Profile, charge: RequestCharge): List<Work> {
        val text = query(seed)
        require(text.isNotBlank() && (source == "全部" || source in platforms && source == seed.source))
        val candidates = client.search(token, text, "", source, emptyList(), charge)
        return select(seed, source, p, candidates, demo = false)
    }

    fun select(seed: InterestSeed, source: String, p: Profile, candidates: List<Work>, demo: Boolean): List<Work> {
        val terms = focus(seed)
        if (terms.isEmpty()) return emptyList()
        val possible = candidates.filter { it.demo == demo && (source == "全部" || it.source == source) }
        val available = p.permitted(possible)
        val distinct = OriginKeys.exclude(available, listOf(seed))
        // A source reference proves provenance, not relevance. Require a concrete topic or purpose.
        return distinct.mapNotNull { w ->
            val linked = terms.filter { term ->
                InterestRules.relevance(w, listOf(term)) > 0 ||
                    (term.length > 1 && InterestRules.relatedText(w.reason, term))
            }
            if (linked.isEmpty()) null else {
                val score = linked.size * 20 + InterestRules.relevance(w, terms) -
                    (if (w.id in p.seen) 2 else 0) - (if (w.style in p.less) 16 else 0)
                val lead = if (demo) "同样关注「${linked.first()}」。" else ""
                w.copy(reason = lead + w.reason) to score
            }
        }.sortedByDescending { it.second }.take(Browse.BATCH).map { it.first }
    }
}
