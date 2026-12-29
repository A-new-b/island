package app.island.plus

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RelatedTest {
    private val repo = InterestSeed("gh:private-owner/lens", "Lens", "GitHub",
        "https://github.com/private-owner/lens?token=NEVER", "摄影修图 备注：PRIVATE",
        hints = listOf("IGNORED"), tags = listOf("摄影", "后期"))
    private val p = Profile(query = "OLD", wish = "OLD_WISH", source = "B站",
        messages = listOf(Line("SECRET_CHAT", true)), memories = listOf("PRIVATE_MEMORY"),
        interests = listOf(InterestBatch("b", 1, listOf(repo.copy(tags = listOf("BATCH_ONLY"))))))

    @Test fun requestUsesOnlyOneSelectedSeedForEitherScope() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val client = BailianClient(server.url("/generation"), 3000)
            var calls = 0
            for (source in listOf("全部","GitHub")) {
                val links = listOf("https://github.com/private-owner/Lens.git?utm_source=foo",
                    "https://github.com/private-owner/lens/blob/main/README.md",
                    "https://github.com/another/darkroom", "https://sspai.com/post/90963")
                val hits = JSONArray()
                for ((i,url) in links.withIndex()) hits.put(JSONObject().put("index", i+1).put("title", "摄影工具 ${i+1}").put("url",url))
                val text = (1..4).joinToString("\n") { "摄影|实操|示范如何给照片调色 [ref_$it]" }
                val reply = JSONObject().put("output", JSONObject()
                    .put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content",text))))
                    .put("search_info", JSONObject().put("search_results",hits)))
                server.enqueue(MockResponse().setBody(reply.toString()))
                val found = Related.search(client, "test-key", repo, source, p) { calls++ }
                assertEquals(if (source == "全部") listOf("GitHub","博客") else listOf("GitHub"), found.map { it.source })
                val body = server.takeRequest().body.readUtf8()
                assertTrue(body.contains("摄影修图") && body.contains("Lens") && body.contains("后期"))
                assertEquals(source == "GitHub", body.contains("assigned_site_list"))
                for (no in listOf("OLD", "SECRET_CHAT", "PRIVATE", "IGNORED", "NEVER", "private-owner", "BATCH_ONLY"))
                    assertFalse(no, body.contains(no))
            }
            assertEquals(2, calls)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun handoffDoesNotStoreSeedOrModifyOriginalList() {
        val a = Anchor("x",1,42,"link")
        val captured = RelatedUi(repo, items = Demo.items.take(3), fromImports = true).checkpoint(a)
        val start = Profile(feed = Demo.items.take(6), query = "街拍", source = "B站", home = Anchor(index=1,offset=65))
        val rows = LocalFormat.encode(IslandState().update(start.copy(relatedReturn = captured)))
        val restored = LocalFormat.decode(rows).profile
        assertEquals(start, restored.copy(relatedReturn = null))
        assertNull(Related.resume(restored.relatedReturn!!).seed)
        assertEquals(a, restored.relatedReturn.anchor)
        for (no in listOf("Lens", "NEVER", "private-owner", "PRIVATE")) assertFalse(no, rows.toString().contains(no))
    }

    @Test fun exactHiddenAndOtherDemoModesDoNotFillTheList() {
        val seed = Related.seed(Demo.items.first())
        val results = Related.select(seed, "全部", Profile(), Demo.items, demo = true)
        assertTrue(results.isNotEmpty())
        assertTrue(results.none { it.id == seed.id })
        assertTrue(results.all { it.reason.contains("同样关注") })
        val hidden = results.associate { it.id to it.title }
        assertTrue(Related.select(seed, "全部", Profile(hidden = hidden), Demo.items, true).isEmpty())
        assertTrue(Related.select(seed, "全部", Profile(), Demo.items, false).isEmpty())
        assertTrue(Related.select(seed, "B站", Profile(), Demo.items, true).all { it.source == "B站" })
    }
}
