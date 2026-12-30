package app.island.plus

import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.util.Base64

/** Parse pasted lines or ACTION_SEND text. No network, clipboard, account or storage access. */
object ShareIntake {
    private const val MAX_TEXT = 32_768
    private const val MAX_ITEMS = 100
    private const val MAX_LINE = 4_096

    // Consume the whole URL, including unsupported schemes. Never mine a BV code out of a URL.
    private val link = Regex(
        """(?i)(?:[a-z][a-z0-9+.-]{0,20}://|(?<![a-z0-9@._/-])(?:www\.)?(?:b23\.tv|xhslink\.com)/)[^\s<>"【】「」。，、！？；（）]*"""
    )
    private val bv = Regex("""(?<![a-zA-Z0-9_./@?=#-])BV[a-zA-Z0-9]{10}(?![a-zA-Z0-9_])""")
    private val b23 = Regex("""/[A-Za-z0-9_-]{1,64}/?""")
    private val xhs = Regex("""/(?:[ao]/)?[A-Za-z0-9_-]{1,80}/?""")
    private val mediaList = Regex("""/(?:list|medialist/detail)/ml([1-9][0-9]{0,19})/?""")
    private val spaceList = Regex("""/[1-9][0-9]{0,19}/favlist/?""")
    private val fid = Regex("""(?:^|&)fid=([1-9][0-9]{0,19})(?=&|$)""")
    private val archive = Regex("""/(?:archives?/)?(?:19|20)\d\d(?:/\d{1,2}){0,2}/?""")
    private val platformPath = Regex("""/(?:video/BV[a-zA-Z0-9]{10}|(?:explore|discovery/item)/[a-fA-F0-9]{24})/?""")
    private val nestedUrl = Regex("""(?i)(?:https?:)?//""")
    private val wrapped = Regex("""【([^【】\r\n]{1,320})】""")
    private val platformSuffix = Regex("""(?i)\s*[-—–_·|｜]?\s*(?:哔哩哔哩|bilibili|B站|小红书|微信公众号|YouTube|GitHub)\s*$""")
    private val placeholder = Regex("""(?i)(?:待补充.*|暂无标题|无标题|未知标题|untitled|av\d+)""")
    private val titleLabel = Regex("""^(?:标题|作品|兴趣|题材|方向|BV号)\s*[:：]\s*""")
    private val separator = Regex("""[、,，;；]""")
    private val untrustedPrefix = Regex("""(?i)(?:[=/@\\]|(?:javascript|data|intent|file|content|mailto):)$""")
    private val sensitive = Regex(
        """(?i)口令|提取码|密码|密钥|令牌|邀请码|账号|帐号|用户名|用户ID|手机号|微信号|小红书号|""" +
            """(?:uid|up主|作者|owner|user(?:name)?|author|发布者)[\s：:#_-]*(?:\d|[：:#])|(?:cookie|token|authorization|bearer|api[_ -]?key)\b"""
    )
    private val spam = Regex(
        """(?i)复制(?:本条|这条|链接|打开|口令)|打开(?:抖音|小红书|哔哩哔哩|APP)|分享(?:自|给|了|链接)|""" +
            """附言|备注|私信|转发给|发布了|快来看|长按|点击(?:链接|查看)|分享视频|打开看看|复制后|打开客户端|哔哩哔哩动画|""" +
            """我在(?:小红书|哔哩哔哩|B站)|来自(?:小红书|哔哩哔哩|B站)|(?:UP主|作者)\s*\S+|(?:UID|BV)\s*[0-9a-z_]+"""
    )
    private val unsafeText = Regex(
        """(?i)https?[:：]|www\.|[a-z0-9._-]+/[a-z0-9._-]+|(?:^|\s)[a-z0-9-]+\.[a-z]{2,}(?:/|\s|$)|""" +
            """(?:javascript|file|content|intent|data|mailto|ftp):|[?&=＠@¥￥¢#🔑\\<>]|""" +
            """\b(?:sk-|gh[pousr]_|github_pat_)[a-z0-9_-]+|[a-z0-9_~-]{20,}|\d{7,}|%[0-9a-f]{2}|""" +
            """[\p{Cc}\p{Cf}]"""
    )
    private val filler = setOf("分享", "转发", "视频", "作品", "笔记", "链接", "收藏夹", "默认收藏夹", "BV号", "点击查看", "更多精彩", "复制链接", "点此打开")
    private val asciiHandle = Regex("""[a-zA-Z0-9_.-]+""")

