package app.island.plus

import java.text.Normalizer

/** Offline only. A suggested label is never a confirmed label. */
object InterestRules {
    const val MAX_TAGS = 6
    const val MAX_TAG_LENGTH = 24
    const val MAX_BATCH = 100
    const val MAX_ITEMS = 240
    const val MAX_TERMS = 24

    private val spaces = Regex("""\s+""")
    private val stop = Regex(
        """[\r\n@?&=]|https?[:/]|www\.|附言|附注|备注|私信|留言|转发给|分享给|分享自|快来看|""" +
            """账号|帐号|用户名|用户ID|密钥|令牌|提取码|口令|(?:作者|发布者|UP主|owner|username|author|uid|note|token)\s*[:：]|""" +
            """\b(?:BV[0-9a-z]{10}|av\d+|gh[pousr]_\w+|sk-[\w-]+)\b""", RegexOption.IGNORE_CASE
    )
    private val placeholder = Regex("""(?:待补充.*|无标题|暂无标题|未知标题|untitled|BV[0-9a-z]{10}|av\d+)""", RegexOption.IGNORE_CASE)
    private val termShape = Regex("""[\p{L}\p{N}][\p{L}\p{N} +#.-]*""")
    private val literal = Regex("""(?:\w+://|www\.|\b[\w-]+\.[a-z]{2,}\b|[\p{L}\p{N}_-]+/[a-z0-9_.-]+)""", RegexOption.IGNORE_CASE)
    private val techLabels = setOf(".net", "node.js", "vue.js", "next.js", "react.js", "nuxt.js", "asp.net")

    // The vocabulary is a preview aid, never a whitelist of what a person can choose.
    private val topics = listOf(
        "街头摄影" to "街头摄影|街拍|street[ -]photography",
        "后期" to "摄影后期|后期处理|修图|调色|lightroom|photo[ -]editing|photo[ -]editor",
        "摄影" to "摄影|拍照|photography",
        "手冲咖啡" to "手冲|v60|pour[ -]over",
        "咖啡" to "咖啡|coffee|espresso",
        "做饭" to "做饭|烹饪|菜谱|料理|cooking",
        "阅读" to "阅读|读书|电子书|ebook|e-book|reader",
        "徒步" to "徒步|登山|hiking",
        "旅行" to "旅行|旅游|travel",
        "生活" to "生活|日常|收纳",
        "手作" to "手作|木工|手工",
        "自然" to "自然风光|观鸟|自然纪录",
        "Android 开发" to "安卓|android",
        "独立开发" to "独立开发|indie[ -]hacker",
        "编程" to "编程|程序设计|programming",
        "Kotlin" to "kotlin",
        "Python" to "python",
        "大模型" to "大模型|大语言模型|llms?|large[ -]language[ -]models?",
        "机器学习" to "机器学习|machine[ -]learning",
        "AI" to "人工智能|ai|artificial[ -]intelligence"
    ).associate { (label, pattern) ->
        val aliases = pattern.split('|').joinToString("|") { word ->
            if (word.first() in 'a'..'z') "(?<![a-z0-9])$word(?![a-z0-9])" else word
        }
        label to Regex(aliases, RegexOption.IGNORE_CASE)
    }

    internal fun knownTopic(word: String) = topics.values.any { it.matches(word) }

    private fun owner(seed: InterestSeed): String {
        val id = seed.id.take(128)
        return when {
            id.startsWith("gh:", true) -> id.substringAfter(':').substringBefore('/')
            else -> seed.url.take(128).substringAfter("github.com/", "").substringBefore('/')
        }
    }

    private fun normalized(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).trim()

    // ASCII words must be complete: AI is relevant to "AI摄影", not "train".
    private fun containsWord(value: String, term: String): Boolean {
        if (term.isBlank()) return false
        fun latin(c: Char?) = c != null && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9')
        var index = value.indexOf(term, ignoreCase = true)
        while (index >= 0) {
            val end = index + term.length
            if ((!latin(term.first()) || !latin(value.getOrNull(index - 1))) &&
                (!latin(term.last()) || !latin(value.getOrNull(end)))) return true
            index = value.indexOf(term, index + 1, ignoreCase = true)
        }
        return false
    }

    internal fun cleanText(seed: InterestSeed, raw: String, limit: Int): String {
        val line = normalized(SeedText.clean(raw, 1024))
        val head = line.substring(0, stop.find(line)?.range?.first ?: line.length)
        val cleaned = SeedText.clean(head, limit).trim(' ', '-', '|', '。', '，', '、')
        val account = owner(seed)
        return if (placeholder.matches(cleaned) || literal.containsMatchIn(cleaned) ||
            containsWord(cleaned, account)) "" else cleaned
    }

    // Reject a tainted tag as a whole rather than turn part of a URL or a handle into a topic.
    private fun tag(seed: InterestSeed, raw: String): String? {
        if (raw.length > MAX_TAG_LENGTH * 2 || raw.any { it.isISOControl() }) return null
        val value = normalized(raw).replace(spaces, " ")
        if (value.length !in 1..MAX_TAG_LENGTH || value.none(Char::isLetter)) return null
        if (value.lowercase() !in techLabels && (!termShape.matches(value) || '.' in value)) return null
        val account = owner(seed)
        if (containsWord(value, account)) return null
        if (stop.containsMatchIn(value) || placeholder.matches(value) || SeedText.clean(value, 64) != value) return null
        return value
    }

