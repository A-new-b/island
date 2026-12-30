package app.island.plus

import android.content.ContentResolver
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

data class VideoInfo(
    val durationMs: Long,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val subtitleLanguages: List<String>
)

private const val SUBTITLE_HELP = "请导入 SRT/VTT 字幕，或开始语音识别"
private const val PROTECTED = "不支持受保护的媒体，请选择有权使用的普通本地文件"
private const val BAD_AUDIO = "无法解码这段音频，请换用常见的 AAC 或 PCM 音轨"
private const val NO_AUDIO = "所选时段没有可读取的音频，请调整起始时间"
private class MediaProblem(message: String) : IllegalArgumentException(message)
private fun failMedia(message: String): Nothing = throw MediaProblem(message)

/** Only a picker-granted local descriptor is passed to the extractor. No URI/path fallback. */
object VideoTracks {
    internal fun isTimedText(mime: String) =
        mime == "text/3gpp-tt" || mime == "text/3gpp" || mime == "application/x-quicktime-tx3g"

    private data class Track(val index: Int, val format: MediaFormat, val mime: String) {
        val durationMs: Long get() = if (format.containsKey(MediaFormat.KEY_DURATION))
            (format.getLong(MediaFormat.KEY_DURATION) / 1_000).coerceAtLeast(0) else 0
        val tx3g get() = isTimedText(mime)
        val vtt get() = mime == MediaFormat.MIMETYPE_TEXT_VTT || mime == "application/x-mp4-vtt"
    }

    private class Tracks(all: List<Track>) {
        val video = all.firstOrNull { it.mime.startsWith("video/") }
        val audio = all.firstOrNull { it.mime.startsWith("audio/") }
        val captions = all.filter { it.tx3g || it.vtt }.sortedBy { !it.tx3g }
        val durationMs = all.filter { it.mime.startsWith("audio/") || it.mime.startsWith("video/") }
            .maxOfOrNull { it.durationMs } ?: 0
    }

