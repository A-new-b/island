package app.island.plus

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

internal enum class CaptionAction { TRANSLATE, SUMMARY, SPEECH, LIVE }

internal data class CaptionRequest(val action: CaptionAction, val calls: Int, val note: String, val start: Long = 0)

internal object CaptionPlan {
    const val STEP = 15_000L
    fun segments(duration: Long, start: Long, left: Int): Int =
        ((duration - start).coerceAtLeast(0).let { (it + STEP - 1) / STEP }).coerceIn(0, left.coerceIn(0, 12).toLong()).toInt()

    fun merge(rows: List<CaptionCue>, cue: CaptionCue): List<CaptionCue> =
        (rows.filter { it.endMs <= cue.startMs || it.startMs >= cue.endMs } + cue).sortedBy { it.startMs }

    fun shifted(rows: List<CaptionCue>, offset: Long): List<CaptionCue> =
        if (offset == 0L) rows else rows.mapNotNull {
            if (it.endMs + offset <= 0) null
            else it.copy(startMs = maxOf(0, it.startMs + offset), endMs = it.endMs + offset)
        }.also { require(it.isNotEmpty()) { "全部字幕已移到开头之前，请调回时间" } }

    fun sample() = listOf(
        CaptionCue(0, 4800, "Look for the light on the water.", "先找水面上的亮光。"),
        CaptionCue(4800, 9500, "Keep the horizon level.", "让地平线保持水平。"),
        CaptionCue(9500, 15000, "Wait for a boat to enter the frame.", "等一艘船驶入画面。")
    )
}

internal class CaptionController(private val app: Application, private val scope: CoroutineScope) {
    var visible by mutableStateOf(false)
    var media by mutableStateOf<Uri?>(null)
    var info by mutableStateOf<VideoInfo?>(null)
    var cues by mutableStateOf(emptyList<CaptionCue>())
    var position by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var display by mutableStateOf(CaptionDisplay.BOTH)
    var offsetMs by mutableLongStateOf(0L)
    var seekToken by mutableIntStateOf(0)
    var target by mutableStateOf("中文")
    var translatedTo by mutableStateOf("")
    var summary by mutableStateOf("")
    var message by mutableStateOf("")
    var job by mutableStateOf<Job?>(null)
    var live by mutableStateOf(false)
    var away = false
    var work by mutableStateOf<Pair<Work, Anchor>?>(null)
    var channel by mutableStateOf("B站")
    var request by mutableStateOf<CaptionRequest?>(null)
    var demo by mutableStateOf(false)
    var exportSrt = true
    val busy get() = job != null || live
    val duration get() = info?.durationMs?.takeIf { it > 0 } ?: cueEnd + offsetMs.coerceAtLeast(0)
    private val cueEnd by derivedStateOf { cues.maxOfOrNull { it.endMs } ?: 0L }

    fun seek(ms: Long) {
        position = ms.coerceIn(0L, duration)
        seekToken++
    }

    private fun replace(rows: List<CaptionCue>, language: String = "") {
        cues = CaptionFile.timeline(rows)
        display = CaptionDisplay.BOTH
        translatedTo = language
        summary = ""
        offsetMs = 0
        demo = false
        playing = false
        seek(0)
    }

    fun clear() {
        if (busy) return
        media = null
        info = null
        request = null
        message = ""
        work = null
        replace(emptyList())
    }

    fun sample() {
        clear()
        replace(CaptionPlan.sample(), "中文")
        demo = true
        summary = "练习摘要 · 拍水面时找亮光、摆平地平线，等船入画。"
        message = "内置双语练习，未调用 AI。按住字幕拖动，点下方句子可跳转。"
    }

    fun finishLive(status: String, lines: List<CaptionCue>) {
        away = false
        live = false
        if (lines.isNotEmpty()) {
            media = null
            info = null
            replace(lines, target)
        }
        message = status
    }