    fun suggest(seed: InterestSeed): List<String> {
        if (seed.title.isBlank()) return emptyList()
        val title = cleanText(seed, seed.title, 96)
        if (title.isBlank() && seed.source != "GitHub") return emptyList()
        val result = mutableListOf<String>()
        fun add(value: String) {
            if (result.size < MAX_TAGS && result.none { it.equals(value, true) }) result += value
        }
        fun extract(value: String) {
            for ((label, match) in topics) if (match.containsMatchIn(value)) add(label)
        }
        extract(title)
        for (hint in seed.hints.take(24)) {
            val word = tag(seed, hint) ?: continue
            add(topics.entries.firstOrNull { it.value.matches(word) }?.key ?: word)
        }
        extract(cleanText(seed, seed.summary, 140))
        return result
    }

    fun selected(seed: InterestSeed): List<String> = seed.tags.asSequence().take(24)
        .mapNotNull { tag(seed, it) }.distinctBy { it.lowercase() }.take(MAX_TAGS).toList()

    /** Newest batches first. A second reference to the same topic never gives it extra weight. */
    fun terms(batches: List<InterestBatch>): List<String> = batches.asSequence()
        .flatMap { it.items.asSequence() }.take(MAX_ITEMS)
        .flatMap { selected(it).asSequence() }
        .distinctBy { it.lowercase() }.take(MAX_TERMS).toList()

    /** Only call this at confirmation. A batch either fits in full or leaves the prior state intact. */
    fun merge(batches: List<InterestBatch>, items: List<InterestSeed>, now: Long): List<InterestBatch> {
        if (items.isEmpty() || items.size > MAX_BATCH) return batches
        val accepted = linkedMapOf<String, InterestSeed>()
        for (seed in items) {
            val tags = selected(seed)
            if (tags.isEmpty()) continue
            val canonical = Sources.identity(seed.url)
            val id = OriginKeys.store(canonical ?: seed.id.trim())
            if (id.isBlank() || id.length > 1024 || id in accepted) continue
            val title = cleanText(seed, seed.title, 96)
            accepted[id] = seed.copy(
                id = id, title = title, source = seed.source.take(24),
                projectFamily = OriginKeys.projectFamily(canonical ?: seed.id),
                url = if (canonical == null) "" else OriginKeys.link(seed.url, id),
                summary = if (title.isBlank()) "" else cleanText(seed, seed.summary, 120),
                hints = emptyList(), tags = tags
            )
        }
        if (accepted.isEmpty() || batches.sumOf { it.items.size } + accepted.size > MAX_ITEMS) return batches
        // Keep shared works in both batches so removing either batch cannot orphan the other.
        fun signature(items: List<InterestSeed>) = items.associate { seed ->
            seed.id to seed.tags.map { it.lowercase() }.toSet()
        }
        val rows = accepted.values.toList()
        val key = signature(rows)
        if (batches.any { it.items.size == rows.size && signature(it.items) == key }) return batches
        var id = now.toString()
        var suffix = 0
        while (batches.any { it.id == id }) id = "$now-" + (++suffix)
        return listOf(InterestBatch(id, now, rows)) + batches
    }

    fun remove(batches: List<InterestBatch>, batchId: String): List<InterestBatch> =
        batches.filterNot { it.id == batchId }

    /** Strongest match only. Repeated works, overlapping labels and many imports cannot stack. */
    fun bonus(w: Work, terms: List<String>): Int {
        if (w.demo || terms.isEmpty()) return 0
        return relevance(w, terms)
    }

    internal fun relatedText(text: String, term: String): Boolean {
        val aliases = topics[term] ?: topics.values.firstOrNull { it.matches(term) }
        return aliases?.containsMatchIn(text) == true || containsWord(text, term)
    }

    internal fun relevance(w: Work, terms: List<String>): Int {
        var score = 0
        for (term in terms.take(MAX_TERMS)) {
            if (term.isBlank() || term.length > MAX_TAG_LENGTH) continue
            if (w.topic.equals(term, true)) return 8
            fun matches(value: String) = relatedText(value, term)
            if (matches(w.title) || matches(w.topic)) score = 6
            else if (score == 0 && matches(w.style)) score = 3
        }
        return score
    }

    /** No hints, user IDs, raw links or automatic profile context cross this boundary. */
    fun similarQuery(seed: InterestSeed): String {
        val approved = selected(seed)
        if (approved.isEmpty()) return ""
        val title = cleanText(seed, seed.title, 96)
        return buildString {
            append("找同主题或同用途的其他作品，排除原作。主题：").append(approved.joinToString("、"))
            if (title.isNotEmpty()) {
                append("。参考标题：").append(title)
                if (seed.source == "GitHub" && title.length <= 40) {
                    val short = cleanText(seed, seed.summary, 96)
                    if (short.isNotBlank() && short != title) append("。用途：").append(short)
                }
            }
        }
    }
}
