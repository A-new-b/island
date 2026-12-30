package app.island.plus

import java.net.URI
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A work ID is only for comparison. Always open the original Work.url, including its access parameters. */
object Sources {
    private val biliHosts = setOf("www.bilibili.com", "bilibili.com", "m.bilibili.com")
    private val youtubeHosts = setOf("www.youtube.com", "youtube.com", "m.youtube.com", "music.youtube.com")
    private val noteHosts = setOf("www.xiaohongshu.com", "xiaohongshu.com", "m.xiaohongshu.com")
    private val githubHosts = setOf("github.com", "www.github.com")
    private val platformRoots = setOf("bilibili.com", "b23.tv", "youtube.com", "youtu.be", "youtube-nocookie.com",
        "xiaohongshu.com", "xhslink.com", "github.com", "weixin.qq.com", "wechat.com")
    private val invalidDomains = setOf("local", "localhost", "internal", "lan", "home", "invalid", "onion",
        "google.com", "baidu.com", "bing.com", "sogou.com", "duckduckgo.com", "bit.ly", "t.co",
        "tinyurl.com", "goo.gl", "douyin.com", "weibo.com", "zhihu.com", "twitter.com", "x.com")
    private val unsafeEscape = Regex("%(?:0[0-9a-f]|1[0-9a-f]|7f|5c)", RegexOption.IGNORE_CASE)
    private val videoCode = Regex("BV[0-9A-Za-z]{10}|av[1-9][0-9]*")
    private val youtubeCode = Regex("[0-9A-Za-z_-]{11}")
    private val noteCode = Regex("[0-9a-fA-F]{24}")
    private val wechatCode = Regex("[a-zA-Z0-9_-]{8,64}")
    private val positive = Regex("[1-9][0-9]{0,19}")
    private val repoOwner = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")
    private val repoName = Regex("[A-Za-z0-9_.-]{1,100}")
    private val githubPages = setOf("about", "account", "apps", "collections", "contact", "customer-stories",
        "dashboard", "events", "explore", "features", "git-guides", "issues", "join", "login", "marketplace",
        "new", "notifications", "orgs", "organizations", "pricing", "pulls", "readme", "search", "security",
        "settings", "site", "sponsors", "stars", "topics", "trending", "users")
    private val indexPages = setOf("index", "home", "default", "archives", "archive", "posts", "post", "blog",
        "blogs", "news", "notes", "articles", "article", "feed", "rss", "atom", "about", "contact", "links")
    private val excludedPages = setOf("search", "results", "tags", "tag", "category", "categories", "topics",
        "author", "authors", "login", "signup", "signin", "register", "redirect", "out", "jump", "go",
        "link", "logout", "oauth", "auth", "profile", "users", "page", "feed", "wp-admin", "wp-login")
    private val resource = Regex("""\.(?:jpe?g|gif|png|webp|svg|mp4|apk|exe|zip|jar|dmg|js|css|json|xml|rss|atom)$""")
    private val tracking = setOf("fbclid", "gclid", "spm", "spm_id_from", "share_source", "share_medium")
    private val queryPages = setOf("s", "search", "q", "redirect", "redirect_uri", "url", "target")

    fun name(url: String): String = source(url.toHttpUrlOrNull()?.host)

    private fun source(host: String?): String = when (host) {
        in biliHosts, "t.bilibili.com" -> "B站"
        in noteHosts -> "小红书"
        "mp.weixin.qq.com" -> "微信公众号"
        in youtubeHosts, "youtu.be", "www.youtube-nocookie.com" -> "YouTube"
        in githubHosts -> "GitHub"
        else -> "博客"
    }

    internal data class Address(val id: String, val source: String, val kind: String)

    /** A decoded Work used to parse the same URL three times on every cold start. */
    internal fun describe(url: String): Address {
        val parsed = safeUrl(url) ?: return Address(url, name(url), kind(url))
        return Address(identity(parsed) ?: url, source(parsed.host), kind(parsed))
    }

    fun kind(url: String): String = url.toHttpUrlOrNull()?.let(::kind) ?: "图文"

    private fun kind(parsed: HttpUrl): String {
        return when (source(parsed.host)) {
            "YouTube" -> "视频"
            "GitHub" -> "项目"
            "小红书" -> if (parsed.queryParameter("type") == "video") "视频" else "图文"
            "B站" -> if (parsed.pathSegments.firstOrNull() in setOf("video", "bangumi")) "视频" else "图文"
            else -> "图文"
        }
    }

    private fun safeUrl(raw: String): HttpUrl? {
        if (raw.length !in 10..4096 || raw.any { it.isWhitespace() || it.isISOControl() } ||
            unsafeEscape.containsMatchIn(raw)) return null
        val uri = try { URI(raw) } catch (_: java.net.URISyntaxException) { return null }
        val host = uri.host?.lowercase() ?: return null
        if (!"https".equals(uri.scheme, ignoreCase = true) || uri.rawUserInfo != null ||
            (!uri.rawAuthority.equals(host, true) && !uri.rawAuthority.equals("$host:443", true))) return null
        if ('.' !in host || host.endsWith('.') || host.substringAfterLast('.').none { it in 'a'..'z' } ||
            invalidDomains.any { host == it || host.endsWith(".$it") }) return null
        // Check before HttpUrl normalises dot segments. Avoid disagreeing with the external app's router.
        val path = uri.rawPath ?: return null
        if ("//" in path || path.contains("%2f", true) ||
            uri.path.split('/').any { it == "." || it == ".." }) return null
        return raw.toHttpUrlOrNull()?.takeIf { it.host == host && it.port == 443 }
    }

    fun identity(url: String): String? = safeUrl(url)?.let(::identity)

