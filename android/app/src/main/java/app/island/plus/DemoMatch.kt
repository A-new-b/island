package app.island.plus

/**
 * Small, offline grammar for Island's editorial collection.
 * Parse once per request. A platform or topic never erases a more specific search term.
 */
class DemoMatch(text: String) {
    private val blank = text.isBlank()
    private val wanted = Terms()
    private val excluded = mutableListOf<Terms>()

    init {
        val normalized = biliSpace.replace(text.lowercase(), "b站")
        val input = postfix.replace(normalized) { "不看" + it.groupValues[1] }
        var target = wanted
        var start = 0
        for (cue in boundary.findAll(input)) {
            target.read(input.substring(start, cue.range.first))
            target = if (cue.value in negative) Terms().also { excluded.add(it) } else wanted
            start = cue.range.last + 1
        }
        target.read(input.substring(start))
        excluded.removeAll { it.empty }
    }

    /** Never train on the first mention of a negated, conflicting or ambiguous topic. */
    val positiveTopic: String?
        get() = wanted.topics.singleOrNull()?.takeUnless { topic -> excluded.any { topic in it.topics } }

    fun matches(work: Work): Boolean {
        if (blank) return true
        if (wanted.empty && excluded.isEmpty()) return false
        return wanted.matches(work) && excluded.none { it.matches(work) }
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
        val biliSpace = Regex("""b\s+站""")
        const val topics = "摄影|编程|生活|自然|手作|创作|(?<![a-z])ai(?![a-z])"
        val postfix = Regex("""($topics)\s*(?:先不看|不想看|不看|不感兴趣|没兴趣)(?=\s*(?:[，,。；;！？!?\n]|$))""")
        val label = Regex(
            (platforms.keys + formats.keys).joinToString("|") +
                "|$topics"
        )
        val negative = setOf(
            "先不看", "不太想看", "不想看", "不想要", "不要看", "不要", "不喜欢", "不看", "不含", "不包括",
            "不推荐", "别推荐", "别看", "别给我", "排除", "去掉", "避开", "跳过", "少看", "屏蔽"
        )
        val boundary = Regex(negative.joinToString("|") +
            """|只想看|只想要|只看|只要|想看|想要|喜欢|改看|换成|[，,。；;！？!?\n]""")
        val detail = Regex("手冲|咖啡|水温|实测|教程")
        val separators = Regex(
            """[\s、/＋+「」“”]+|或者|以及|还有|和|或|与|也|但|只|请|帮我|给我|我对|我|""" +
                """这次|今天|最近|推荐|找找|找点|找些|找|来点|来些|一些|几个|几条|一下|""" +
                """关于|有关|相关|上面的|上的|里的|的|看看|内容|作品|(?:在|从|上)(?=\s|$)"""
        )
    }
}
