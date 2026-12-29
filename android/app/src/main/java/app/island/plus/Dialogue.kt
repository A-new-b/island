package app.island.plus

/**
 * The transcript is for the reader. Only complete, acknowledged turns are eligible
 * for the next related request. Old snapshots have no acknowledgement and stay local.
 */
internal object Dialogue {
    private const val CHAT = "chat"
    private const val SEARCH = "search"
    private val followUp = Regex("^(?:再|接着|继续|换一批|还有|只要|只看|刚才|刚刚|上面|这些|那就|这个|其中|同样|类似|能不能再|不要|避开|排除|改成|限定|补充)")
    private val reset = Regex("^(?:换个话题|换个新话题|新问题|新话题|从头开始|重新开始|另一个问题|下一题)")

    // A saved recommendation preference isn't automatically part of an unrelated conversation.
    fun background(p: Profile, text: String): String {
        val current = text.trim()
        if (reset.containsMatchIn(current) ||
            !listOf("按我的偏好", "按照我的偏好", "参考我的偏好", "根据我的偏好").any(current::startsWith)) return ""
        return p.memories.takeLast(4).joinToString().take(500)
    }

    fun begin(p: Profile, text: String): Profile =
        p.copy(messages = (p.messages + Line(text, mine = true, local = true)).takeLast(60))

    fun end(p: Profile, question: String, reply: String, gull: Boolean, search: Boolean, accepted: Boolean): Profile {
        val lines = p.messages
        val last = lines.lastOrNull()
        if (last == null || !last.mine || !last.local || last.text != question) return p
        val purpose = if (!accepted) "" else if (search) SEARCH else CHAT
        val asked = last.copy(local = !accepted, scope = purpose)
        val answered = Line(reply, mine = false, gull = gull, local = !accepted, scope = purpose)
        return p.copy(messages = (lines.dropLast(1) + asked + answered).takeLast(60))
    }

    fun refined(current: String, previous: List<String>): String {
        if (previous.isEmpty()) return current
        val remaining = 600 - current.length - 1
        if (remaining <= 0) return current
        val earlier = previous.joinToString("，").take(remaining)
        return "$earlier，$current"
    }

    fun history(p: Profile, text: String, search: Boolean): List<String> = history(p.messages, text, search)

    fun history(messages: List<Line>, text: String, search: Boolean): List<String> {
        val current = text.trim()
        if (current.isEmpty() || reset.containsMatchIn(current)) return emptyList()
        if (search && !followUp.containsMatchIn(current)) return emptyList()
        val purpose = if (search) SEARCH else CHAT
        val results = mutableListOf<String>()
        var i = messages.lastIndex
        while (i > 0 && results.size < 4) {
            val answer = messages[i]
            val question = messages[i - 1]
            if (answer.local || question.local || answer.mine || !question.mine ||
                answer.scope != purpose || question.scope != purpose) break
            if (!search) results.add(answer.text)
            results.add(question.text)
            if (search && !followUp.containsMatchIn(question.text.trim())) break
            if (reset.containsMatchIn(question.text.trim())) break
            i -= 2
        }
        val chronological = results.reversed()
        if (!search) return chronological
        return chronological.mapIndexed { index, older ->
            RequestedSource.forContext(older, chronological.drop(index + 1) + current)
        }.filter(String::isNotBlank)
    }
}