    fun parse(text: String): InputReport {
        val result = linkedMapOf<String, InterestSeed>()
        var skipped = 0
        var duplicates = 0
        var badLinks = 0
        var oversized = 0
        var overflow = 0
        val truncated = text.length > MAX_TEXT
        // An incomplete last line may cut a URL or a share code in half.
        val input = if (truncated) text.take(MAX_TEXT).let {
            it.substring(0, it.lastIndexOfAny(charArrayOf('\n', '\r')).coerceAtLeast(0))
        } else text

        fun accept(item: InterestSeed?) {
            if (item == null) {
                skipped++
                return
            }
            val previous = result[item.id]
            if (previous != null) {
                duplicates++
                if (previous.title.isBlank() && item.title.isNotBlank()) result[item.id] = item
            } else if (result.size >= MAX_ITEMS) {
                overflow++
                skipped++
            } else result[item.id] = item
        }

        // Some apps send the subject on a separate line. Pair it only with an immediately following bare link.
        var pending: InterestSeed? = null
        for (raw in input.lineSequence()) {
            val previous = pending
            pending = null
            val line = raw.trim()
            if (line.length > MAX_LINE) {
                previous?.let(::accept)
                oversized++
                skipped++
                continue
            }
            val urls = link.findAll(line).toList()
            val matches = urls.ifEmpty { bv.findAll(line).toList() }
            if (matches.isEmpty()) {
                previous?.let(::accept)
                if (line.isBlank()) continue
                val item = manual(line)
                if (item != null && item.hints.isEmpty() && (line.startsWith('【') || titleLabel.containsMatchIn(line))) pending = item
                else accept(item)
                continue
            }
            val paired = previous != null && matches.size == 1 && matches.first().range.first == 0
            if (!paired) previous?.let(::accept)
            var start = 0
            for (match in matches) {
                val prefix = line.substring(start, match.range.first)
                start = match.range.last + 1
                val title = previous?.title?.takeIf { paired } ?: title(prefix, shared = true)
                val rawLink = if (urls.isEmpty()) "https://www.bilibili.com/video/${match.value}/"
                    else match.value.trimEnd('.', ',', ';', '!', ')', ']', '}', '》', '”', '’', '\'')
                val item = if (untrustedPrefix.containsMatchIn(prefix)) null
                    else linked(rawLink, title)
                if (item == null) badLinks++
                accept(item)
            }
        }
        pending?.let(::accept)
        // A later explicit title always wins. Only the repository name is used as a fallback,
        // never the owner, an issue or file path, or a query parameter.
        val items = result.values.map { item ->
            if (item.title.isNotBlank() || !item.id.startsWith("gh:") || item.id.count { it == '/' } != 1) item
            else {
                val repo = item.id.substringAfter('/')
                val clean = InterestRules.cleanText(item, repo, 80)
                if (repo == clean && repo.length > 1) item.copy(title = clean) else item
            }
        }
        val missing = items.count { it.title.isBlank() }
        val note = buildList<String> {
            if (truncated) add("文本超过 32,768 字符，已略过超出部分和不完整的行。")
            if (oversized > 0) add("已跳过 ${oversized} 行超过 4,096 字符的内容。")
            if (overflow > 0) add("最多预览 100 条，其余请分批粘贴。")
            if (badLinks > 0) add("已跳过 ${badLinks} 条非作品或不支持的链接，请从作品页复制完整的安全链接。")
            if (skipped > badLinks + oversized + overflow) add("已跳过无法辨认的文字或分享附言。")
            if (items.any { it.id.startsWith("local:short:") }) add("短链未展开，仅可手动标注兴趣。")
            if (items.any { it.id.startsWith("local:folder:") }) add("收藏夹仅作一条线索，未读取夹内作品。")
            if (missing > 0) add("${missing} 条没有可靠标题，请补充兴趣或换原作链接。")
            if (items.isEmpty()) add("每行粘贴一个标题、作品链接、BV 号，或写「作者名 | 题材」。")
        }
        return InputReport(items, skipped, duplicates, note.joinToString(""))
    }

