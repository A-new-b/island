package app.island.plus

import java.text.Normalizer

/** Cleans a single candidate field on the device. It never follows a link or selects an interest. */
object SeedText {
    private const val MAX_INPUT = 4096
    private const val MAX_OUTPUT = 1024
    private val invisible = Regex("""[\p{Cf}\p{Cc}]""")
    private val spaces = Regex("""[\s\p{Z}]+""")
    private val lineBreaks = charArrayOf('\r', '\n', '\u0085', '\u2028', '\u2029')
    private val path = Regex("""(?i)(?<![a-z0-9_.-])[a-z0-9_.-]{1,100}(?:/[a-z0-9_.-]{1,100})+(?![a-z0-9_.-])""")
    private val account = Regex("""(?i)[a-z0-9_.+-]{0,128}@[^\s,;，。；、]+""")
    private val dotted = Regex("""(?i)[a-z0-9_-]{1,64}\.[a-z]{2,63}""")
    private val technology = setOf("node.js", "vue.js", "next.js", "react.js", "nuxt.js", "asp.net")
    private val trailing = Regex(
        """(?i)[<>\\]|://|//|(?:https?|mailto|file|content|data|intent|javascript|ftp|tel)\s*:|""" +
            """(?:www\.|[a-z0-9+._-]{0,64}%[0-9a-f]{2}|[?&]|(?<![cf])#|(?<=[a-z0-9][cf])#)|[a-z0-9_.-]{0,64}\s*=|""" +
            """附言|附注|备注|私信|留言|转发给|分享(?:给|自|了|链接)|快来看|复制(?:这条|本条|链接|后|打开)|""" +
            """提取码|邀请码|口令|密码|密钥|(?:访问)?令牌|账号|帐号|用户名|手机号|微信号|小红书号|用户\s*ID|""" +
            """(?:作者|发布者|UP主)\s*[:# ]|(?<![a-z0-9])(?:user(?:name)?|owner|author|account|notes?)\s*[:#]|""" +
            """(?<![a-z0-9])(?:api[_ -]?key|authorization|bearer|cookie|(?:xsec_|access_)?token|password|secret|uid)(?![a-z])|""" +
            """(?<![a-z0-9])(?:sk-|gh[pousr]_|github_pat_)[a-z0-9_-]+|(?:BV[a-z0-9]{10}|(?<![a-z0-9])av\d+)|""" +
            """(?<![a-z0-9])(?:bili|gh|yt|xhs|wx|blog|local):|""" +
            """\d{7,}|1\d{2}[- ]\d{4}[- ]\d{4}|[a-z0-9_]{24,}"""
    )

    fun clean(value: String, limit: Int = 140): String {
        if (limit <= 0 || value.length > MAX_INPUT) return ""
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).trim()
        val breakAt = normalized.indexOfAny(lineBreaks)
        val line = if (breakAt < 0) normalized else normalized.take(breakAt)
        val text = line.replace('\t', ' ').replace(invisible, "")
        if (text.isBlank() || '|' in text) return ""
        // Inspect complete fields before applying the output limit. A cut URL or key may look like a title.
        val end = trailing.find(text)?.range?.first ?: text.length
        val head = text.take(end).replace(account, " ")
        val domain = dotted.findAll(head).firstOrNull { match ->
            val next = head.getOrNull(match.range.last + 1)
            match.value.lowercase() !in technology || next == '/' || next == '.'
        }
        val clean = head.take(domain?.range?.first ?: head.length)
            .replace(path, " ").replace(spaces, " ").trim().trimEnd(',', ';', ':', '、', '，', '；').trim()
        // An unrecognised path/handle fragment must not be reinterpreted as a useful word.
        if ('/' in clean || '@' in clean || clean.none { it.isLetterOrDigit() }) return ""
        val cut = clean.take(limit.coerceAtMost(MAX_OUTPUT)).trimEnd()
        return if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1).trimEnd() else cut
    }
}
