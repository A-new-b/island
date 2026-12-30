package app.island.plus

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Keep only an equality key for links that can carry arbitrary query or path data. */
internal object OriginKeys {
    fun store(id: String): String {
        if (id.length <= 256 && !id.startsWith("blog:") && !id.startsWith("wx:") &&
            !(id.startsWith("gh:") && id.count { it == '/' } > 1)) return id
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        return "local:origin:" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun link(url: String, id: String): String {
        if (id.startsWith("local:")) return ""
        val parsed = url.toHttpUrlOrNull() ?: return ""
        val result = parsed.newBuilder().query(null).fragment(null)
        when {
            id.startsWith("bili:") && parsed.encodedPath.startsWith("/video/") -> {
                val page = id.substringAfterLast(':')
                if (page != "1" && page.all(Char::isDigit)) result.addQueryParameter("p", page)
            }
            id.startsWith("yt:") && parsed.encodedPath.trimEnd('/') == "/watch" ->
                result.addQueryParameter("v", id.removePrefix("yt:"))
            id.startsWith("xhs:") && parsed.queryParameter("type") == "video" ->
                result.addQueryParameter("type", "video")
        }
        return result.build().toString().takeIf { Sources.identity(it) == id }.orEmpty()
    }

    fun title(raw: String) = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
        .filter { it.isLetterOrDigit() }.takeIf { it.length >= 5 }

    fun family(id: String): String = when {
        id.startsWith("gh:") -> id.split('/').take(2).joinToString("/")
        id.startsWith("bili:BV") || id.startsWith("bili:av") -> id.substringBeforeLast(':')
        else -> store(id)
    }

    fun projectFamily(id: String) = if (id.startsWith("gh:")) store(family(id) + "/@family") else ""

    fun exclude(candidates: List<Work>, seeds: List<InterestSeed>): List<Work> {
        if (seeds.isEmpty()) return candidates
        val ids = seeds.mapTo(hashSetOf()) { family(it.id) }
        val projects = seeds.mapNotNullTo(hashSetOf()) { it.projectFamily.takeIf(String::isNotBlank) }
        val names = seeds.mapNotNullTo(hashSetOf()) { title(it.title) }
        return candidates.filterNot {
            family(it.id) in ids || store(it.id) in ids || title(it.title) in names ||
                (projects.isNotEmpty() && projectFamily(it.id) in projects)
        }
    }
}
