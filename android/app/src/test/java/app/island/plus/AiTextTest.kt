package app.island.plus

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AiTextTest {
    private val server = MockWebServer()
    private lateinit var client: AiTextClient
    private val charged = AtomicInteger()
    private val key = "synthetic-local-key-1234"
    private val url = "https://github.com/example/reader"
    private val actor = "x-openai-actor-authorization"
    private val charge = object : RequestCharge {
        override fun reserve() { charged.incrementAndGet() }
        override fun abandonUnsent() { charged.decrementAndGet() }
    }

    @Before fun start() {
        server.start()
        client = AiTextClient(server.url("/"), 4000)
    }
    @After fun stop() = server.shutdown()

    private fun session(provider: AiProvider) = AiSession(provider, provider.defaultModel, key)
    private suspend fun text(provider: AiProvider, counter: RequestCharge = charge) =
        client.complete(session(provider), "简短回答", "问题 $key", 600, counter)
    private suspend fun search(provider: AiProvider, source: String = "GitHub") =
        client.search(session(provider), "找阅读器", "偏好摘要", source, listOf("只看开源"), listOf("已看过"), charge)

    private fun enqueue(response: JSONObject) {
        server.enqueue(MockResponse().setBody(response.toString()))
    }

    private fun chat(message: JSONObject) = JSONObject().put("choices", JSONArray().put(
        JSONObject().put("finish_reason", "stop").put("message", message)))

    private fun response(annotations: JSONArray = JSONArray(), search: JSONObject? = null): JSONObject {
        val part = JSONObject().put("type", "output_text").put("text", "只看正文 $key")
            .put("annotations", annotations)
        val message = JSONObject().put("type", "message").put("status", "completed").put("role", "assistant")
            .put("content", JSONArray().put(part))
        val output = JSONArray().put(JSONObject().put("type", "reasoning"))
        if (search != null) output.put(search)
        return JSONObject().put("status", "completed").put("output", output.put(message))
    }

    private fun citation(link: String = url, title: String = "开源阅读器") =
        JSONObject().put("type", "url_citation").put("title", title).put("url", link)

    private suspend fun failure(block: suspend () -> Unit): IOException {
        try { block() } catch (e: IOException) {
            assertFalse(e.message.orEmpty().contains(key))
            assertFalse(e.message.orEmpty().contains("PRIVATE"))
            assertNull(e.cause)
            return e
        }
        throw AssertionError("Expected rejection")
    }

    @Test fun responsesKeepsProxyHeaderOutOfOfficialRequests() = runBlocking {
        for (provider in listOf(AiProvider.HUOYU, AiProvider.OPENAI)) {
            enqueue(response())
            assertEquals("只看正文 …", text(provider))
            val request = server.takeRequest()
            assertEquals("/v1/responses", request.path)
            assertEquals("Bearer $key", request.getHeader("Authorization"))
            val raw = request.body.readUtf8()
            assertFalse(raw.contains(key))
            val body = JSONObject(raw)
            assertEquals(provider.defaultModel, body.getString("model"))
            assertEquals("简短回答", body.getString("instructions"))
            assertEquals("问题 …", body.getJSONArray("input").getJSONObject(0).getString("content"))
            assertFalse(body.getBoolean("store"))
            assertEquals(600, body.getInt("max_output_tokens"))
            assertFalse(body.has("tools"))
            if (provider == AiProvider.HUOYU) {
                assertEquals("local-image-extension", request.getHeader(actor))
                assertEquals("low", body.getJSONObject("reasoning").getString("effort"))
            } else {
                assertNull(request.getHeader(actor))
                assertFalse(body.has("reasoning"))
            }
        }
        assertEquals(2, charged.get())
    }

    @Test fun nativeAndChatProtocolsDisableToolsAndThinking() = runBlocking {
        val reply = chat(JSONObject().put("content", "收到"))
        enqueue(JSONObject().put("output", reply))
        assertEquals("收到", text(AiProvider.BAILIAN))
        val native = server.takeRequest()
        assertEquals("/api/v1/services/aigc/text-generation/generation", native.path)
        assertNull(native.getHeader(actor))
        val params = JSONObject(native.body.readUtf8()).getJSONObject("parameters")
        assertFalse(params.getBoolean("enable_search"))
        assertFalse(params.getBoolean("enable_thinking"))
        enqueue(reply)
        assertEquals("收到", text(AiProvider.DEEPSEEK))
        val deep = server.takeRequest()
        assertEquals("/chat/completions", deep.path)
        assertNull(deep.getHeader(actor))
        val body = JSONObject(deep.body.readUtf8())
        assertEquals("deepseek-flash", body.getString("model"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        assertEquals(600, body.getInt("max_tokens"))
        assertFalse(body.has("tools"))
        assertEquals(2, charged.get())
    }

    @Test fun bailianUsesExistingIndexedSearch() = runBlocking {
        val answer = chat(JSONObject().put("content", "编程|项目|可查阅代码 [ref_1]"))
        val hit = JSONObject().put("index", 1).put("url", url).put("title", "开源阅读器")
        answer.put("search_info", JSONObject().put("search_results", JSONArray().put(hit)))
        enqueue(JSONObject().put("output", answer))
        assertEquals(url, search(AiProvider.BAILIAN).single().url)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(body.getJSONObject("parameters").getBoolean("enable_search"))
        assertEquals(1, charged.get())
    }

    @Test fun deepSeekLinksNestedCitationToItsExactSourceOnly() = runBlocking {
        val hit = JSONObject().put("type", "url").put("url", url).put("title", "开源阅读器").put("snippet", "支持离线阅读")
        val call = JSONObject().put("type", "deepseek_web_search").put("status", "completed")
            .put("action", JSONObject().put("type", "search")).put("sources", JSONArray().put(hit))
        val annotation = JSONObject().put("type", "url_citation")
            .put("url_citation", JSONObject().put("url", url).put("title", url))
        val message = JSONObject().put("content", "PRIVATE https://github.com/fake/other")
            .put("annotations", JSONArray().put(annotation))
            .put("server_tool_calls", JSONArray().put(JSONObject().put("calls", JSONArray().put(call))))
        enqueue(chat(message))
        val work = search(AiProvider.DEEPSEEK).single()
        assertEquals("开源阅读器", work.title)
        assertEquals(url, work.url)
        assertTrue(work.reason.contains("支持离线阅读"))
        assertFalse(work.reason.contains("PRIVATE"))
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(body.has("tool_choice"))
        assertEquals("deepseek_web_search", body.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertTrue(body.getJSONArray("messages").getJSONObject(1).getString("content").contains("已看过"))
        assertEquals(1, charged.get())
    }

    @Test fun responsesRejectsProfilesUnsafeLinksAndDuplicateProjects() = runBlocking {
        val refs = JSONArray().put(citation("https://github.com/example"))
            .put(citation("http://github.com/a/b")).put(citation(url, key))
            .put(citation()).put(citation("https://github.com/Example/Reader", "重复"))
        enqueue(response(refs))
        val work = search(AiProvider.OPENAI).single()
        assertEquals(url, work.url)
        assertEquals("开源阅读器", work.title)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("web_search", body.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertFalse(body.getBoolean("store"))
        assertEquals(1, charged.get())
    }

    @Test fun onlyCompletedSearchResultsCanReplaceMissingCitations() = runBlocking {
        val hit = JSONObject().put("type", "url").put("url", url).put("title", "来源题名")
        val tool = JSONObject().put("type", "web_search_call").put("status", "completed")
            .put("action", JSONObject().put("type", "search").put("sources", JSONArray().put(hit)))
        enqueue(response(search = tool))
        assertEquals("来源题名", search(AiProvider.HUOYU).single().title)
        enqueue(response(search = tool.put("status", "failed")))
        assertTrue(failure { search(AiProvider.OPENAI) } is NoSources)
        enqueue(chat(JSONObject().put("content", "阅读器 $url")))
        assertTrue(failure { search(AiProvider.DEEPSEEK) } is NoSources)
        assertEquals(3, charged.get())
    }

    @Test fun anUntitledVerifiedProjectCanUseItsOwnRepositoryName() = runBlocking {
        val hit = JSONObject().put("type", "url").put("url", url)
        val tool = JSONObject().put("type", "web_search_call").put("status", "completed")
            .put("action", JSONObject().put("type", "search").put("sources", JSONArray().put(hit)))
        val result = response(search = tool)
        val part = result.getJSONArray("output").getJSONObject(2).getJSONArray("content").getJSONObject(0)
        enqueue(result.also { part.put("text", "$url\t可用来阅读书籍。") })
        assertEquals("example · reader", search(AiProvider.HUOYU).single().title)
        enqueue(result.also { part.put("text", "[项目]($url?utm_source=test)") })
        assertEquals(url, search(AiProvider.HUOYU).single().url)
        enqueue(result.also { part.put("text", "https://github.com/example/fake\t未经核对的结果") })
        assertTrue(failure { search(AiProvider.HUOYU) } is NoSources)
    }

    @Test fun fileHitCanVerifyItsOwnProjectButNotAnotherOwnerOrAnExternalSite() = runBlocking {
        val hit = JSONObject().put("type", "url")
        val tool = JSONObject().put("type", "web_search_call").put("status", "completed")
            .put("action", JSONObject().put("type", "search").put("sources", JSONArray().put(hit)))
        fun fixture(source: String) {
            hit.put("url", source)
            val result = response(search = tool)
            result.getJSONArray("output").getJSONObject(2).getJSONArray("content").getJSONObject(0)
                .put("text", "$url\t可用来阅读书籍。")
            enqueue(result)
        }
        fixture("$url/blob/main/README.md")
        assertEquals(url, search(AiProvider.HUOYU).single().url)
        for (invalid in listOf("https://github.com/other/reader/blob/main/file",
            "https://github.com.example.com/example/reader/tree/main",
            "$url/../other/tree/main", "$url/logout", "http://github.com/example/reader/tree/main")) {
            fixture(invalid)
            assertTrue(failure { search(AiProvider.HUOYU) } is NoSources)
        }
    }

    @Test fun recommendationsUseExactVerifiedLinksAndNeverPositionalMatching() = runBlocking {
        val other = "https://github.com/example/books"
        val content = "$other\t针对电子书中的批注功能。 ([GitHub]($other))\n" +
            "$url\t支持按章节查找内容。\nhttps://github.com/example/fake\t无依据的推荐"
        val result = response(JSONArray().put(citation()).put(citation(other, "阅读笔记")))
        val part = result.getJSONArray("output").getJSONObject(1).getJSONArray("content").getJSONObject(0)
        enqueue(result.also { part.put("text", content) })
        val works = search(AiProvider.OPENAI)
        assertEquals(listOf("支持按章节查找内容。", "针对电子书中的批注功能。"), works.map { it.reason })
        enqueue(result.also {
            part.put("text", "$url\t错误配对一\n$url\t错误配对二\n$other\t错误配对三 ([GitHub]($url))")
        })
        val fallback = search(AiProvider.OPENAI)
        assertTrue(fallback.none { "错误配对" in it.reason })
        assertEquals(2, fallback.map { it.reason }.distinct().size)
        assertEquals(2, charged.get())
    }

    @Test fun streamRequiresTerminalSuccessAndIgnoresDrafts() = runBlocking {
        val complete = JSONObject().put("type", "response.completed").put("response", response())
        val draft = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"PRIVATE\"}\n\n"
        server.enqueue(MockResponse().setBody(draft + "data: $complete\n\ndata: [DONE]\n\n"))
        assertEquals("只看正文 …", text(AiProvider.HUOYU))
        server.enqueue(MockResponse().setBody(draft + "data: [DONE]\n\n"))
        failure { text(AiProvider.HUOYU) }
        enqueue(response().put("status", "incomplete"))
        failure { text(AiProvider.OPENAI) }
        assertEquals(3, charged.get())
    }

    @Test fun noRedirectNoRetryNoCredentialInErrors() = runBlocking {
        for (code in listOf(302, 401, 429, 503)) {
            server.enqueue(MockResponse().setResponseCode(code).setHeader("Retry-After", "0")
                .setHeader("Location", server.url("/unexpected")).setBody("PRIVATE$key"))
            failure { text(AiProvider.HUOYU) }
        }
        server.enqueue(MockResponse().setBody("PRIVATE$key"))
        failure { text(AiProvider.OPENAI) }
        assertEquals(5, server.requestCount)
        assertEquals(5, charged.get())
    }

    @Test fun quotaRefusalAndInvalidModelsNeverDispatch() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) { AiTextClient("https://example.org/".toHttpUrl()) }
        try {
            client.complete(AiSession(AiProvider.HUOYU, "https://example.org", key), "说明", "文字", 600, charge)
            fail("Expected invalid model")
        } catch (_: IllegalArgumentException) { }
        try {
            text(AiProvider.OPENAI, RequestCharge { error("次数已用完") })
            fail("Expected quota refusal")
        } catch (e: IllegalStateException) { assertEquals("次数已用完", e.message) }
        assertEquals(0, server.requestCount)
        assertEquals(0, charged.get())
    }

    @Test fun cancellationDuringReservationRefundsOnlyUnsentCalls() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val refunded = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val delayed = object : RequestCharge {
            override fun reserve() {
                charge.reserve()
                started.complete(Unit)
                release.await(5, TimeUnit.SECONDS)
            }
            override fun abandonUnsent() {
                charge.abandonUnsent()
                refunded.complete(Unit)
            }
        }
        val job = launch { text(AiProvider.OPENAI, delayed) }
        try {
            withTimeout(4000) { started.await() }
            job.cancel()
        } finally { release.countDown() }
        job.join()
        withTimeout(4000) { refunded.await() }
        assertEquals(0, charged.get())
        assertEquals(0, server.requestCount)
    }

    @Test fun cancellationAfterDispatchKeepsTheCharge() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { text(AiProvider.DEEPSEEK) }
        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertEquals(1, server.requestCount)
        assertEquals(1, charged.get())
    }
}
