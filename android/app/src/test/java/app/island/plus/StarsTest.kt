package app.island.plus

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StarsTest {
    private val server = MockWebServer()
    private lateinit var client: StarsClient

    @Before fun start() {
        server.start()
        client = StarsClient(server.url("/"), 4_000)
    }

    @After fun stop() {
        server.shutdown()
    }

    private fun repo(id: Int = 1, name: String = "Lens") = JSONObject()
        .put("id", id).put("full_name", "Owner42/$name")
        .put("html_url", "https://github.com/Owner42/$name")
        .put("private", false).put("visibility", "public")
        .put("description", "Owner42/Lens by OWNER42 for Reader88, photo editor")
        .put("language", "Kotlin")
        .put("topics", JSONArray(listOf("kotlin", "photography", "owner42", "reader88", "bad/label", 123)))

    private fun page(vararg repos: JSONObject): MockResponse =
        MockResponse().setBody(JSONArray(repos.toList()).toString())

    private suspend fun failure(user: String = USER, page: Int = 1): String {
        try {
            client.read(user, page)
            throw AssertionError("Expected a safe failure")
        } catch (e: IOException) {
            val message = e.message.orEmpty()
            assertFalse(message.contains(USER, true))
            assertFalse(message.contains("RAW_ERROR"))
            return message
        }
    }

    @Test fun readsOnlyOnePublicPageWithoutCredentialsAndKeepsOnlyLocalHints() = runBlocking {
        server.enqueue(page(repo()).setHeader("Link",
            "<https://api.github.com/user/997/starred?per_page=100&page=2>; rel=\"next\", " +
                "<https://api.github.com/user/997/starred?page=6>; rel=\"last\""))
        val read = client.read(" $USER ", 1)
        val request = server.takeRequest()
        val url = checkNotNull(request.requestUrl)
        assertEquals("GET", request.method)
        assertEquals("/users/$USER/starred", url.encodedPath)
        assertEquals("created", url.queryParameter("sort"))
        assertEquals("desc", url.queryParameter("direction"))
        assertEquals("100", url.queryParameter("per_page"))
        assertEquals("1", url.queryParameter("page"))
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
        assertNull(request.getHeader("Authorization"))
        assertNull(request.getHeader("Cookie"))
        assertEquals(0L, request.bodySize)
        assertTrue(read.hasMore)
        assertEquals(1, server.requestCount)
        val item = read.items.single()
        assertEquals("gh:owner42/lens", item.id)
        assertEquals("GitHub", item.source)
        assertEquals("Lens", item.title)
        assertEquals("https://github.com/Owner42/Lens", item.url)
        assertEquals(listOf("Kotlin", "photography"), item.hints)
        assertTrue(item.tags.isEmpty())
        assertTrue(item.summary.contains("photo editor"))
        assertFalse(item.summary.contains("Owner42", true))
        assertFalse(item.summary.contains(USER, true))
        assertFalse(item.summary.contains("/Lens"))
    }

    @Test fun rejectsUntrustedOriginAndInvalidUsernameBeforeAnyRequest() = runBlocking {
        for (bad in listOf("", "@user", "name?token=value", "u/v", "../user", "a b", "-user", "sk-testkey-placeholder-0000",
            "name-", "two--hyphens", "a".repeat(40), "人", "a\nb")) {
            assertTrue(failure(bad).contains("用户名"))
        }
        assertTrue(failure(page = 0).contains("第一页"))
        for (bad in listOf("http://api.github.com/", "https://api.github.com.example.com/",
            "https://api.github.com:444/", "https://user@api.github.com/")) {
            assertTrue(runCatching { StarsClient(bad.toHttpUrl()) }.isFailure)
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun onlyAnOfficialNextLinkEnablesManualPagination() = runBlocking {
        for (invalid in listOf(
            "<https://api.github.com.evil.example/users/$USER/starred?page=2>; rel=\"next\"",
            "<http://api.github.com/users/$USER/starred?page=2>; rel=\"next\"",
            "<https://api.github.com/users/$USER/starred?page=9>; rel=\"next\"",
            "<https://api.github.com/users/other/starred?page=2>; rel=\"next\"",
            "<https://api.github.com/users/$USER/starred?page=2>; rel=\"last\""
        )) {
            server.enqueue(page(repo()).setHeader("Link", invalid))
            assertFalse(client.read(USER, 1).hasMore)
        }
        server.enqueue(page(repo()).setHeader("Link",
            "<https://api.github.com/users/$USER/starred?page=3&unexpected=value>; rel=\"next\""))
        assertTrue(client.read(USER, 2).hasMore)
        assertEquals(6, server.requestCount)
        repeat(5) { server.takeRequest() }
        val url = checkNotNull(server.takeRequest().requestUrl)
        assertEquals("2", url.queryParameter("page"))
        assertNull(url.queryParameter("unexpected"))
    }

    @Test fun dropsPrivateUnknownMismatchedAndRepeatedRepositories() = runBlocking {
        val unknown = repo(4).apply { remove("private") }
        val minimal = repo(3, "film").put("language", JSONObject.NULL)
            .put("topics", JSONObject.NULL).put("description", JSONObject.NULL)
        server.enqueue(page(
            repo(1).put("private", true), repo(2).put("visibility", "internal"),
            unknown, repo(5).put("html_url", "https://example.com/Owner42/Lens"),
            repo(6).put("html_url", "https://github.com/Owner42/Wrong"),
            repo(7).put("full_name", "Owner42/Lens/issues"), repo(1), repo(1, "renamed"),
            repo(10, "LENS"), minimal
        ))
        val result = client.read(USER, 1)
        assertEquals(listOf("Lens", "film"), result.items.map { it.title })
        assertTrue(result.items.last().hints.isEmpty())
        assertTrue(result.items.last().summary.isEmpty())
        assertFalse(result.hasMore)
    }

    @Test fun keepsAtMostOneHundredAndPreservesOrder() = runBlocking {
        server.enqueue(page(*(1..101).map { repo(it, "r$it") }.toTypedArray()))
        val result = client.read(USER, 1)
        assertEquals((1..100).map { "r$it" }, result.items.map { it.title })
        assertFalse(result.hasMore)
    }

    @Test fun noVisibleStarsAreDistinctFromApiErrorsAndEndOfPagination() = runBlocking {
        server.enqueue(page())
        val reason = failure()
        assertTrue(reason.contains("公开") && reason.contains("私密"))
        server.enqueue(page())
        assertEquals(StarsPage(emptyList(), false), client.read(USER, 2))
        server.enqueue(page(repo().put("private", true)))
        assertTrue(failure().contains("公开仓库"))
        for ((status, message) in listOf(404 to "找不到", 403 to "不允许", 429 to "限流", 503 to "503")) {
            server.enqueue(MockResponse().setResponseCode(status).setBody("RAW_ERROR $USER"))
            assertTrue(failure().contains(message))
        }
    }

    @Test fun rateLimitsAndRedirectsDoNotTriggerMoreRequests() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "61"))
        assertTrue(failure().contains("2 分钟"))
        server.enqueue(MockResponse().setResponseCode(403)
            .setHeader("X-RateLimit-Remaining", "0")
            .setHeader("X-RateLimit-Reset", System.currentTimeMillis() / 1000 + 110))
        assertTrue(failure().contains("2 分钟"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("secondary rate limit"))
        assertTrue(failure().contains("限流"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")))
        assertTrue(failure().contains("302"))
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        assertTrue(failure().contains("503"))
        assertEquals(5, server.requestCount)
    }

    @Test fun handlesMalformedOversizedAndDisconnectedReplies() = runBlocking {
        server.enqueue(MockResponse().setBody("RAW_ERROR $USER"))
        assertTrue(failure().isNotBlank())
        server.enqueue(MockResponse().setBody("[] trailing-data"))
        assertTrue(failure().contains("不完整"))
        server.enqueue(MockResponse().setBody("[" + " ".repeat(2 * 1024 * 1024) + "]"))
        assertTrue(failure().contains("过大"))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertTrue(failure().contains("连接"))
    }

    @Test fun cancellationAndTimeoutAreBounded() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = async(start = CoroutineStart.UNDISPATCHED) { client.read(USER, 1) }
        checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue(job.isCancelled)

        client = StarsClient(server.url("/"), 850)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertTrue(failure().contains("超时"))
        assertEquals(2, server.requestCount)
    }

    private companion object {
        const val USER = "Reader88"
    }
}