    private fun <T> read(
        context: Context, uri: Uri, error: String, block: (MediaExtractor, Tracks) -> T
    ): T {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank())
            failMedia("请通过文件选择器选择本地视频或音频")
        try {
            val extractor = MediaExtractor()
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { file ->
                    if (file.parcelFileDescriptor.statSize < 0) failMedia("请先将文件保存到手机，再从本地选择")
                    extractor.setDataSource(file)
                } ?: failMedia("无法打开文件，请重新选择")
                if (extractor.trackCount !in 1..128) failMedia("无法识别媒体轨道，请换一个本地文件")
                if (extractor.drmInitData != null) failMedia(PROTECTED)
                val tracks = Tracks(List(extractor.trackCount) { i ->
                    val format = extractor.getTrackFormat(i)
                    if (format.containsKey("crypto-key")) failMedia(PROTECTED)
                    Track(i, format, format.getString(MediaFormat.KEY_MIME).orEmpty().lowercase())
                })
                if (tracks.video == null && tracks.audio == null) failMedia("请选择含有画面或声音的媒体文件")
                return block(extractor, tracks)
            } finally {
                extractor.release()
            }
        } catch (e: CancellationException) { throw e }
        catch (e: MediaProblem) { throw e }
        catch (_: SecurityException) { failMedia("读取授权已失效，请重新选择文件") }
        catch (_: Exception) { failMedia(error) }
    }

    /** Blocking. Call from an IO dispatcher. A duration of zero means unknown. */
    fun inspect(context: Context, uri: Uri): VideoInfo =
        read(context, uri, "无法读取媒体信息，请选择手机上的普通视频或音频") { _, tracks ->
            VideoInfo(tracks.durationMs, tracks.video != null, tracks.audio != null,
                tracks.captions.mapIndexed { index, track ->
                    track.format.getString(MediaFormat.KEY_LANGUAGE)?.trim()?.take(32)
                        ?.takeUnless { it.isBlank() || it == "und" || it.any(Char::isISOControl) }
                        ?: "字幕轨 " + (index + 1)
                })
        }

    private fun MediaExtractor.checkSample() {
        if (sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) failMedia(PROTECTED)
    }

    /** Blocking. The language index is relative to inspect().subtitleLanguages, not the container. */
    fun extract(context: Context, uri: Uri, languageIndex: Int = 0): List<CaptionCue> =
        read(context, uri, "无法读取内嵌文字字幕，$SUBTITLE_HELP") { source, tracks ->
            val track = tracks.captions.getOrNull(languageIndex)
                ?: failMedia("未找到可读取的内嵌文字字幕，$SUBTITLE_HELP")
            source.selectTrack(track.index)
            val packet = ByteBuffer.allocateDirect(128 * 1024)
            val timeline = EmbeddedText()
            while (source.sampleTrackIndex >= 0) {
                if (Thread.currentThread().isInterrupted) throw CancellationException("已取消提取字幕")
                source.checkSample()
                packet.clear()
                val size = source.readSampleData(packet, 0)
                if (size < 0) break
                packet.limit(size)
                packet.position(0)
                timeline.add((source.sampleTime / 1_000).coerceAtLeast(0), packet, track.tx3g)
                if (!source.advance()) break
            }
            timeline.finish(track.durationMs.takeIf { it > 0 } ?: tracks.durationMs)
        }

    /** Up to 25 seconds of raw 16 kHz mono signed PCM16LE. No temporary file or upload. */
    suspend fun audio(context: Context, uri: Uri, startMs: Long, durationMs: Long): ByteArray {
        if (durationMs !in 1..25_000L || startMs !in 0..(Long.MAX_VALUE / 1_000 - durationMs))
            failMedia("请指定非负的起始时间和不超过 25 秒的片段")
        return withTimeoutOrNull(25_000L) {
            val job = currentCoroutineContext()
            runInterruptible(Dispatchers.IO) {
                read(context, uri, BAD_AUDIO) { source, tracks ->
                    job.ensureActive()
                    val track = tracks.audio ?: failMedia("文件没有音轨，请导入 SRT/VTT 字幕")
                    // Preserve a delayed audio entry relative to picture, even after a seek.
                    val pictureStart = tracks.video?.let {
                        source.selectTrack(it.index)
                        val time = source.sampleTime
                        source.unselectTrack(it.index)
                        time.coerceAtLeast(0)
                    }
                    source.selectTrack(track.index)
                    if (source.sampleTrackIndex < 0) failMedia(NO_AUDIO)
                    val audioStart = source.sampleTime.coerceAtLeast(0)
                    val origin = minOf(pictureStart ?: audioStart, audioStart)
                    if (origin > Long.MAX_VALUE - (startMs + durationMs) * 1_000) failMedia(NO_AUDIO)
                    val startUs = origin + startMs * 1_000
                    val clip = ClipPcm(startUs, durationMs.toInt())
                    // Give compressed frames a short preroll; clip decoded frames by presentation time.
                    if (startUs - audioStart > 500_000L)
                        source.seekTo(startUs - 500_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    if (track.mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                        val buffer = ByteBuffer.allocateDirect(512 * 1024)
                        val layout = Layout(track.format)
                        while (source.sampleTrackIndex >= 0 && source.sampleTime < clip.endUs) {
                            job.ensureActive()
                            source.checkSample()
                            buffer.clear()
                            val n = source.readSampleData(buffer, 0)
                            if (n < 0) break
                            buffer.limit(n)
                            buffer.position(0)
                            layout.consume(clip, source.sampleTime, buffer)
                            if (!source.advance()) break
                        }
                    } else decode(track, source, clip) { job.ensureActive() }
                    job.ensureActive()
                    clip.finish()
                }
            }
        } ?: failMedia("音频读取超时，请缩短片段或换一个本地文件")
    }

    private class Layout(format: MediaFormat) {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT

        fun consume(clip: ClipPcm, timeUs: Long, data: ByteBuffer) =
            clip.consume(timeUs, data, rate, channels, encoding)
    }

    private fun decode(track: Track, source: MediaExtractor, clip: ClipPcm, checkActive: () -> Unit) {
        val codec = MediaCodec.createDecoderByType(track.mime)
        try {
            codec.configure(track.format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var layout: Layout? = null
            while (true) {
                checkActive()
                val input = if (inputEnded) -1 else codec.dequeueInputBuffer(2_000)
                if (input >= 0) {
                    val timeUs = source.sampleTime
                    var size = -1
                    var flags = 0
                    if (source.sampleTrackIndex >= 0 && timeUs < clip.endUs) {
                        source.checkSample()
                        val buffer = codec.getInputBuffer(input) ?: failMedia(BAD_AUDIO)
                        buffer.clear()
                        size = source.readSampleData(buffer, 0)
                        if (source.sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0)
                            flags = MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                    }
                    if (size < 0) {
                        codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        codec.queueInputBuffer(input, 0, size, timeUs, flags)
                        source.advance()
                    }
                }
                val output = codec.dequeueOutputBuffer(info, if (input < 0) 5_000L else 0L)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) layout = Layout(codec.outputFormat)
                if (output < 0) continue
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val pcm = codec.getOutputBuffer(output) ?: failMedia(BAD_AUDIO)
                        pcm.limit(info.offset + info.size)
                        pcm.position(info.offset)
                        val format = layout ?: Layout(codec.getOutputFormat(output)).also { layout = it }
                        format.consume(clip, info.presentationTimeUs, pcm)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } finally {
                    codec.releaseOutputBuffer(output, false)
                }
            }
        } finally {
            codec.release()
        }
    }
}

