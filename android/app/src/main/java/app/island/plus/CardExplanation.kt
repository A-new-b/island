package app.island.plus

/** Use the current card, without calling a provider or inferring that a work has been watched. */
object CardExplanation {
    private val questions = setOf("为什么推荐这条", "为什么推荐这张", "为什么推荐这个", "为什么给我看这个",
        "为什么给我推荐这条", "为什么给我推荐这个", "这条为什么推荐", "为什么是这条", "为什么推荐它")
    fun recognizes(text: String) = text.trim().trimEnd('？','?','。','！','!') in questions

    /** Describe a visible overlap with today's list. The user may have imported or
     * withdrawn a batch since the work was found, so do not claim causality. */
    internal fun overlap(w: Work, s: IslandState): String? {
        if (!s.real || !s.auto || s.tab != 0 || w.demo || s.profile.interests.isEmpty()) return null
        val matches = InterestRules.terms(s.profile.interests).asSequence()
            .filter { InterestRules.relevance(w, listOf(it)) >= 6 }.take(3).toList()
        if (matches.isEmpty()) return null
        return "这条作品的标题或话题和你已确认的兴趣「${matches.joinToString("、")}」有关。"
    }

    fun reply(card: Work?, s: IslandState): String {
        val p = s.profile
        val w = p.feed.find { it.id == card?.id && it.id !in p.hidden && p.accepts(it) && it.demo != s.real }
        if (s.tab != 0 || w == null) return "回到发现页，把想问的卡片停在屏幕中间，再点我就能解释啦。"
        return buildString {
            append(if (s.gull) "这趟看的是" else "你眼前这张是")
            append("《").append(w.title).append("》。")
            if (w.demo) append("它来自本地选集。") else append("根据检索到的来源摘要，")
            append(w.reason)
            overlap(w, s)?.let { append(" ").append(it) }
            if (s.auto) p.weights()[w.topic]?.takeIf { it > 0 }?.let {
                append(" 你在这个档案里对「").append(w.topic).append("」的兴趣分是 ").append(it)
                append("，会影响后续排序。")
            }
        }
    }
}
