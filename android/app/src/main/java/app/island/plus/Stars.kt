package app.island.plus

import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

data class StarsPage(val items: List<InterestSeed>, val hasMore: Boolean)

private val GITHUB_API = "https://api.github.com/".toHttpUrl()

/** A page is read only on an explicit user action. No login, profile lookup or repository fan-out. */
object Stars {
    private val client = StarsClient(GITHUB_API)
    suspend fun read(username: String, page: Int): StarsPage = client.read(username, page)
}

internal class StarsClient(private val origin: HttpUrl, timeoutMillis: Long = 20_000) {
    init {
        // Dependency injection is limited to loopback fixtures, never a user-supplied host.
        require(origin == GITHUB_API ||
            (origin.host in setOf("localhost", "127.0.0.1", "::1") &&
                origin.username.isEmpty() && origin.password.isEmpty() &&
                origin.encodedPath == "/" && origin.query == null && origin.fragment == null))
    }

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        // OkHttp can otherwise repeat GET on a 503 with Retry-After: 0.
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.code == 503) response.newBuilder().removeHeader("Retry-After").build()
            else response
        }.build()

    suspend fun read(username: String, page: Int): StarsPage {
        val user = username.trim()
        if (!LOGIN.matches(user) || user.startsWith("sk-", true) && user.length > 14)
            throw Notice("只输入 GitHub 用户名，不要填写 Key、@ 或链接。")
        if (page < 1 || page == Int.MAX_VALUE) throw Notice("请从第一页开始读取。")
        val url = origin.newBuilder().addPathSegment("users").addPathSegment(user)
            .addPathSegment("starred").addQueryParameter("sort", "created")
            .addQueryParameter("direction", "desc").addQueryParameter("per_page", "100")
            .addQueryParameter("page", page.toString()).build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "Island-Android")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2026-03-10")
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(networkError(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result: Result<StarsPage> = try {
                        val value = response.use { decode(it, user, page) }
                        Result.success(value)
                    } catch (e: Exception) {
                        Result.failure(when (e) {
                            is Notice -> e
                            is IOException -> networkError(e)
                            else -> Notice("无法解析 GitHub 返回的列表，可以改为粘贴仓库链接。")
                        })
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    private fun decode(response: Response, user: String, page: Int): StarsPage {
        when (response.code) {
            200 -> Unit
            404 -> throw Notice("找不到该 GitHub 账号，请核对用户名。")
            403, 429 -> {
                if (response.code == 429 || response.header("X-RateLimit-Remaining") == "0" ||
                    response.header("Retry-After") != null ||
                    response.peekBody(2048).string().contains("rate limit", true)) {
                    throw rateLimit(response)
                }
                throw Notice("GitHub 不允许公开读取此列表，可以改为粘贴仓库链接。")
            }
            else -> throw Notice("GitHub 暂时无法读取（HTTP " + response.code + "），请稍后再试。")
        }
        val source = response.body?.source() ?: throw Notice("GitHub 没有返回列表。")
        if (source.request(MAX_BYTES + 1)) throw Notice("GitHub 返回的数据过大，请改为粘贴仓库链接。")
        val json = JSONTokener(source.readUtf8())
        val rows = json.nextValue() as? JSONArray ?: throw Notice("GitHub 返回的列表格式不正确。")
        if (json.nextClean() != '\u0000') throw Notice("GitHub 返回的列表不完整。")
        if (rows.length() == 0) {
            if (page == 1) throw Notice("没有可见的公开 Star，个人资料也可能已设为私密。可以粘贴仓库链接。")
            return StarsPage(emptyList(), false)
        }
        val ids = mutableSetOf<Long>()
        val works = mutableSetOf<String>()
        val items = buildList {
            for (n in 0 until minOf(rows.length(), 100)) {
                val row = rows.optJSONObject(n) ?: continue
                val id = row.opt("id")?.toString()?.toLongOrNull() ?: continue
                if (id <= 0 || id in ids) continue
                val seed = seed(row, user) ?: continue
                if (!works.add(seed.id)) continue
                ids.add(id)
                add(seed)
            }
        }
        val more = hasNext(response, user, page + 1)
        if (items.isEmpty() && !more) throw Notice("本页没有可导入的公开仓库，可以改为粘贴仓库链接。")
        return StarsPage(items, more)
    }

    // The Link header is a hint only. More always rebuilds a fresh URL at the fixed origin.
    private fun hasNext(response: Response, user: String, next: Int): Boolean =
        response.headers("Link").any { header ->
            NEXT.findAll(header).any { match ->
                val link = match.groupValues[1].toHttpUrlOrNull()
                link != null && link.isHttps && link.host == GITHUB_API.host && link.port == 443 &&
                    link.username.isEmpty() && link.password.isEmpty() &&
                    (link.encodedPath.equals("/users/$user/starred", true) ||
                        USER_ID_PATH.matches(link.encodedPath)) &&
                    link.queryParameterValues("page").singleOrNull() == next.toString()
            }
        }

    private fun seed(repo: JSONObject, user: String): InterestSeed? {
        if (repo.opt("private") != false || (repo.has("visibility") && repo.opt("visibility") != "public")) return null
        val fullName = repo.opt("full_name") as? String ?: return null
        val owner = fullName.substringBefore('/')
        val name = fullName.substringAfter('/', "")
        if (!LOGIN.matches(owner) || !REPO.matches(name)) return null
        val url = repo.opt("html_url") as? String ?: return null
        if (!url.equals("https://github.com/$fullName", ignoreCase = true)) return null
        val id = Sources.identity(url) ?: return null
        // Strip URLs before removing names so a private query string never becomes a free-standing suffix.
        val accounts = Regex("(?i)(?<![a-z0-9])(?:$owner|$user)(?![a-z0-9])")
        val title = SeedText.clean(name, 100).replace(accounts, " ").trim(' ', '-', '_', '.')
            .ifBlank { "GitHub 项目" }
        val desc = (repo.opt("description") as? String).orEmpty().take(1024)
        val summary = SeedText.clean(desc, 1024).replace(fullName, " ", ignoreCase = true)
            .replace(accounts, " ").trim().take(140)
        val topics = repo.optJSONArray("topics")
        val hints = buildList {
            (repo.opt("language") as? String)?.takeIf { LANGUAGE.matches(it) }?.let { add(it) }
            if (topics != null) for (i in 0 until minOf(topics.length(), 20)) {
                val topic = topics.opt(i) as? String ?: continue
                if (TOPIC.matches(topic)) add(topic)
            }
        }.filterNot { accounts.containsMatchIn(it) }
            .map { SeedText.clean(it, 50) }.filter(String::isNotBlank).distinctBy { it.lowercase() }
        return InterestSeed(id, title, "GitHub", url, summary, hints)
    }

    private fun rateLimit(response: Response): Notice {
        val seconds = response.header("Retry-After")?.toLongOrNull()?.takeIf { it in 1..86400L }
            ?: response.header("X-RateLimit-Reset")?.toLongOrNull()
                ?.minus(System.currentTimeMillis() / 1000)?.takeIf { it in 1..86400L }
        val wait = if (seconds == null) "请稍后再试" else "请约 " + ((seconds + 59) / 60) + " 分钟后再试"
        return Notice("GitHub 公开请求已限流，$wait。也可以粘贴仓库链接。")
    }

    private fun networkError(e: IOException) = Notice(
        if (e is InterruptedIOException) "读取 GitHub 超时，请稍后再试。" else "无法连接 GitHub，请检查网络或改用粘贴。"
    )

    private class Notice(message: String) : IOException(message)

    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
        val LOGIN = Regex("[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}")
        val REPO = Regex("[A-Za-z0-9_.-]{1,100}")
        val TOPIC = Regex("[a-z0-9][a-z0-9-]{0,49}")
        val LANGUAGE = Regex("[A-Za-z0-9][A-Za-z0-9 .+#-]{0,49}")
        val NEXT = Regex("""<([^>]+)>\s*;\s*rel\s*=\s*"?next"?(?=\s*[,;]|$)""", RegexOption.IGNORE_CASE)
        val USER_ID_PATH = Regex("/users?/[0-9]+/starred")
    }
}