/** Embedded text samples carry start timestamps. A blank sample ends the previous cue. */
internal class EmbeddedText {
    private data class Packet(val start: Long, val text: String)
    private val packets = ArrayList<Packet>()
    private var bytes = 0
    private var count = 0

    fun add(timeMs: Long, data: ByteBuffer, tx3g: Boolean) {
        if (data.remaining() > CaptionFile.MAX_BYTES - bytes || packets.size >= CaptionFile.MAX_CUES * 3)
            failMedia("内嵌字幕过大，请分段导入 SRT/VTT 字幕")
        bytes += data.remaining()
        if (timeMs !in 0L until 3_599_999_999L) failMedia("内嵌字幕的时间超出范围，$SUBTITLE_HELP")
        val packet = data.slice().order(ByteOrder.BIG_ENDIAN)
        val raw = when {
            !packet.hasRemaining() -> ""
            tx3g -> {
                if (packet.remaining() < 2) malformed()
                // The length counts bytes, not characters. Ignore optional trailing style records.
                val n = packet.short.toInt() and 0xffff
                if (n > packet.remaining()) malformed()
                packet.limit(packet.position() + n)
                val bom = if (n >= 2) packet.getShort(packet.position()).toInt() and 0xffff else 0
                val charset = if (bom == 0xfeff || bom == 0xfffe) Charsets.UTF_16 else Charsets.UTF_8
                charset.newDecoder().decode(packet).toString()
            }
            else -> vtt(packet)
        }
        if ('\u0000' in raw) malformed()
        val text = raw.removePrefix("\uFEFF").lineSequence().map { line ->
            if (tx3g) line else CaptionFile.clean(line)
        }.flatMap { it.lineSequence() }.map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n")
        if (text.length > CaptionFile.MAX_CUE_CHARS || text.count { it == '\n' } >= 32)
            failMedia("单条内嵌字幕超过 32 行或 2,000 字，请拆分字幕")
        if (text.isNotEmpty() && ++count > CaptionFile.MAX_CUES)
            failMedia("内嵌字幕超过 10,000 条，请分段导入")
        packets += Packet(timeMs, text)
    }

    fun finish(durationMs: Long): List<CaptionCue> {
        if (count == 0) failMedia("未找到可读取的字幕正文，$SUBTITLE_HELP")
        packets.sortBy { it.start }
        val cues = ArrayList<CaptionCue>(count)
        var first = 0
        while (first < packets.size) {
            val start = packets[first].start
            var next = first + 1
            while (next < packets.size && packets[next].start == start) next++
            val end = packets.getOrNull(next)?.start ?: durationMs.takeIf { it > start } ?: (start + 3_000)
            for (i in first until next) {
                val text = packets[i].text
                if (text.isNotEmpty()) cues += CaptionCue(start, minOf(end, 3_599_999_999L), text)
            }
            first = next
        }
        return cues
    }

    private fun malformed(): Nothing = failMedia("无法解析内嵌字幕，$SUBTITLE_HELP")

