package app.island.plus

/** Only block intersections that cannot contain a work under the app's own rules. */
internal object SearchLimits {
    private val kinds = mapOf(
        "GitHub" to setOf("项目"), "B站" to setOf("视频", "图文"),
        "小红书" to setOf("视频", "图文"), "YouTube" to setOf("视频"),
        "博客" to setOf("图文"), "微信公众号" to setOf("图文")
    )

    fun conflict(source: String, format: String, text: String, requested: String? = RequestedSource.read(text),
                 avoid: String = ""): String? {
        if (RequestedSource.conflicts(source, requested)) return "已筛选 $source，这次要求 $requested"
        val site = requested ?: source
        val exclusions = DemoMatch(text)
        val blocked = exclusions.blockedRanges(avoid)
        val possible = kinds.filterKeys { site == "全部" || it == site }
        if (format != "全部" && possible.values.none { format in it }) return "$site 没有「$format」类型的作品"
        val permitted = possible.filter { (platform, formats) ->
            formats.any { (format == "全部" || format == it) && !blocked(platform, it) }
        }
        if (permitted.isNotEmpty()) return null
        val range = listOf(site, format).filterNot { it == "全部" }.joinToString(" · ").ifBlank { "全部来源" }
        return "「$range」已被这次要求或偏好排除"
    }

    /** The draft and submit handler read the same acknowledged history, with the same return filters. */
    fun draft(profile: Profile, text: String, ignoreOnce: Boolean): String? {
        val p = profile.resumeList()
        val previous = Dialogue.history(p, text, true)
        val effective = Dialogue.refined(text, previous)
        return conflict(if (ignoreOnce) "全部" else p.source, if (ignoreOnce) "全部" else p.format,
            effective, RequestedSource.forTurn(p.messages, text), p.avoid)
    }
}