    private fun linked(raw: String, title: String): InterestSeed? {
        val url = if ("://" in raw) raw else "https://$raw"
        val uri = try { URI(url) } catch (_: URISyntaxException) { return null }
        val host = uri.host?.lowercase() ?: return null
        if (!uri.rawAuthority.equals(host, true) && !uri.rawAuthority.equals("$host:443", true)) return null
        if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return null
        val path = uri.rawPath ?: return null
        // An opaque link is only a local clue. No URL is saved or offered to Outbound.
        if (host == "b23.tv" || host == "www.b23.tv") {
            if (!b23.matches(path)) return null
            return InterestSeed(local("short", "b23:" + path.trim('/')), title, "B站")
        }
        if (host == "xhslink.com" || host == "www.xhslink.com") {
            if (!xhs.matches(path)) return null
            return InterestSeed(local("short", "xhs:" + path.trim('/')), title, "小红书")
        }
        if (!uri.scheme.equals("https", true)) return null
        val folder = when (host) {
            "space.bilibili.com" -> if (spaceList.matches(path)) {
                fid.find(uri.rawQuery.orEmpty())?.groupValues?.get(1) ?: path
            } else null
            "bilibili.com", "www.bilibili.com", "m.bilibili.com" -> mediaList.matchEntire(path)?.groupValues?.get(1)
            else -> null
        }
        if (folder != null) return InterestSeed(local("folder", folder), title, "B站")
        val id = Sources.identity(url) ?: return null
        val source = Sources.name(url)
        if (source == "博客" && (archive.matches(uri.path) || platformPath.matches(uri.path) ||
                nestedUrl.containsMatchIn(uri.query.orEmpty()))) return null
        return InterestSeed(id, title, source, url = url)
    }

    private fun manual(line: String): InterestSeed? {
        val split = line.indexOfAny(charArrayOf('|', '｜'))
        if (split >= 0) {
            val author = line.take(split).trim()
            val subject = line.drop(split + 1).trim()
            if (author.length !in 1..64 || subject.length !in 1..140 || sensitive.containsMatchIn(author) ||
                subject.any { it == '|' || it == '｜' } || "://" in author) return null
            val topic = title(subject, shared = false, explicit = true).ifEmpty { return null }
            val hints = topic.split(separator).map { it.trim() }.filter { it.isNotBlank() }.distinct().take(8)
            // Author distinguishes two explicit entries, but never appears in the material sent to a model.
            return InterestSeed(local("author", author.lowercase() + "|" + topic.lowercase()), topic, "手动", hints = hints)
        }
        val label = title(line, shared = false).ifEmpty { return null }
        return InterestSeed(local("text", label.lowercase()), label, "手动")
    }

    private fun title(raw: String, shared: Boolean, explicit: Boolean = false): String {
        if (raw.isBlank() || raw.length > 512 || sensitive.containsMatchIn(raw)) return ""
        val subject = raw.trim()
        val bracket = wrapped.find(subject)
        if (bracket != null && wrapped.find(subject, bracket.range.last + 1) != null) return ""
        val candidate = (bracket?.groupValues?.get(1) ?: subject).trim()
        val labelled = titleLabel.containsMatchIn(candidate)
        val stripped = candidate.replaceFirst(titleLabel, "").replace(platformSuffix, "")
            .trim(' ', '-', '—', '·', '：', ':', '，', ',', '。', '《', '》', '「', '」', '“', '”')
        if (stripped.length !in 2..140 || spam.containsMatchIn(stripped) || unsafeText.containsMatchIn(stripped) ||
            bv.containsMatchIn(stripped) || placeholder.matches(stripped) || stripped in filler || stripped.none { it.isLetter() }) return ""
        if (!explicit && !labelled && bracket == null) {
            if ((asciiHandle.matches(stripped) && (shared || !InterestRules.knownTopic(stripped))) ||
                '|' in stripped || '｜' in stripped ||
                (shared && (stripped.length > 80 || "分享" in stripped))) return ""
        }
        return SeedText.clean(stripped, 140).trim()
    }

    private fun local(type: String, text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return "local:$type:" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
