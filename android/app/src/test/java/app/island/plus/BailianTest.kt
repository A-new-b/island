package app.island.plus

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BailianTest {
    private val server = MockWebServer()
    private lateinit var client: BailianClient

    @Before fun start() {
        server.start()
        client = BailianClient(server.url("/generation"), 4_000)
    }

    @After fun stop() {
        server.shutdown()
    }

    private fun hit(index: Int, url: String = VIDEO, title: String = "原站标题") =
        JSONObject().put("index", index).put("url", url).put("title", title)

    private fun answer(text: String, vararg hits: JSONObject): MockResponse {
        val choice = JSONObject().put("message", JSONObject().put("content", text))
        val output = JSONObject().put("choices", JSONArray().put(choice))
            .put("search_info", JSONObject().put("search_results", JSONArray(hits.toList())))
        return MockResponse().setBody(JSONObject().put("output", output).toString())
    }

    private suspend fun search(source: String = "全部", onDispatch: RequestCharge = RequestCharge {}) =
        client.search(KEY, "夜间街拍", "不看导购", source, emptyList(), onDispatch)

    private suspend fun failure(block: suspend () -> Any): String {
        try {
            block()
            throw AssertionError("Expected an error")
        } catch (e: IOException) {
            assertFalse(e.message.orEmpty().contains(KEY))
            assertFalse(e.message.orEmpty().contains("RAW_PROVIDER_ERROR"))
            return e.message.orEmpty()
        }
    }

    @Test fun awaitCancellationDuringLedgerWriteRestoresOnlyTheUnsentCall() = runBlocking {
        val began = java.util.concurrent.CountDownLatch(1)
        val unblock = java.util.concurrent.CountDownLatch(1)
        val finished = java.util.concurrent.CountDownLatch(1)
        var value = 2
        val ledger = object : Allowance.Ledger {
            override fun read(day: java.time.LocalDate): Int = value
            override fun write(day: java.time.LocalDate, count: Int): Boolean {
                if (count == 3) {
                    began.countDown()
                    check(unblock.await(5, TimeUnit.SECONDS))
                }
                value = count
                if (count == 2) finished.countDown()
                return true
            }
        }
        val budget = Allowance(ledger) { java.time.LocalDate.of(2026, 12, 30) }
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            client.chat(KEY, "取消前还没有发出", "", emptyList(), false, budget.charge(30))
        }
        try {
            assertTrue(began.await(4, TimeUnit.SECONDS))
            task.cancel()
        } finally { unblock.countDown() }
        task.cancelAndJoin()
        assertTrue(finished.await(4, TimeUnit.SECONDS))
        assertEquals(0, server.requestCount)
        assertEquals(2, budget.used())
    }

    @Test fun continuationHasItsOwnFieldEvenWhenAll600CharactersAreUsed() = runBlocking {
        val query = "摄影".repeat(298) + "不看导购"
        assertEquals(600, query.length)
        repeat(2) { server.enqueue(answer(ROW, hit(1))) }
        client.candidates(KEY, query, "", "全部", emptyList())
        client.candidates(KEY, query, "", "全部", emptyList(), continuing =
            listOf("最旧", "测试素材一", "街头摄影", "胶片", "山谷", "钟楼", "上次作品 https://example.org/a?t=HIDE"))
        fun payload(): JSONObject {
            val body = JSONObject(server.takeRequest().body.readUtf8())
            return JSONObject(body.getJSONObject("input").getJSONArray("messages").getJSONObject(1).getString("content"))
        }
        val first = payload()
        val next = payload()
        assertFalse(first.has("本次续看"))
        assertEquals(query, next.getString("本次需求"))
        assertTrue(next.getString("本次续看").contains("其他作品"))
        val previous = next.getJSONArray("已有作品")
        assertEquals(6, previous.length())
        assertEquals("上次作品", previous.getString(5))
        assertFalse(next.toString().contains("HIDE") || next.toString().contains("最旧"))
    }

    @Test fun oldCredentialLikeTextIsRedactedBeforeWritingTheRequest() = runBlocking {
        val prior = "sk-local-old-placeholder-123456"
        assertTrue(PrivateText.suspect("想看 $prior"))
        assertFalse(PrivateText.suspect("街拍，周末散步"))
        server.enqueue(answer("摄影|实操|构图练习 [ref_2]", hit(2)))
        client.search(KEY, "找摄影", "旧版误粘 $prior", "全部", listOf(prior))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("找摄影"))
        assertFalse(body.contains(prior))
        assertFalse(body.contains(KEY))
    }

    @Test fun offSiteHitsAreAvailableOnlyOnDeliberateLocalRelaxation() = runBlocking {
        server.enqueue(answer("AI|实操|部署到设备 [ref_2]", hit(2, "https://github.com/example/mobileAI")))
        var paid = 0
        val candidates = client.candidates(KEY, "AI", "", "博客", emptyList()) { paid++ }
        val p = Profile(source = "博客")
        assertTrue(candidates.none(p::accepts))
        val widened = p.searchScope(true)
        assertEquals("GitHub", Browse.matches(widened, candidates, false, "AI", true).filter(widened::accepts).single().source)
        assertEquals(1, server.requestCount)
        assertEquals(1, paid)
    }

    @Test fun fullPreferencesKeepEveryConfirmedWordWithoutRawImports() = runBlocking {
        val tags = (1..24).map { "手冲咖啡在不同水温下的风味比较与研磨方法" + it.toString().padStart(2, '0') }
        val items = tags.chunked(6).mapIndexed { i, terms ->
            InterestSeed("gh:private-owner/repo$i", "PRIVATE-IMPORT-$i", "GitHub",
                url = "https://github.com/private-owner/repo$i?t=PRIVATE",
                summary = "PRIVATE-NOTE", tags = terms)
        }
        val p = Profile(wish = "想".repeat(200), avoid = "避".repeat(158) + "导购",
            less = setOf("少".repeat(100)), memories = listOf("记".repeat(160)), topic = "生活", format = "图文",
            signals = (1..6).map { Signal("拍摄与咖啡话题的记录与复盘" + it, "收藏", 4) },
            interests = listOf(InterestBatch("raw-batch", 1L, items)))
        assertEquals(tags, InterestRules.terms(p.interests))
        for (auto in listOf(false, true)) {
            server.enqueue(answer("生活|实录|手冲咖啡 [ref_1]", hit(1)))
            client.candidates(KEY, "手冲咖啡", p.preference(auto), "全部", emptyList())
            val body = JSONObject(server.takeRequest().body.readUtf8())
            val content = body.getJSONObject("input").getJSONArray("messages").getJSONObject(1).getString("content")
            val preferences = JSONObject(content).getString("偏好摘要")
            assertTrue(preferences.contains("导购"))
            assertFalse("PRIVATE" in content || "private-owner" in content || "raw-batch" in content)
            assertEquals(if (auto) tags else emptyList<String>(), tags.filter { it in preferences })
        }
    }

    @Test fun onlyAnExplicitRequestIncludesSavedPreferencesInChat() = runBlocking {
        val old = "藏在灰鲸花园里的小径"
        val saved = "只想看建筑摄影"
        val start = Profile(memories = listOf(old, "春天", "山路", "夜景", saved))
        val p = Dialogue.end(Dialogue.begin(start, "上次讨论"), "上次讨论", "回答", false, false, true)
        for (message in listOf("解释月食", "新话题，解释月食", "新话题，按我的偏好讲", "不要按我的偏好", "按我的偏好给两个方向")) {
            server.enqueue(answer("明白了"))
            client.chat(KEY, message, Dialogue.background(p, message), Dialogue.history(p, message, false), false)
            val body = JSONObject(server.takeRequest().body.readUtf8())
            val content = body.getJSONObject("input").getJSONArray("messages").getJSONObject(1).getString("content")
            val data = JSONObject(content)
            assertFalse(old in content)
            assertEquals(message.startsWith("按我的偏好"), saved in data.getString("相关背景"))
            if (message.startsWith("新话题")) {
                assertEquals(0, data.getJSONArray("最近对话").length())
                assertEquals("", data.getString("相关背景"))
            }
        }
    }

    @Test fun oneOffPlatformControlsTheSentSiteAndFiltersTheReturnedReferences() = runBlocking {
        val inputs = listOf(
            Triple("只找 GitHub 开源阅读器", "github.com", "https://github.com/example/open-reader"),
            Triple("只找 B 站街拍实录，不要器材导购", "bilibili.com", VIDEO)
        )
        for ((text, site, url) in inputs) {
            val selected = Profile().forQuestion(RequestedSource.read(text), false)
            server.enqueue(answer("编程|实测|博客文章 [ref_1]\n摄影|实测|项目演示 [ref_2]",
                hit(1, "https://example.org/post/other"), hit(2, url)))
            val hits = client.candidates(KEY, text, "", selected.source, emptyList())
            val shown = Browse.matches(selected, hits, false, text, true).filter(selected::accepts)
            assertEquals(url, shown.single().url)
            val options = JSONObject(server.takeRequest().body.readUtf8()).getJSONObject("parameters")
                .getJSONObject("search_options")
            assertEquals(site, options.getJSONArray("assigned_site_list").getString(0))
            assertEquals("全部", selected.resumeList().source)
        }
    }

    @Test fun referencesAreMatchedByIndexAndDuplicatesAreExcluded() = runBlocking {
        server.enqueue(answer(
            "摄影|外拍记录|通过人物背光练习构图 [ref_4]\n" +
                "摄影|外拍记录|同一视频的另一个地址 [ref_2]\n" +
                "开发|项目分享|来源不符 [ref_3]\n" +
                "摄影|外拍记录|这是首页 [ref_1]",
            hit(1, "https://www.bilibili.com/"), hit(2, VIDEO + "?spm_id_from=333"),
            hit(3, "https://github.com/square/okhttp"), hit(4)
        ))
        var dispatches = 0
        val item = search("B站") { dispatches++ }.single()
        assertEquals(1, dispatches)
        assertEquals(VIDEO, item.url)
        assertEquals("原站标题", item.title)
        assertEquals("通过人物背光练习构图", item.reason)
        assertEquals("摄影", item.topic)
        assertEquals("外拍记录", item.style)
        assertEquals("camera", item.photo)
        assertFalse(item.demo)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("Bearer $KEY", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertFalse(body.toString().contains(KEY))
        assertEquals("qwen-flash", body.getString("model"))
        val params = body.getJSONObject("parameters")
        assertFalse(params.getBoolean("enable_thinking"))
        assertTrue(params.getBoolean("enable_search"))
        val options = params.getJSONObject("search_options")
        assertEquals("turbo", options.getString("search_strategy"))
        assertEquals("[ref_<number>]", options.getString("citation_format"))
        assertEquals("bilibili.com", options.getJSONArray("assigned_site_list").getString(0))
        for (flag in listOf("forced_search", "enable_source", "enable_citation")) {
            assertTrue(options.getBoolean(flag))
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun rejectsAmbiguousAndInventedAttributions() = runBlocking {
        val invalid = listOf(
            "无引用", "错引 [ref_9]", "混合 [ref_1][ref_2]", "其他格式 [1]",
            "错误编号 [ref_1/2]", "混入编号 [2] [ref_1]", "https://example.org/a [ref_1]"
        )
        server.enqueue(answer(invalid.joinToString("\n") { "摄影|教程|$it" }, hit(1), hit(2)))
        server.enqueue(answer(ROW, hit(1), hit(1, "https://github.com/square/okhttp")))
        server.enqueue(answer(ROW, hit(1, title = "")))
        server.enqueue(answer(ROW, hit(1, "javascript:alert(1)")))
        server.enqueue(answer(ROW))
        repeat(5) { assertTrue(failure { search() }.contains("来源")) }
        assertEquals(5, server.requestCount)
    }

    @Test fun matchesAllSixSourcesWithOneRequestEach() = runBlocking {
        val cases = listOf(
            Triple("B站", VIDEO, "bilibili.com"),
            Triple("小红书", "https://www.xiaohongshu.com/explore/1234567890abcdef12345678", "xiaohongshu.com"),
            Triple("微信公众号", "https://mp.weixin.qq.com/s/abcde_fghij", "mp.weixin.qq.com"),
            Triple("YouTube", "https://youtu.be/1oB1oDrDkHM", "youtube.com"),
            Triple("GitHub", "https://github.com/square/okhttp", "github.com"),
            Triple("博客", "https://www.ruanyifeng.com/blog/2015/12/git-workflow.html", null)
        )
        for ((source, url, site) in cases) {
            server.enqueue(answer(ROW, hit(1, url)))
            assertEquals(url, search(source).single().url)
            val options = JSONObject(server.takeRequest().body.readUtf8())
                .getJSONObject("parameters").getJSONObject("search_options")
            if (site == null) assertFalse(options.has("assigned_site_list"))
            else assertEquals(site, options.getJSONArray("assigned_site_list").getString(0))
        }
        assertEquals(cases.size, server.requestCount)
    }

    @Test fun reflectedCredentialsCannotEnterSavedWorksOrConversation() = runBlocking {
        server.enqueue(answer(ROW, hit(1, title = KEY)))
        server.enqueue(answer(ROW, hit(1, VIDEO + "?token=" + KEY)))
        repeat(2) { assertTrue(failure { search() }.contains("来源")) }
        server.enqueue(answer("回复 $KEY"))
        val reply = client.chat(KEY, "问候 $KEY", KEY, listOf(KEY), false)
        assertFalse(reply.contains(KEY))
        repeat(3) { assertFalse(server.takeRequest().body.readUtf8().contains(KEY)) }
    }

    @Test fun keepsValidRowsInOrderAndDoesNotPadOrExceedSix() = runBlocking {
        val repos = (1..8).map { hit(it, "https://github.com/owner/project$it") }
        val rows = (1..8).map { "编程|示例|可运行的代码 [ref_$it]" }
        server.enqueue(answer(rows.joinToString("\n"), *repos.toTypedArray()))
        server.enqueue(answer(rows.take(2).joinToString("\n") + "\n无引用", *repos.toTypedArray()))
        assertEquals(repos.take(6).map { it.getString("url") }, search("GitHub").map { it.url })
        assertEquals(2, search("GitHub").size)
    }

    @Test fun chatUsesOnePersonaAndOnlyRecentContextWithoutSearch() = runBlocking {
        for (gull in listOf(false, true)) {
            server.enqueue(answer("一起看看吧。"))
            val reply = client.chat(
                KEY, "你好", "街拍", listOf("很久之前", "甲", "乙", "丙", "最近"), gull
            )
            assertEquals("一起看看吧。", reply)
            val body = JSONObject(server.takeRequest().body.readUtf8())
            val params = body.getJSONObject("parameters")
            assertFalse(params.getBoolean("enable_search"))
            assertFalse(params.has("search_options"))
            val messages = body.getJSONObject("input").getJSONArray("messages")
            assertEquals(2, messages.length())
            val system = messages.getJSONObject(0).getString("content")
            assertTrue(system.contains(if (gull) "远航海鸥" else "守塔猫"))
            assertFalse(system.contains(if (gull) "守塔猫" else "远航海鸥"))
            val content = messages.getJSONObject(1).getString("content")
            assertTrue(content.contains("最近"))
            assertTrue(content.contains("街拍"))
            assertFalse(content.contains("很久之前"))
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun errorsNeverExposeRawBodiesOrRetry() = runBlocking {
        for ((status, expected) in listOf(401 to "Key", 403 to "权限", 429 to "受限", 503 to "503")) {
            server.enqueue(MockResponse().setResponseCode(status)
                .setHeader("Retry-After", "0").setBody("RAW_PROVIDER_ERROR $KEY"))
            assertTrue(failure { search() }.contains(expected))
        }
        server.enqueue(MockResponse().setBody("{RAW_PROVIDER_ERROR $KEY"))
        server.enqueue(MockResponse().setBody("{}"))
        repeat(2) { assertTrue(failure { search() }.contains("解析")) }
        assertEquals(6, server.requestCount)
    }

    @Test fun neverFollowsRedirectsOrTransmitsAfterQuotaRefusal() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/other")))
        assertTrue(failure { search() }.contains("307"))
        val refused = IllegalStateException("今日额度已用完")
        val thrown = runCatching { search { throw refused } }.exceptionOrNull()
        assertSame(refused, thrown)
        var dispatched = false
        val invalid = runCatching {
            client.chat("invalid\nkey", "你好", "", emptyList(), false) { dispatched = true }
        }.exceptionOrNull()
        assertTrue(invalid is IllegalArgumentException)
        assertFalse(dispatched)
        assertEquals(1, server.requestCount)
    }

    @Test fun aConnectionFailureConsumesNoAllowance() = runBlocking {
        val dispatches = AtomicInteger()
        // Hold a loopback port without listening. No external DNS or provider is involved.
        Socket().use { blocked ->
            blocked.bind(InetSocketAddress("127.0.0.1", 0))
            val url = server.url("/generation").newBuilder()
                .host("127.0.0.1").port(blocked.localPort).build()
            client = BailianClient(url, 1_500)
            failure { search { dispatches.incrementAndGet() } }
        }
        assertEquals(0, dispatches.get())
        assertEquals(0, server.requestCount)
    }

    @Test fun quotaWriteFailureStopsChatBeforeHeadersAndDoesNotBreakTheNextCall() = runBlocking {
        val refused = IllegalStateException("无法保存用量")
        val thrown = runCatching {
            client.chat(KEY, "不能发出", "", emptyList(), false) { throw refused }
        }.exceptionOrNull()
        assertSame(refused, thrown)
        assertEquals(0, server.requestCount)

        server.enqueue(answer("可以发送了"))
        val dispatches = AtomicInteger()
        val reply = client.chat(KEY, "可以发出", "", emptyList(), false) { dispatches.incrementAndGet() }
        assertEquals("可以发送了", reply)
        assertEquals(1, dispatches.get())
        assertEquals(1, server.requestCount)
        assertTrue(server.takeRequest().body.readUtf8().contains("可以发出"))
    }

    @Test fun cancellationAfterDispatchCountsExactlyOnce() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val dispatches = AtomicInteger()
        val job = async(start = CoroutineStart.UNDISPATCHED) { search { dispatches.incrementAndGet() } }
        checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(1, dispatches.get())
        assertEquals(1, server.requestCount)
    }

    @Test fun timeoutAfterDispatchCountsExactlyOnce() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        client = BailianClient(server.url("/generation"), 800)
        val dispatches = AtomicInteger()
        assertTrue(failure { search { dispatches.incrementAndGet() } }.contains("超时"))
        assertEquals(1, dispatches.get())
        assertEquals(1, server.requestCount)
    }

    private companion object {
        const val KEY = "mock-user-key"
        const val VIDEO = "https://www.bilibili.com/video/BV1ncLw6LEiD/"
        const val ROW = "摄影|外拍记录|看实际取景 [ref_1]"
    }
}
