package app.island.plus

import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class LiveTranslateTest {
    private val server = MockWebServer()
    private val events = ConcurrentLinkedQueue<JSONObject>()
    private val lines = mutableListOf<LiveLine>()
    private val count = AtomicInteger()
    private val pcm = ByteArray(3200) { it.toByte() }
    private val key = "synthetic-credential-123"
    private val charge = object : RequestCharge {
        override fun reserve() { count.incrementAndGet() }
        override fun abandonUnsent() { count.decrementAndGet() }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    private fun client(timeout: Long = 4000) = LiveTranslate(server.url("/api-ws/v1/realtime"), timeout)
    private fun audio(vararg frames: ByteArray) = Channel<ByteArray>(Channel.UNLIMITED).also {
        for (frame in frames) it.trySend(frame).getOrThrow()
        it.close()
    }

    private fun session(finish: Boolean = true, react: (WebSocket, String) -> Unit = { _, _ -> }) {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"session.created"}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val event = JSONObject(text)
                events.add(event)
                val type = event.getString("type")
                if (type == "session.update") webSocket.send("""{"type":"session.updated"}""")
                react(webSocket, type)
                if (finish && type == "session.finish") webSocket.send("""{"type":"session.finished"}""")
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
    }

    private suspend fun failure(block: suspend () -> Unit): String {
        try { block() } catch (e: IOException) {
            val message = e.message.orEmpty()
            assertFalse(message.contains(key))
            assertFalse(message.contains("PRIVATE"))
            // Coroutine stack recovery can wrap the same safe IOException across a suspension.
            generateSequence<Throwable>(e) { it.cause }.forEach {
                assertTrue(it is IOException)
                assertEquals(message, it.message)
                assertFalse(it.toString().contains(key) || it.toString().contains("PRIVATE"))
            }
            return message
        }
        throw AssertionError("Expected failure")
    }

    @Test fun audioOnlyTextOnlyOneChargeAndDrainLastLine() = runBlocking {
        session { ws, type ->
            if (type == "session.finish") {
                ws.send("""{"type":"conversation.item.input_audio_transcription.delta","item_id":"a","delta":"Hel"}""")
                ws.send("""{"type":"conversation.item.input_audio_transcription.delta","item_id":"a","delta":"lo"}""")
                ws.send("""{"type":"conversation.item.created","previous_item_id":"a","item":{"role":"assistant","id":"b"}}""")
                ws.send("""{"type":"response.text.delta","item_id":"b","response_id":"r","delta":"你"}""")
                ws.send("""{"type":"response.text.done","item_id":"b","response_id":"r","text":"你好"}""")
                ws.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"a","transcript":"Hello!"}""")
                ws.send("""{"type":"response.done","response":{"id":"r","status":"completed"}}""")
            }
        }
        client().stream(key, "zh", charge, audio(pcm, pcm)) { lines.add(it) }
        assertEquals(1, count.get())
        assertEquals(1, server.requestCount)
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("/api-ws/v1/realtime?model=qwen3.8-livetranslate-flash-realtime", request.path)
        assertEquals("Bearer $key", request.getHeader("Authorization"))
        assertEquals(listOf("session.update", "input_audio_buffer.append", "input_audio_buffer.append", "session.finish"),
            events.map { it.getString("type") })
        assertEquals(4, events.map { it.getString("event_id") }.distinct().size)
        val config = events.first().getJSONObject("session")
        assertEquals("""["audio"]""", config.getJSONArray("input_modalities").toString())
        assertEquals("""["text"]""", config.getJSONArray("output_modalities").toString())
        assertEquals("zh", config.getJSONObject("translation").getString("language"))
        val format = config.getJSONObject("audio").getJSONObject("input").getJSONObject("format")
        assertEquals("pcm", format.getString("type"))
        assertEquals(16000, format.getInt("sample_rate"))
        assertArrayEquals(pcm, Base64.getDecoder().decode(events.elementAt(1).getString("audio")))
        assertFalse(events.toString().contains(key))
        assertTrue(lines.any { !it.final && it.original == "Hello" && it.translation == "你" })
        assertEquals(LiveLine("a", "Hello!", "你好", true), lines.single { it.final })
    }

    @Test fun interleavedResultsUseExplicitLinksAndRedactSecrets() = runBlocking {
        session { ws, type ->
            if (type == "session.finish") {
                ws.send("""{"type":"response.text.done","item_id":"x","text":"one"}""")
                ws.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"b","transcript":"二"}""")
                ws.send("""{"type":"conversation.item.created","item":{"role":"user","id":"b"}}""")
                ws.send("""{"type":"conversation.item.created","previous_item_id":"a","item":{"role":"assistant","id":"x"}}""")
                ws.send("""{"type":"conversation.item.created","previous_item_id":"b","item":{"role":"assistant","id":"y"}}""")
                ws.send("""{"type":"response.text.done","item_id":"y","text":"two"}""")
                ws.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"a","transcript":"一$key"}""")
                ws.send("""{"type":"response.text.done","item_id":"x","text":"duplicate"}""")
            }
        }
        client().stream(key, "en", charge, audio(pcm)) { lines.add(it) }
        assertEquals(listOf(LiveLine("b", "二", "two", true), LiveLine("a", "一…", "one", true)),
            lines.filter { it.final })
        assertFalse(lines.any { it.original.contains(key) || it.translation.contains(key) })
    }

    @Test fun emptyInputAndOddBytesDoNotCharge() = runBlocking {
        session()
        client().stream(key, "ja", charge, audio()) {}
        session()
        failure { client().stream(key, "ja", charge, audio(ByteArray(3))) {} }
        assertFalse(events.any { it.getString("type") == "input_audio_buffer.append" })
        assertEquals(0, count.get())
    }

    @Test fun failedUpgradeNeverRetriesOrCharges() = runBlocking {
        for (code in listOf(401, 403, 429, 503)) {
            server.enqueue(MockResponse().setResponseCode(code).setHeader("Retry-After", "0").setBody("PRIVATE$key"))
            failure { client().stream(key, "zh", charge, audio(pcm)) {} }
        }
        assertEquals(4, server.requestCount)
        assertEquals(0, count.get())
    }

    @Test fun refusalPropagatesWithoutSendingPcm() = runBlocking {
        session()
        val refused = IllegalStateException("今天的 AI 次数已用完")
        try {
            client().stream(key, "zh", RequestCharge { throw refused }, audio(pcm)) {}
            fail("Expected quota refusal")
        } catch (e: IllegalStateException) { assertEquals(refused.message, e.message) }
        assertEquals(listOf("session.update"), events.map { it.getString("type") })
    }

    @Test fun cancellationDuringReservationRefundsOnlyUnsentAudio() = runBlocking {
        session()
        val started = CompletableDeferred<Unit>()
        val pending = CountDownLatch(1)
        val delayed = object : RequestCharge {
            override fun reserve() {
                charge.reserve()
                started.complete(Unit)
                pending.await(5, TimeUnit.SECONDS)
            }
            override fun abandonUnsent() = charge.abandonUnsent()
        }
        val job = launch { client().stream(key, "zh", delayed, audio(pcm)) {} }
        try {
            withTimeout(4000) { started.await() }
            job.cancel()
        } finally { pending.countDown() }
        job.join()
        assertEquals(0, count.get())
        assertEquals(listOf("session.update"), events.map { it.getString("type") })
    }

    @Test fun cancelAfterFirstFrameKeepsCharge() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        session { _, type -> if (type == "input_audio_buffer.append") sent.complete(Unit) }
        val channel = Channel<ByteArray>(1)
        channel.trySend(pcm)
        val job = launch { client().stream(key, "zh", charge, channel) {} }
        withTimeout(4000) { sent.await() }
        job.cancelAndJoin()
        channel.close()
        assertEquals(1, count.get())
        assertEquals(1, server.requestCount)
    }

    @Test fun malformedAndFailedRepliesNeverRevealPayloadOrReissue() = runBlocking {
        for (message in listOf("PRIVATE$key", """{"type":"error","error":{"message":"PRIVATE$key"}}""",
            """{"type":"response.done","response":{"status":"cancelled","id":"r"}}""")) {
            session(false) { ws, type -> if (type == "session.finish") ws.send(message) }
            failure { client().stream(key, "zh", charge, audio(pcm)) { lines.add(it) } }
        }
        assertEquals(3, server.requestCount)
        assertEquals(3, count.get())
        assertTrue(lines.isEmpty())
    }

    @Test fun missingFinishTimesOutWithoutRefund() = runBlocking {
        session(false)
        val message = failure { client(900).stream(key, "zh", charge, audio(pcm)) {} }
        assertTrue(message.contains("超时"))
        assertEquals(1, count.get())
    }

    @Test fun rejectsRemoteOverridesAndUnknownTarget() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) { LiveTranslate("https://example.org".toHttpUrl()) }
        try {
            client().stream(key, "invalid", charge, audio(pcm)) {}
            fail("Expected target rejection")
        } catch (_: IllegalArgumentException) { }
        assertEquals(0, server.requestCount)
    }
}
