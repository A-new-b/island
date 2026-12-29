package app.island.plus

/** Only explicit, unambiguous requests change the source for one search.
 * A mention in the subject or in a negative clause is not a platform choice. */
internal object RequestedSource {
    private val labels = linkedMapOf(
        "b站" to "B站", "bilibili" to "B站", "哔哩哔哩" to "B站", "小红书" to "小红书",
        "微信公众号" to "微信公众号", "公众号" to "微信公众号", "youtube" to "YouTube",
        "github" to "GitHub", "博客" to "博客"
    )
    private val word = Regex("(?<![a-z0-9])(?:" + labels.keys.joinToString("|") + ")(?![a-z0-9])")
    private val start = Regex("""^(?:这次|请|帮我|给我|我想|我要|仅限|只想|只|仅|想|找|看|搜索|搜|推荐|在|从|去|来源|限定|换成|改成|要|到|里|[：: ])*+$""")
    private val end = Regex("""^(?:先|暂时|今天|这次)?(?:不要|不想看|不看|别推荐|除外|除外的|不需要|以外|之外)""")
    private val spacedB = Regex("""b\s+站""")
    private val originalLabel = Regex("(?<![a-z0-9])(?:b\\s+站|" + labels.keys.joinToString("|") + ")(?![a-z0-9])",
        RegexOption.IGNORE_CASE)
    private val separator = Regex("""[，,。；;！!？?\n]""")

    fun read(input: String): String? {
        val line = spacedB.replace(input.trim().lowercase(), "b站")
        val found = word.findAll(line).toList()
        if (found.isEmpty() || found.map { labels.getValue(it.value) }.distinct().size != 1) return null
        for (hit in found) {
            val lead = separator.split(line.take(hit.range.first)).last().trim()
            val rest = line.drop(hit.range.last + 1).trimStart()
            if (!start.matches(lead) || end.containsMatchIn(rest)) continue
            val explicit = lead.contains("只") || lead.contains("仅") || lead.contains("来源") ||
                lead.endsWith("在") || lead.endsWith("从") || lead.endsWith("去") ||
                lead.endsWith("换成") || lead.endsWith("改成")
            // "GitHub Actions" or "博客搭建" can be a subject rather than a destination.
            val site = labels.getValue(hit.value)
            if (explicit || rest.isEmpty() || rest.startsWith("上的") || rest.startsWith("里的") ||
                (lead.isEmpty() && site in setOf("B站", "小红书", "微信公众号", "YouTube")) ||
                (lead.isEmpty() && site == "GitHub" && (rest.startsWith("开源") || rest.startsWith("仓库"))))
                return site
        }
        return null
    }

    /** Follow the last unambiguous platform in the same acknowledged search. Any mention
     * in a newer turn (including "不要 GitHub") stops further inheritance. */
    fun forTurn(messages: List<Line>, text: String): String? {
        val turns = Dialogue.history(messages, text, true) + text
        val mention = turns.lastOrNull { word.containsMatchIn(spacedB.replace(it.lowercase(), "b站")) }
        return mention?.let(::read)
    }

    // Drop only a superseded platform directive from the request context. Never rewrite
    // the visible transcript, the subject after the directive or other exclusions.
    fun forContext(older: String, newer: List<String>): String {
        val previous = read(older) ?: return older
        if (newer.none { next ->
                conflicts(previous, read(next)) || SearchLimits.conflict(previous, "全部", next, null) != null
            }) return older
        for (match in originalLabel.findAll(older)) {
            val clause = separator.findAll(older.take(match.range.first)).lastOrNull()?.range?.last?.plus(1) ?: 0
            val lead = older.substring(clause, match.range.first).trim()
            if (!start.matches(lead) || end.containsMatchIn(older.drop(match.range.last + 1).trimStart())) continue
            return older.removeRange(clause, match.range.last + 1).trim(' ', '，', ',', '。', '；', ';')
        }
        return older
    }

    fun conflicts(filter: String, request: String?) =
        request != null && filter != "全部" && filter != request
}

internal fun Profile.forQuestion(requested: String?, ignoreOnce: Boolean): Profile {
    val active = searchScope(ignoreOnce)
    if (requested == null || active.source == requested) return active
    return active.copy(source = requested, previous = active.previous ?: ReturnList.from(active),
        homeSearch = null, reserve = emptyList())
}

internal fun Profile.relaxable(requested: String?): Boolean =
    (requested == null && source != "全部") || format != "全部" || topic != "全部"