    /** A structured search hit for a file or issue also identifies its GitHub repository. */
    internal fun projectOf(url: String): String? {
        val u = safeUrl(url)?.takeIf { it.host in githubHosts } ?: return null
        val p = u.pathSegments.dropLastWhile { it.isEmpty() }
        if (p.size < 3 || p[2] !in projectSections || github(p.take(2)) == null) return null
        return "https://github.com/${p[0]}/${p[1]}"
    }

    private val projectSections = setOf("blob", "tree", "wiki", "issues", "pull", "discussions", "releases",
        "commit", "commits", "actions", "tags", "branches", "raw")

    private fun identity(u: HttpUrl): String? {
        val p = u.pathSegments.dropLastWhile { it.isEmpty() }
        return when (val host = u.host) {
            in biliHosts -> bilibili(u, p)
            "t.bilibili.com" -> p.singleOrNull()?.takeIf(positive::matches)?.let { "bili:opus:$it" }
            in noteHosts -> {
                val note = when {
                    p.size == 2 && p[0] == "explore" -> p[1]
                    p.size == 3 && p[0] == "discovery" && p[1] == "item" -> p[2]
                    p.size == 4 && p[0] == "user" && p[1] == "profile" && noteCode.matches(p[2]) -> p[3]
                    else -> return null
                }
                note.takeIf(noteCode::matches)?.let { "xhs:${it.lowercase()}" }
            }
            "mp.weixin.qq.com" -> wechat(u, p)
            in youtubeHosts, "youtu.be", "www.youtube-nocookie.com" -> {
                val video = when {
                    host == "youtu.be" -> p.singleOrNull()
                    p == listOf("watch") -> u.singleQuery("v")
                    p.size == 2 && p[0] in setOf("shorts", "live", "embed") -> p[1]
                    else -> null
                }
                video?.takeIf(youtubeCode::matches)?.let { "yt:$it" }
            }
            in githubHosts -> github(p)
            else -> {
                // Never reinterpret a known platform's index, shortener or lookalike as a blog.
                if (platformRoots.any { host == it || host.endsWith(".$it") || "$it." in host }) null
                else blog(u, p)
            }
        }
    }

    private fun HttpUrl.singleQuery(key: String) = queryParameterValues(key).singleOrNull()

    private fun bilibili(u: HttpUrl, p: List<String>): String? {
        if (p.size == 3 && p[0] == "bangumi" && p[1] == "play" &&
            p[2].startsWith("ep") && positive.matches(p[2].drop(2))) return "bili:${p[2]}"
        if (p.size != 2) return null
        val code = p[1]
        return when {
            p[0] == "video" && videoCode.matches(code) -> {
                val part = if ("p" in u.queryParameterNames) u.singleQuery("p") ?: return null else "1"
                if (!positive.matches(part)) return null
                "bili:$code:$part"
            }
            p[0] == "opus" && positive.matches(code) -> "bili:opus:$code"
            p[0] == "read" && code.startsWith("cv") && positive.matches(code.drop(2)) -> "bili:$code"
            else -> null
        }
    }

    private fun wechat(u: HttpUrl, p: List<String>): String? {
        if (p.size == 2 && p[0] == "s" && wechatCode.matches(p[1])) return "wx:${p[1]}"
        if (p != listOf("s")) return null
        val account = u.singleQuery("__biz")?.takeIf { it.isNotBlank() && ':' !in it } ?: return null
        val message = u.singleQuery("mid")?.takeIf(positive::matches) ?: return null
        val index = u.singleQuery("idx")?.takeIf(positive::matches) ?: return null
        return "wx:$account:$message:$index"
    }

    private fun github(p: List<String>): String? {
        if (p.size < 2) return null
        val owner = p[0].lowercase()
        val repo = p[1].lowercase().removeSuffix(".git")
        if (owner in githubPages || !repoOwner.matches(owner) || !repoName.matches(repo) ||
            owner.endsWith('-') || repo.all { it == '.' }) return null
        val key = "gh:$owner/$repo"
        return when {
            p.size == 2 -> key
            p.size == 4 && p[2] in setOf("discussions", "issues", "pull") && positive.matches(p[3]) ->
                "$key/${p[2]}/${p[3]}"
            p.size >= 5 && p[2] == "releases" && p[3] == "tag" ||
                p.size >= 5 && p[2] == "blob" || p.size >= 4 && p[2] == "wiki" ->
                "$key/${p.drop(2).joinToString("/")}"
            else -> null
        }
    }

    private fun blog(u: HttpUrl, p: List<String>): String? {
        val path = p.map { it.lowercase().substringBeforeLast('.') }
        if (path.any { it in excludedPages } || u.queryParameterNames.any { it.lowercase() in queryPages }) return null
        val last = path.lastOrNull()
        val postId = u.singleQuery("p") ?: if (last == "article" || last == "post") u.singleQuery("id") else null
        if (postId == null && path.size in 1..3 && path.first().matches(Regex("(?:19|20)[0-9]{2}")) &&
            path.drop(1).all { it.matches(Regex("[0-9]{1,2}")) }) return null
        if (last == null || last in indexPages || last.isBlank()) {
            if (postId == null || !positive.matches(postId)) return null
        }
        if (resource.containsMatchIn(p.lastOrNull().orEmpty().lowercase())) return null
        val query = u.encodedQuery?.split('&')?.filterNot {
            val key = it.substringBefore('=').lowercase()
            key.startsWith("utm_") || key in tracking
        }?.sorted()?.joinToString("&").orEmpty()
        return "blog:${u.host.removePrefix("www.")}${u.encodedPath.trimEnd('/')}" +
            if (query.isEmpty()) "" else "?$query"
    }
}
