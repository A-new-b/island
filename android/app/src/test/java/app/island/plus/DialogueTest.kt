package app.island.plus

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class DialogueTest {
    private fun turn(p: Profile, text: String, reply: String, search: Boolean = true, ok: Boolean = true) =
        Dialogue.end(Dialogue.begin(p, text), text, reply, false, search, ok)

    @Test fun v4MessagesAreVisibleButNeverForwarded() {
        val old = Snapshot("live-manual", """{"messages":[{"text":"OLD","mine":true},{"text":"误发","mine":false}]}""")
        val p = LocalFormat.decode(listOf(old)).copy(real = true).profile
        assertEquals("OLD", p.messages.first().text)
        assertTrue(Dialogue.history(p, "继续", true).isEmpty())
        assertTrue(Dialogue.history(p, "继续", false).isEmpty())
    }

    @Test fun failedCancelledAndUnrelatedTurnsDoNotBecomeFollowUps() {
        val first = turn(Profile(), "街头摄影", "已找到")
        val failed = turn(first, "T1", "断网", ok = false)
        val cancelled = Dialogue.begin(first, "T2")
        for (bad in listOf(failed, cancelled)) {
            assertTrue(Dialogue.history(bad, "继续", true).isEmpty())
            assertTrue(Dialogue.history(bad, "日常聊天", false).isEmpty())
        }
        assertEquals(listOf("街头摄影"), Dialogue.history(first, "只要雨天的", true))
        assertTrue(Dialogue.history(first, "找开源项目", true).isEmpty())
        assertTrue(Dialogue.history(first, "继续", false).isEmpty())
    }

    @Test fun searchAndChatDoNotBorrowEachOthersMessages() {
        val first = turn(Profile(), "私聊", "答复", search = false)
        assertEquals(listOf("私聊", "答复"), Dialogue.history(first, "然后呢", false))
        assertTrue(Dialogue.history(first, "新话题", false).isEmpty())
        val second = turn(first, "找 GitHub 项目", "已完成")
        val third = turn(second, "只要 Kotlin", "已完成")
        assertEquals(listOf("找 GitHub 项目", "只要 Kotlin"), Dialogue.history(third, "继续", true))
        assertTrue(Dialogue.history(third, "继续", false).isEmpty())
    }

    @Test fun unrelatedNewSearchAfterFailureSendsNeitherQuestionNorError() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val client = BailianClient(server.url("/generation"), 3000)
            val pending = Dialogue.begin(Profile(), "T1_NOT_SENT")
            try {
                client.search("test-only-key", "T1_NOT_SENT", "", "全部", emptyList()) {
                    throw IllegalStateException("拒绝派发")
                }
                fail("Request unexpectedly sent")
            } catch (_: IllegalStateException) {
                assertEquals(0, server.requestCount)
            }
            val failed = Dialogue.end(pending, "T1_NOT_SENT", "LOCAL_FAILURE", true, true, false)
            val next = turn(failed, "咖啡水温", "已找到")
            val reply = """{"output":{"choices":[{"message":{"content":"生活|冲煮|咖啡对照 [ref_1]"}}],"search_info":{"search_results":[{"index":1,"title":"冲煮记录","url":"https://sspai.com/post/90963"}]}}}"""
            server.enqueue(MockResponse().setBody(reply))
            val q = "只要实测"
            val items = client.search("test-only-key", q, "", "全部", Dialogue.history(next, q, true))
            assertEquals(1, items.size)
            val body = server.takeRequest().body.readUtf8()
            assertTrue(body.contains("咖啡水温"))
            assertFalse(body.contains("T1_NOT_SENT"))
            assertFalse(body.contains("LOCAL_FAILURE"))
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }
}
