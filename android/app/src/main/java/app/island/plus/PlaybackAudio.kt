package app.island.plus

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import androidx.annotation.RequiresApi
import java.io.IOException
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The service owns the projection, its stop callback, the capture job and the channel. */
internal object PlaybackAudio {
    @RequiresApi(29)
    suspend fun capture(
        context: Context,
        projection: MediaProjection,
        uid: Int,
        frames: SendChannel<ByteArray>,
        onReady: () -> Unit
    ) {
        val caller = currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Main.immediate
        withContext(Dispatchers.IO) {
            if (uid < 0 || uid == Process.myUid() || UserHandle.getUserHandleForUid(uid) != Process.myUserHandle()) {
                throw IOException("请选择当前用户下的外部视频应用")
            }
            try {
                val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUid(uid)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
                val recorder = open(context, config)
                try {
                    val encoder = PlaybackPcm(recorder.sampleRate, recorder.channelCount)
                    val input = ShortArray(encoder.inputSize)
                    try {
                        ensureActive()
                        recorder.startRecording()
                        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                            throw IOException("无法开始接收播放音频")
                        }
                        withContext(caller) { onReady() }
                        val silence = PlaybackSilence(SystemClock.elapsedRealtime())
                        var used = 0
                        while (true) {
                            ensureActive()
                            val count = recorder.read(input, used, input.size - used, AudioRecord.READ_NON_BLOCKING)
                            if (count < 0) throw IOException("播放音频读取中断，已停止字幕")
                            used += count
                            if (used == input.size) {
                                val pcm = encoder.encode(input)
                                used = 0
                                if (silence.update(SystemClock.elapsedRealtime(), encoder.hasSignal)) {
                                    val delivered = withTimeoutOrNull(2_000L) { frames.send(pcm); true }
                                    if (delivered == null) throw IOException("字幕处理超时，已停止音频采集")
                                }
                            } else {
                                silence.update(SystemClock.elapsedRealtime(), false)
                            }
                            if (count == 0) delay(8)
                        }
                    } finally {
                        input.fill(0)
                        encoder.clear()
                    }
                } finally {
                    // No suspending cleanup: cancellation must not skip release.
                    try {
                        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
                    } catch (_: IllegalStateException) {
                        // The system may have stopped the projection first.
                    } finally {
                        recorder.release()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                throw IOException("音频采集未获授权或已被系统停止")
            } catch (_: ClosedSendChannelException) {
                throw IOException("字幕音频通道已关闭")
            } catch (_: IllegalArgumentException) {
                throw IOException("当前投影或音频格式不支持播放音频采集")
            } catch (_: IllegalStateException) {
                throw IOException("当前设备无法继续采集播放音频")
            }
        }
    }

    /** Fallback applies only to the PCM format. Every attempt uses the same restricted mix. */
    @RequiresApi(29)
    private fun open(context: Context, config: AudioPlaybackCaptureConfiguration): AudioRecord {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw IOException("尚未授权接收播放音频")
        }
        for (rate in intArrayOf(48_000, 44_100, 16_000)) {
            for (mask in intArrayOf(AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO)) {
                val candidate = try {
                    val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(mask).build()
                    AudioRecord.Builder().setAudioPlaybackCaptureConfig(config).setAudioFormat(format).build()
                } catch (_: UnsupportedOperationException) {
                    continue
                } catch (_: IllegalArgumentException) {
                    continue
                }
                var keep = false
                try {
                    keep = candidate.state == AudioRecord.STATE_INITIALIZED &&
                        candidate.audioFormat == AudioFormat.ENCODING_PCM_16BIT &&
                        candidate.sampleRate == rate && candidate.channelCount in 1..2
                    if (keep) return candidate
                } finally {
                    if (!keep) candidate.release()
                }
            }
        }
        throw IOException("无法建立播放音频采集，请检查系统授权或设备支持情况")
    }
}

/** No-data reads and silent PCM share one monotonic deadline. Keep pauses after speech begins. */
internal class PlaybackSilence(startMs: Long) {
    private var lastSoundMs = startMs
    private var started = false

    fun update(nowMs: Long, hasSignal: Boolean): Boolean {
        if (hasSignal) {
            started = true
            lastSoundMs = nowMs
        } else if (nowMs - lastSoundMs >= 20_000L) {
            throw IOException("连续 20 秒未收到可用播放音频，请检查视频是否播放或原应用是否允许采集")
        }
        return started
    }
}

/** One 100 ms block of interleaved PCM16 in, exactly 1,600 mono samples in little-endian order out. */
internal class PlaybackPcm(private val rate: Int, private val channels: Int) {
    init {
        require(rate == 48_000 || rate == 44_100 || rate == 16_000)
        require(channels in 1..2)
    }

    val inputSize = rate / 10 * channels
    var hasSignal = false
        private set

    // A causal, Blackman-windowed low-pass filter. Keep the last 160 samples across packets
    // so a boundary never becomes a splice to silence. 44.1/16 = 441/160 needs 160 phases.
    private val history = if (rate == 16_000) 0 else 160
    private val mono = DoubleArray(history + rate / 10)
    private val phases = when (rate) {
        16_000 -> emptyArray<DoubleArray>()
        44_100 -> Array(160) { kernel((it * rate % 16_000) / 16_000.0) }
        else -> arrayOf(kernel(0.0))
    }

    private fun kernel(fraction: Double): DoubleArray {
        val cutoff = 7_000.0 / rate
        val taps = DoubleArray(history + 1) { k ->
            val t = k - history / 2 - fraction
            val angle = 2 * PI * k / history
            val window = .42 - .5 * cos(angle) + .08 * cos(2 * angle)
            window * if (t == 0.0) 2 * cutoff else sin(2 * PI * cutoff * t) / (PI * t)
        }
        val scale = taps.sum()
        for (i in taps.indices) taps[i] /= scale
        return taps
    }

    fun encode(input: ShortArray): ByteArray {
        require(input.size == inputSize)
        for (i in 0 until rate / 10) {
            mono[history + i] = if (channels == 1) input[i].toDouble()
                else (input[2 * i] + input[2 * i + 1]) / 2.0
        }
        val output = ByteArray(3_200)
        var energy = 0L
        for (i in 0 until 1_600) {
            var total = 0.0
            if (history == 0) {
                total = mono[i]
            } else {
                val start = i * rate / 16_000
                val taps = phases[i % phases.size]
                for (k in taps.indices) total += mono[start + k] * taps[k]
            }
            val sample = total.roundToInt().coerceIn(-32768, 32767)
            energy += sample.toLong() * sample
            output[2 * i] = sample.toByte()
            output[2 * i + 1] = (sample shr 8).toByte()
        }
        if (history != 0) mono.copyInto(mono, 0, mono.size - history)
        // A very low floor (RMS 8 counts, about -72 dBFS) ignores digital silence and tiny dither.
        hasSignal = energy >= 1_600L * 8 * 8
        return output
    }

    fun clear() {
        mono.fill(0.0)
        hasSignal = false
    }
}
