package app.island.plus

/**
 * Parse the user's words once, before adding search instructions or previously seen titles.
 * Only matches() requires positive matches against the small editorial collection.
 */
class DemoMatch(text: String) {
    private val blank = text.isBlank()
    private val wanted = Terms()
    private val positive = mutableListOf<String>()
    private val bans = mutableListOf<Exclusion>()
    private val reduced = mutableListOf<Terms>()

    init {
        val normalized = biliSpace.replace(text.lowercase(), "b站")
        for (part in punctuation.split(normalized)) parse(part.trim())
    }

    private fun parse(part: String) {
        if (part.isEmpty()) return
        // “编程先不看” and “我对独立游戏不感兴趣” also work outside the demo vocabulary.
        val tail = postfix.find(part)
        if (tail != null && tail.range.first > 0) {
            val subject = part.substring(0, tail.range.first).trim()
            if (!boundary.containsMatchIn(subject)) {
                reject(subject.removePrefix("我对").removePrefix("对"), false)
                return
            }
        }
        var cue = ""
        var start = 0
        fun read(end: Int) {
            val fragment = part.substring(start, end).trim()
            if (fragment.isEmpty()) return
            if (cue in negative) {
                reject(fragment, cue == "少看")
            } else {
                positive.add(fragment)
                wanted.read(fragment)
            }
        }
        for (marker in boundary.findAll(part)) {
            read(marker.range.first)
            cue = marker.value
            start = marker.range.last + 1
        }
        read(part.length)
    }

    private fun reject(fragment: String, soft: Boolean) {
        for (item in alternatives.split(fragment)) {
            val term = item.trim().replace(prefix, "").replace(suffix, "").trim(' ', '「', '」', '“', '”')
            if (term.isBlank() || filler.matches(term)) continue
            if (soft) {
                val terms = Terms().apply { read(term) }
                if (!terms.empty) reduced.add(terms)
            } else bans.add(Exclusion(term))
        }
    }

    /** Never train on the first mention of a negated, conflicting or ambiguous topic. */
    val positiveTopic: String?
        get() = wanted.topics.singleOrNull()?.takeIf(::boosts)

    /** Live recommendation guard. Never infer an exclusion from a missing positive match. */
    fun excludes(work: Work): Boolean = bans.any { it.matches(work) }
    internal fun blockedRanges(avoid: String): (String, String) -> Boolean {
        val rules = bans + avoid.split('、', '，', ',', '\n', '；').map(String::trim)
            .filter(String::isNotBlank).map { Exclusion(it.lowercase()) }
        return { source, kind -> rules.any { it.blocksRange(source, kind) } }
    }
    fun avoidList(terms: List<String>): (Work) -> Boolean {
        val rules = terms.map { Exclusion(it.lowercase()) }
        return { work -> rules.any { it.matches(work) } }
    }

    /** Only explicit positive text earns the intent bonus, including previously unseen topics. */
    fun boosts(topic: String): Boolean {
        val term = topic.trim().lowercase()
        return term.isNotEmpty() && positive.any { mentions(it, term) } &&
            bans.none { it.blocksTopic(term) }
    }

    fun matches(work: Work): Boolean {
        if (blank) return true
        if (wanted.empty && bans.isEmpty() && reduced.isEmpty()) return false
        return wanted.matches(work) && !excludes(work) && reduced.none { it.matches(work) }
    }

    private class Exclusion(raw: String) {
        // A scoped exclusion like “B站摄影” must not also block photography on other sites.
        private val site = platforms.keys.firstOrNull {
            raw.startsWith(it) && !raw.getOrNull(it.length).asciiWord()
        }
        private val source = site?.let(platforms::get)
        private val term = if (site == null) raw else raw.drop(site.length).trim().removePrefix("上的").removePrefix("的").trim()

        fun blocksTopic(topic: String) = source == null && mentions(topic, term)

        fun blocksRange(platform: String, kind: String) =
            (source == null || source == platform) &&
                ((term.isEmpty() && source != null) || formats[term] == kind)

        fun matches(work: Work): Boolean {
            if (source != null && work.source != source) return false
            if (term.isEmpty()) return source != null
            if (formats[term] == work.kind) return true
            if (term in shoppingExclusions && shoppingGuide(work)) return true
            // Explanations often repeat the user's ban. Never use a generated reason as evidence.
            return mentions(work.topic, term) || mentions(work.style, term) || mentions(work.title, term)
        }
    }

    private class Terms {
        val topics = mutableSetOf<String>()
        private val sources = mutableSetOf<String>()
        private val kinds = mutableSetOf<String>()
        private val details = mutableListOf<String>()
        val empty get() = topics.isEmpty() && sources.isEmpty() && kinds.isEmpty() && details.isEmpty()

        fun read(fragment: String) {
            val rest = label.replace(fragment) { hit ->
                val term = hit.value
                when (term) {
                    in platforms -> sources.add(platforms.getValue(term))
                    in formats -> kinds.add(formats.getValue(term))
                    else -> topics.add(if (term == "ai") "AI" else term)
                }
                " "
            }
            // E.g. 手冲咖啡 can span the title “一个人的手冲：用 V60 冲好一杯咖啡”.
            val words = detail.replace(rest) { " ${it.value} " }
            details += separators.split(words).filter { it.isNotBlank() }
        }

