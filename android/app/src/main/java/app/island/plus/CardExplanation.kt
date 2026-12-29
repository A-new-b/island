package app.island.plus

/** Use the current card, without calling a provider or inferring that a work has been watched. */
object CardExplanation {
    private val questions = setOf("为什么推荐这条", "为什么推荐这张", "为什么推荐这个", "为什么给我看这个",
        "为什么给我推荐这条", "为什么给我推荐这个", "这条为什么推荐", "为什么是这条", "为什么推荐它")
    fun recognizes(text: String) = text.trim().trimEnd('？','?','。','！','!') in questions

    fun reply(card: Work?, s: IslandState): String {
        val p = s.profile
        val w = p.feed.find { it.id == card?.id && it.id !in p.hidden && p.accepts(it) && it.demo != s.real }
        if (s.tab != 0 || w == null) return "回到发现页，把想问的卡片停在屏幕中间，再点我就能解释啦。"
        return buildString {
            append(if (s.gull) "这趟看的是" else "你眼前这张是")
            append("《").append(w.title).append("》。")
            if (w.demo) append("它来自本地选集。") else append("根据检索到的来源摘要，")
            append(w.reason)
            if (s.auto) p.weights()[w.topic]?.takeIf { it > 0 }?.let {
                append(" 你在这个档案里对「").append(w.topic).append("」的兴趣分是 ").append(it)
                append("，会影响后续排序。")
            }
        }
    }
}