    private fun vtt(data: ByteBuffer): String {
        // ISO BMFF WebVTT stores one or more vttc/payl boxes or a vtte (clear) box.
        val type = if (data.remaining() >= 8) data.getInt(4) else 0
        if (type == 0x76747463 || type == 0x76747465) {
            return buildString {
                boxes(data) { box, cue ->
                    if (box == 0x76747463) boxes(cue) { key, field ->
                        if (key == 0x7061796c) {
                            if (isNotEmpty()) append('\n')
                            append(Charsets.UTF_8.newDecoder().decode(field))
                        }
                    }
                }
            }
        }
        // Plain text/vtt samples can have a WebM cue identifier and settings before the payload.
        val text = Charsets.UTF_8.newDecoder().decode(data).toString()
            .replace("\r\n", "\n").replace('\r', '\n')
        if ("-->" in text || text.startsWith("WEBVTT")) malformed()
        val lines = text.split('\n', limit = 3)
        if (lines.size == 3 && (lines[1].isBlank() || lines[1].startsWith("align:") ||
                lines[1].startsWith("line:") || lines[1].startsWith("position:") ||
                lines[1].startsWith("size:") || lines[1].startsWith("vertical:"))) return lines[2]
        return text
    }

    private inline fun boxes(data: ByteBuffer, read: (Int, ByteBuffer) -> Unit) {
        while (data.hasRemaining()) {
            if (data.remaining() < 8) malformed()
            val size = data.int
            val type = data.int
            if (size < 8 || size - 8 > data.remaining()) malformed()
            val payload = data.slice()
            payload.limit(size - 8)
            read(type, payload)
            data.position(data.position() + size - 8)
        }
    }
}

/**
 * Streaming box-filter resampler. Measure a source frame as 16,000 units and a target
 * sample as [rate] units. Carry unfinished bins across decoder buffers to avoid drift.
 */
internal class ClipPcm(private val startUs: Long, durationMs: Int) {
    val endUs = startUs + durationMs * 1_000L
    private val pcm = ByteArray(durationMs * 32)
    private var nextFrame: Long? = null
    private var sampleRate = 0
    private var bin = -1
    private var sum = 0L
    private var weight = 0

    fun consume(timeUs: Long, data: ByteBuffer, rate: Int, channels: Int, encoding: Int) {
        if (timeUs >= endUs || !data.hasRemaining()) return
        if (rate !in 4_000..384_000 || channels !in 1..32 || sampleRate != 0 && sampleRate != rate)
            failMedia(BAD_AUDIO)
        sampleRate = rate
        val bytes = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> failMedia(BAD_AUDIO)
        }
        val frameBytes = channels * bytes
        if (data.remaining() % frameBytes != 0) failMedia(BAD_AUDIO)
        data.order(ByteOrder.LITTLE_ENDIAN)
        // Container timestamps may be rounded to whole milliseconds. Snap small jitter only.
        var frame = ((timeUs.toDouble() - startUs) * rate / 1_000_000.0).roundToLong()
        nextFrame?.let { if (frame < it || frame - it < rate / 1000) frame = it }
        val frames = data.remaining() / frameBytes
        nextFrame = frame + frames
        if (frame <= -frames.toLong()) return
        if (frame < 0) {
            data.position(data.position() - frame.toInt() * frameBytes)
            frame = 0
        }
        var position = frame * 16_000L
        while (data.hasRemaining()) {
            var mono = 0
            repeat(channels) {
                mono += when (encoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> data.short.toInt()
                    AudioFormat.ENCODING_PCM_FLOAT -> {
                        val value = data.float
                        if (value.isFinite()) (value.coerceIn(-1f, 1f) * 32768f).roundToInt().coerceAtMost(32767) else 0
                    }
                    else -> ((data.get().toInt() and 255) - 128) shl 8
                }
            }
            mono /= channels
            var left = 16_000
            while (left > 0) {
                val index = (position / rate).toInt()
                if (index >= pcm.size / 2) return
                if (index != bin) {
                    flush()
                    bin = index
                }
                val part = minOf(left, rate - (position % rate).toInt())
                sum += part.toLong() * mono
                weight += part
                left -= part
                position += part
            }
        }
    }

    private fun flush() {
        if (weight == 0) return
        val sample = (sum / weight).toInt()
        pcm[bin * 2] = sample.toByte()
        pcm[bin * 2 + 1] = (sample shr 8).toByte()
        sum = 0
        weight = 0
    }

    fun finish(): ByteArray {
        if (bin < 0) failMedia(NO_AUDIO)
        flush()
        val size = (bin + 1) * 2
        return if (size == pcm.size) pcm else pcm.copyOf(size)
    }
}