        fun matches(work: Work): Boolean {
            if (sources.isNotEmpty() && work.source !in sources) return false
            if (topics.isNotEmpty() && work.topic !in topics) return false
            if (kinds.isNotEmpty() && work.kind !in kinds) return false
            return details.all { word ->
                work.title.contains(word, true) || work.style.contains(word, true) ||
                    work.reason.contains(word, true) || work.topic.contains(word, true) ||
                    (word == "实测" && work.style.contains("实验"))
            }
        }
    }

    private companion object {
        val platforms = mapOf(
            "b站" to "B站", "哔哩哔哩" to "B站", "bilibili" to "B站",
            "youtube" to "YouTube", "github" to "GitHub", "小红书" to "小红书",
            "微信公众号" to "微信公众号", "公众号" to "微信公众号", "博客" to "博客"
        )
        val formats = mapOf("视频" to "视频", "图文" to "图文", "文章" to "图文", "项目" to "项目")
        val shoppingExclusions = setOf("器材导购", "相机导购", "镜头导购", "摄影器材导购", "器材推荐", "器材选购")
        val equipment = listOf("相机", "镜头", "机身", "单反", "微单", "器材")
        val buying = listOf("导购", "选购", "购机", "购买建议", "值得买", "怎么挑选", "避坑清单", "入手指南",
            "器材推荐", "相机推荐", "镜头推荐")
        val choosing = Regex("""(?:相机|镜头|机身|单反|微单|器材)(?:到底|该|应该|要)?怎么选(?:[？?！!，,。 ]|$)""")
        val noPurchase = Regex("""(?:不含|没有|不带|无|不做|拒绝|避免|不要)(?:任何|商业|纯)?(?:相机|镜头|摄影器材|器材)?(?:导购|选购|推荐)""")
        fun shoppingGuide(work: Work): Boolean {
            val fields = listOf(work.topic, work.style, work.title).map { noPurchase.replace(it, " ") }
            return fields.any { f -> equipment.any { mentions(f, it) } } &&
                fields.any { f -> buying.any { mentions(f, it) } ||
                    choosing.findAll(f).any { mentions(f, it.value) } }
        }
        val biliSpace = Regex("""b\s+站""")
        const val topics = "摄影|编程|生活|自然|手作|创作|(?<![a-z])ai(?![a-z])"
        val punctuation = Regex("""[，,。；;！？!?\n]""")
        val postfix = Regex("""(?:暂时|今天|这次|先)?(?:不想看|不看|不感兴趣|没兴趣|不要|别推荐)了?$""")
        val label = Regex(
            (platforms.keys + formats.keys).joinToString("|") +
                "|$topics"
        )
        val negative = setOf(
            "先不看", "不太想看", "不想再看", "不想看", "不想要", "不希望看到", "不要看", "不要", "不喜欢", "不看", "不含", "不包括",
            "不推荐", "别推荐", "别看", "别给我推荐", "别给我推", "别给我", "别推", "请勿推荐", "排除", "去掉", "避开", "跳过", "少看", "屏蔽"
        )
        val boundary = Regex("""(?<!不是)(?<!并非)(?<!不)(?:${negative.joinToString("|")})|只想看|只想要|只看|只要|想看|想要|喜欢|改看|换成""")
        val alternatives = Regex("""、|或者|以及|(?<=\S\S)\s*[和或与]\s*(?=\S\S)""")
        val prefix = Regex("""^(?:再)?(?:给我(?:推荐|推送|推)?|推荐|推送|看到|有关|关于)?\s*""")
        val suffix = Regex("""(?:相关的?|类的?|的)?(?:内容|作品|话题)(?:了)?$|相关$|了$""")
        val filler = Regex("""我|今天|这次|先|只|暂时|现在|也|但|都|再|的""")
        val disclaimer = Regex("""(?:非|不是|不含|没有|无|无需|不用|拒绝|避开|不做|不带|不看|禁止|杜绝|不)(?:任何|商业|纯)?\s*$""")

        fun Char?.asciiWord() = this != null && (this in 'a'..'z' || this in '0'..'9')

        fun mentions(field: String, term: String): Boolean {
            if (term.isEmpty()) return false
            val value = field.lowercase()
            var pos = value.indexOf(term)
            while (pos >= 0) {
                val left = term.first().asciiWord() && value.getOrNull(pos - 1).asciiWord()
                val right = term.last().asciiWord() && value.getOrNull(pos + term.length).asciiWord()
                if (!left && !right && !disclaimer.containsMatchIn(value.substring(maxOf(0, pos - 12), pos))) return true
                pos = value.indexOf(term, pos + 1)
            }
            return false
        }
        val detail = Regex("手冲|咖啡|水温|实测|教程")
        val separators = Regex(
            """[\s、/＋+「」“”]+|或者|以及|还有|和|或|与|也|但|只|请|帮我|给我|我对|我|""" +
                """这次|今天|最近|暂时|先|推荐|找找|找点|找些|找|来点|来些|一些|几个|几条|一下|""" +
                """关于|有关|相关|上面的|上的|里的|的|看看|内容|作品|(?:在|从|上)(?=\s|$)"""
        )
    }
}
