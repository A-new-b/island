package app.island.plus

import java.io.IOException
import java.net.Proxy
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Replace the previous preview for this id. Only final lines belong in a transcript. */
internal data class LiveLine(val id: String, val original: String, val translation: String, val final: Boolean) {
    override fun toString() = "LiveLine(final=$final)"
}

/** One explicitly started, audio-only Qwen LiveTranslate 3.8 session. */
internal class LiveTranslate(
    endpoint: HttpUrl = BEIJING,
    private val timeoutMillis: Long = 15_000
) {
    init {
        require(endpoint == BEIJING || (endpoint.host in setOf("localhost", "127.0.0.1", "::1") &&
            endpoint.username.isEmpty() && endpoint.password.isEmpty() && endpoint.query == null &&
            endpoint.fragment == null)) { "实时字幕仅支持北京地域" }
        require(timeoutMillis > 0)
    }

    private val url = endpoint.newBuilder().addQueryParameter("model", MODEL).build()

    /** Caller owns the PCM source. Closing it drains the last sentence; cancelling stops immediately. */
    suspend fun stream(
        key: String, target: String, charge: RequestCharge, audio: ReceiveChannel<ByteArray>,
        onText: (LiveLine) -> Unit
    ) {
        val token = key.trim()
        require(token.isNotEmpty() && token.length <= 512 && token.all { it.code in 33..126 }) {
            "请检查北京地域的百炼密钥"
        }
        require(target in LANGUAGES) { "请更换字幕目标语言" }
        currentCoroutineContext().ensureActive()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        val client = HTTP.newBuilder().cookieJar(SingleUpgrade()).apply {
            if (url.host != BEIJING.host) proxy(Proxy.NO_PROXY)
        }.build()
        val inbox = Inbox()
        val socket = client.newWebSocket(request, inbox)
        val captions = Captions(token, onText)
        var sequence = 0L
        var started = false
        var end = false
        fun encode(type: String, payload: JSONObject = JSONObject()) =
            payload.put("type", type).put("event_id", "evt_" + ++sequence).toString()
        fun send(message: String) {
            if (socket.queueSize() > 128 * 1024) throw IOException("网络跟不上音频，已停止实时字幕")
            if (inbox.stopped || !socket.send(message)) throw disconnected()
        }
        try {
            bounded {
                if (decode(inbox.events.receive()).getString("type") != "session.created") throw invalid()
                send(encode("session.update", configuration(target)))
                val updated = decode(inbox.events.receive())
                if (updated.getString("type") != "session.updated") throw invalid()
            }
            var inputClosed = false
            while (!inputClosed) {
                currentCoroutineContext().ensureActive()
                bounded {
                    select<Unit> {
                        inbox.events.onReceive { captions.update(decode(it)) }
                        audio.onReceiveCatching { input ->
                            if (input.exceptionOrNull() != null) throw IOException("音频采集中断，请重新开启字幕")
                            val pcm = input.getOrNull()
                            if (pcm == null) {
                                inputClosed = true
                            } else {
                                if (pcm.size !in 2..3200 || pcm.size % 2 != 0) throw IOException("实时字幕音频格式不正确")
                                val message = encode("input_audio_buffer.append",
                                    JSONObject().put("audio", Base64.getEncoder().encodeToString(pcm)))
                                if (started) send(message) else withContext(Dispatchers.IO) {
                                    // Only a successfully enqueued first audio frame commits this session.
                                    // The quota write can block. Check cancellation again before enqueueing.
                                    charge.reserve()
                                    try {
                                        currentCoroutineContext().ensureActive()
                                        send(message)
                                        started = true
                                    } finally {
                                        if (!started) charge.abandonUnsent()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            send(encode("session.finish"))
            bounded {
                while (true) {
                    val event = decode(inbox.events.receive())
                    if (event.getString("type") == "session.finished") break
                    captions.update(event)
                }
            }
            captions.finish()
            end = true
        } finally {
            inbox.events.cancel()
            if (end) socket.close(1000, null) else socket.cancel()
        }
    }

    private suspend fun bounded(block: suspend () -> Unit) {
        withTimeoutOrNull(timeoutMillis) { block() } ?: throw IOException("实时字幕响应超时，请检查网络后重试")
    }

    private fun configuration(target: String): JSONObject {
        val format = JSONObject().put("type", "pcm").put("sample_rate", 16000)
        val session = JSONObject().put("input_modalities", JSONArray().put("audio"))
            .put("output_modalities", JSONArray().put("text"))
            .put("audio", JSONObject().put("input", JSONObject().put("format", format)))
            .put("translation", JSONObject().put("language", target))
        return JSONObject().put("session", session)
    }

    private fun decode(raw: String): JSONObject {
        val data = try {
            val json = JSONTokener(raw)
            val value = json.nextValue() as? JSONObject ?: throw invalid()
            if (json.nextClean() != '\u0000') throw invalid()
            value
        } catch (_: Exception) {
            throw invalid()
        }
        when (data.opt("type") as? String) {
            null, "" -> throw invalid()
            "error" -> throw IOException("百炼实时翻译失败，请检查密钥、模型权限和额度")
            "conversation.item.input_audio_transcription.failed" -> throw IOException("音频识别失败，请检查播放声音")
        }
        return data
    }

    // WebSocket upgrades skip OkHttp network interceptors. Its bridge calls loadForRequest
    // for each HTTP attempt, including a 503 with Retry-After: 0. Never replay the upgrade.
    private class SingleUpgrade : CookieJar {
        private var attempted = false
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (attempted) throw disconnected()
            attempted = true
            return emptyList()
        }
    }

    private class Inbox : WebSocketListener() {
        val events = Channel<String>(64)
        @Volatile var stopped = false
            private set

        private fun fail(error: IOException) {
            stopped = true
            events.close(error)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.length > 65_536 || events.trySend(text).isFailure) {
                fail(IOException("实时字幕数据过多，已停止接收"))
                webSocket.cancel()
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = fail(invalid())

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            fail(disconnected())
            webSocket.close(1000, null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(when (response?.code) {
                401 -> IOException("实时字幕密钥无效，请使用北京地域的百炼密钥")
                403 -> IOException("实时字幕访问被拒，请检查模型权限和余额")
                429 -> IOException("实时字幕调用受限，请稍后再试")
                else -> disconnected()
            })
        }
    }

    /** Server events for a pair can be interleaved with later sentences or arrive translation first. */
    private class Captions(private val token: String, private val emit: (LiveLine) -> Unit) {
        private class Part {
            var text = ""
            var done = false
            var response = ""
            fun update(value: String, complete: Boolean) {
                if (done) return
                text = if (complete) value else text + value
                if (text.length > 8_192) throw invalid()
                done = complete
            }
        }

        private val originals = mutableMapOf<String, Part>()
        private val translations = mutableMapOf<String, Part>()
        private val links = mutableMapOf<String, String>() // translation -> original
        private val confirmed = mutableSetOf<String>()
        private val retired = linkedSetOf<String>()

        private fun JSONObject.string(name: String) = opt(name) as? String ?: throw invalid()
        private fun JSONObject.id(name: String): String = string(name).also {
            if (it.isBlank() || it.length > 160 || it.any(Char::isISOControl) || PrivateText.suspect(it, token)) throw invalid()
        }

        fun update(event: JSONObject) {
            when (val type = event.string("type")) {
                "session.finished", "session.created", "session.updated" -> throw invalid()
                "conversation.item.created" -> {
                    val item = event.optJSONObject("item") ?: throw invalid()
                    if (item.optString("role") != "assistant") return
                    val out = item.id("id")
                    val source = event.id("previous_item_id")
                    if (out in retired || source in retired) return
                    if (out == source || (out in links && links[out] != source) ||
                        links.any { it.value == source && it.key != out }) throw invalid()
                    links[out] = source
                    if (out in translations) show(source)
                }
                "conversation.item.input_audio_transcription.delta",
                "conversation.item.input_audio_transcription.completed" -> {
                    val source = event.id("item_id")
                    if (source in retired) return
                    val done = type.endsWith(".completed")
                    originals.getOrPut(source, ::Part).update(event.string(if (done) "transcript" else "delta"), done)
                    show(source)
                }
                "response.text.delta", "response.text.done" -> {
                    val out = event.id("item_id")
                    if (out in retired) return
                    val part = translations.getOrPut(out, ::Part)
                    if (event.has("response_id")) part.response = event.id("response_id")
                    val done = type.endsWith(".done")
                    part.update(event.string(if (done) "text" else "delta"), done)
                    links[out]?.let(::show)
                }
                "response.done" -> {
                    val response = event.optJSONObject("response") ?: throw invalid()
                    if (response.optString("status") != "completed") throw IOException("本句翻译中断，实时字幕已停止")
                    val id = response.id("id")
                    val output = translations.filterValues { it.response == id }.keys
                    if (output.isNotEmpty()) confirmed.add(id)
                    output.forEach { links[it]?.let(::show) }
                }
            }
            if (originals.size + translations.size + links.size > 96) throw invalid()
        }

        private fun clean(text: String) = PrivateText.safe(text.replace(token, "…"))

        private fun show(source: String, ending: Boolean = false) {
            val out = links.entries.firstOrNull { it.value == source }?.key
            val a = originals[source]
            val b = out?.let { translations[it] }
            if (a?.text.isNullOrBlank() && b?.text.isNullOrBlank()) return
            // text.done may also be emitted on cancellation. Check response.done before publishing.
            val complete = a?.done == true && b?.done == true &&
                (ending || b.response.isEmpty() || b.response in confirmed)
            emit(LiveLine(source, clean(a?.text.orEmpty()), clean(b?.text.orEmpty()), complete))
            if (complete) {
                originals.remove(source)
                translations.remove(out)?.let { confirmed.remove(it.response) }
                links.remove(out)
                retired.add(source)
                retired.add(out)
                while (retired.size > 128) retired.remove(retired.first())
            }
        }

        fun finish() {
            originals.keys.toList().forEach { show(it, ending = true) }
            if ((originals.values + translations.values).any { it.text.isNotBlank() }) {
                throw IOException("没有收到完整的双语字幕，请检查网络或换一段内容")
            }
        }
    }

    private companion object {
        val BEIJING = "https://dashscope.aliyuncs.com/api-ws/v1/realtime".toHttpUrl()
        const val MODEL = "qwen3.8-livetranslate-flash-realtime"
        val LANGUAGES = ("zh en ar de fr es pt id it ko ru th vi ja tr hi ms nl ur nb sv da he fi pl is cs fil fa " +
            "yue el af ast be bg bn bs ca ceb et gl gu hr hu jv kk kn ky lv mk ml mr pa ro sk sl sw tg az uk").split(' ').toSet()
        val HTTP = OkHttpClient.Builder()
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS).writeTimeout(12, TimeUnit.SECONDS)
            .pingInterval(10, TimeUnit.SECONDS).build()
        fun invalid() = IOException("实时字幕返回的数据不完整，请稍后再试")
        fun disconnected() = IOException("无法连接百炼实时字幕或连接中断，请检查网络")
    }
}