    fun stop() {
        playing = false
        job?.cancel()
        if (live && android.os.Build.VERSION.SDK_INT >= 29) LiveCaptionService.stop(app)
    }

    private fun runTask(status: String, remote: Boolean = false, block: suspend () -> Unit) {
        if (busy) return
        playing = false
        message = status
        job = scope.launch(start = CoroutineStart.LAZY) {
            try { block() }
            catch (_: CancellationException) { message = "已停止，已发送的请求可能计费" }
            catch (e: Exception) {
                message = when {
                    (remote && e is java.io.IOException) || e is IllegalArgumentException || e is IllegalStateException ->
                        e.message?.take(140) ?: "处理失败，请检查文件和设置"
                    else -> "无法读写该文件，请检查本地文件和可用空间"
                }
            } finally { job = null }
        }
        job?.start()
    }

    fun choose(uri: Uri, video: Boolean) = runTask("正在本机读取…") {
        require(uri.scheme == "content") { "请选择本机文件" }
        if (video) {
            val details = withContext(Dispatchers.IO) { VideoTracks.inspect(app, uri) }
            media = uri
            info = details
            replace(emptyList())
            message = if (details.subtitleLanguages.isEmpty()) "没有可提取的文字轨，可添加字幕文件或识别语音。"
                else "找到了文字轨，点下方「提取」即可添加字幕。"
        } else {
            val rows = withContext(Dispatchers.IO) {
                val out = ByteArrayOutputStream()
                app.contentResolver.openInputStream(uri)?.use { source ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        ensureActive()
                        val n = source.read(buffer)
                        if (n < 0) break
                        require(out.size() + n <= CaptionFile.MAX_BYTES) { "请选择 2 MB 以内的字幕" }
                        out.write(buffer, 0, n)
                    }
                }
                CaptionFile.parse(out.toByteArray())
            }
            replace(rows)
            message = "已添加 ${rows.size} 条字幕，可播放或翻译。"
        }
    }

    fun extract(index: Int) = runTask("正在提取文字轨…") {
        val uri = media ?: return@runTask
        val rows = withContext(Dispatchers.IO) { VideoTracks.extract(app, uri, index) }
        replace(rows)
        message = "已在本机提取 ${rows.size} 条字幕。"
    }

    fun export(uri: Uri) = runTask("正在保存…") {
        require(uri.scheme == "content") { "请重新选择保存位置" }
        val rows = cues
        val style = display
        val shift = offsetMs
        val srt = exportSrt
        withContext(Dispatchers.IO) {
            val data = if (srt) CaptionFile.toSrt(CaptionPlan.shifted(rows, shift), style)
                else CaptionFile.plainText(rows, style)
            app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(data.toByteArray()) }
                ?: throw java.io.IOException()
        }
        message = "已按当前显示方式导出。"
    }

    private fun remaining(): List<CaptionCue> =
        if (translatedTo == target) cues.filter { it.translation.isBlank() } else cues

    fun ask(action: CaptionAction, vm: IslandViewModel) {
        if (busy) return
        playing = false
        val left = (vm.state.limit - vm.used).coerceAtLeast(0)
        val audio = action == CaptionAction.LIVE || action == CaptionAction.SPEECH
        if (if (audio) vm.captionKey() == null else vm.session() == null) {
            message = if (audio) "语音服务需北京百炼。先在 AI 设置启用百炼，再切回常用模型。"
                else "请在「AI 设置」启用常用模型。没有密钥也能练习和提取文字轨。"
            return
        }
        if (left == 0) { message = "今天的 AI 次数已用完"; return }
        request = when (action) {
            CaptionAction.SUMMARY -> {
                if (!CaptionAI.canSummarize(cues)) { message = "单次总结最多 24,000 字，请先拆分字幕。"; return }
                CaptionRequest(action, 1, "发送当前 ${cues.size} 条字幕的原文，仅据此生成中文总结，不分析画面。")
            }
            CaptionAction.TRANSLATE -> {
                val batches = try { CaptionAI.batches(remaining()) } catch (_: Exception) {
                    message = "请拆分过长的字幕再试"; return
                }
                if (batches.isEmpty()) { message = "已有完整的${target}译文"; return }
                val part = batches.take(left)
                CaptionRequest(action, part.size, "将 ${part.sumOf { it.size }} 条字幕原文译为${target}，共 ${batches.size} 批，本次处理 ${part.size} 批。换语言会替换旧译文。")
            }
            CaptionAction.SPEECH -> {
                val count = CaptionPlan.segments(duration, position, left)
                if (count == 0) { message = "请先把进度条拖到有声音的位置"; return }
                CaptionRequest(action, count, "从当前进度起，发送最多 ${(minOf(count * CaptionPlan.STEP, duration - position) + 999) / 1000} 秒音频。每 15 秒左右返回一段文字，时间为估计值。会替换重叠字幕。", position)
            }
            CaptionAction.LIVE -> CaptionRequest(action, 1,
                "只发送「${channel}」允许采集的播放声音，实时翻译成${target}。包括切换视频后的声音。系统会请求录音和屏幕共享权限，不采集麦克风或画面。最长 10 分钟，回岛或点停止即结束。请先导出要保留的字幕。")
        }
    }

    fun execute(r: CaptionRequest, vm: IslandViewModel) {
        val session = vm.session()
        val key = (if (r.action == CaptionAction.SPEECH) vm.captionKey() else session?.key) ?: return
        runTask("正在处理…", true) {
            when (r.action) {
                CaptionAction.SUMMARY -> {
                    summary = CaptionAI.summarize(key, vm.captionCharge(), cues, session)
                    message = "已根据字幕生成总结，请对照原文。"
                }
                CaptionAction.TRANSLATE -> {
                    val old = cues
                    val indices = old.indices.filter { target != translatedTo || old[it].translation.isBlank() }
                    val result = old.map { if (translatedTo == target) it else it.copy(translation = "") }.toMutableList()
                    var cursor = 0
                    CaptionAI.batches(remaining()).take(r.calls).forEachIndexed { i, rows ->
                        currentCoroutineContext().ensureActive()
                        message = "翻译第 ${i+1} / ${r.calls} 批…"
                        val batch = CaptionAI.translate(key, vm.captionCharge(), rows, target, session)
                        batch.forEach { result[indices[cursor++]] = it }
                        cues = CaptionFile.timeline(result.toList())
                        translatedTo = target
                        display = CaptionDisplay.BOTH
                    }
                    message = "已译 ${cues.count { it.translation.isNotEmpty() }} / ${cues.size} 条。未译部分显示原文。"
                }
                CaptionAction.SPEECH -> {
                    val uri = media ?: return@runTask
                    repeat(r.calls) { i ->
                        currentCoroutineContext().ensureActive()
                        val start = r.start + i * CaptionPlan.STEP
                        val length = minOf(CaptionPlan.STEP, duration - start)
                        message = "识别第 ${i+1} / ${r.calls} 段…"
                        val pcm = VideoTracks.audio(app, uri, start, length)
                        if (pcm.any { it != 0.toByte() }) {
                            val charge = vm.captionCharge()
                            val text = try {
                                withContext(Dispatchers.IO) { CaptionAI.transcribe(key, charge, pcm) }
                            } finally { pcm.fill(0) }
                            if (text.isNotBlank()) {
                                cues = CaptionFile.timeline(CaptionPlan.merge(cues, CaptionCue(start, start + length, text)))
                                summary = ""
                                offsetMs = 0
                            }
                        }
                        seek(start + length)
                    }
                    message = if (position < duration) "本段已处理，可继续识别下一段。" else "已到结尾。点下方句子回看，或翻译字幕。"
                }
                CaptionAction.LIVE -> Unit
            }
        }
    }
}
