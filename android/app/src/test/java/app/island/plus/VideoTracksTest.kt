package app.island.plus

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VideoTracksTest {
    @Test fun androidMp4ExtractorReports3gppTimedText() {
        assertEquals(true, VideoTracks.isTimedText("text/3gpp-tt"))
        assertEquals(true, VideoTracks.isTimedText("application/x-quicktime-tx3g"))
        assertEquals(false, VideoTracks.isTimedText("audio/3gpp"))
        assertEquals(false, VideoTracks.isTimedText("text/vtt"))
    }

    private fun tx3g(text: String, utf16: Boolean = false): ByteBuffer {
        val bytes = text.toByteArray(if (utf16) Charsets.UTF_16 else Charsets.UTF_8)
        val data = ByteBuffer.allocate(bytes.size + 10)
        data.putShort(bytes.size.toShort()).put(bytes).putInt(8).putInt(0x7374796c)
        return ByteBuffer.wrap(data.array())
    }

    private fun box(type: String, payload: ByteArray) = ByteBuffer.allocate(8 + payload.size)
        .putInt(8 + payload.size).put(type.toByteArray()).put(payload).array()

    @Test fun tx3gUsesByteLengthsAndBomAndClearsAtTheEmptyPacket() {
        val text = EmbeddedText()
        text.add(2_300, tx3g("再见", utf16 = true), true)
        text.add(100, tx3g("海边\r\n☀"), true)
        text.add(840, tx3g(""), true)
        assertEquals(listOf(CaptionCue(100, 840, "海边\n☀"), CaptionCue(2_300, 2_980, "再见")),
            text.finish(2_980))
    }

    @Test fun mp4WebVttReadsOnlyPayloadAndRespectsClearSamples() {
        val payload = box("sttg", "line:10%".toByteArray()) + box("payl", "<i>A &amp; B</i>".toByteArray())
        val text = EmbeddedText()
        text.add(0, ByteBuffer.wrap(box("vttc", payload) + box("vttc", box("payl", "中文".toByteArray()))), false)
        text.add(400, ByteBuffer.wrap(box("vtte", byteArrayOf())), false)
        text.add(1_000, ByteBuffer.wrap("cue id\nalign:start\n第二段".toByteArray()), false)
        assertEquals(listOf(CaptionCue(0, 400, "A & B\n中文"), CaptionCue(1_000, 4_000, "第二段")),
            text.finish(0))
    }

    @Test fun malformedAndOverlongSubtitlesFailWithoutReturningTruncatedText() {
        assertThrows(IllegalArgumentException::class.java) {
            EmbeddedText().add(0, ByteBuffer.wrap(byteArrayOf(0, 5, 65)), true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val shortBox = box("vttc", byteArrayOf()).also { it[3] = 9 }
            EmbeddedText().add(0, ByteBuffer.wrap(shortBox), false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmbeddedText().add(0, tx3g("字".repeat(CaptionFile.MAX_CUE_CHARS + 1)), true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmbeddedText().apply { add(0, tx3g(""), true) }.finish(10)
        }
    }

    private fun repeated(value: Int, frames: Int): ByteArray {
        val bytes = ByteBuffer.allocate(2 * frames).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) { bytes.putShort(value.toShort()) }
        return bytes.array()
    }

    @Test fun downmixClipsPrerollAndEndAtExactTimesAndAveragesThreeFramesAt48kHz() {
        val clip = ClipPcm(500_000, 25)
        val input = ByteBuffer.allocate(48 * 40 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(48 * 40) { frame ->
            if (frame in 480 until 1680) {
                input.putShort(if (frame % 3 == 0) -6000 else 0)
                input.putShort(1000)
            } else input.putInt(0)
        }
        clip.consume(490_000, ByteBuffer.wrap(input.array()), 48_000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertArrayEquals(repeated(-500, 400), clip.finish())
    }

    @Test fun lateStartAndGapRemainSilentAndEndOfFileDoesNotAddATail() {
        val clip = ClipPcm(0, 70)
        val packet = repeated(123, 160)
        for (time in listOf(20_000L, 50_000L)) {
            clip.consume(time, ByteBuffer.wrap(packet), 16_000, 1, AudioFormat.ENCODING_PCM_16BIT)
        }
        assertArrayEquals(ByteArray(640) + packet + ByteArray(640) + packet, clip.finish())
        assertThrows(IllegalArgumentException::class.java) { ClipPcm(0, 100).finish() }
    }

    @Test fun fractionalRateDoesNotDriftAtAacBufferBoundaries() {
        val clip = ClipPcm(1_000_000, 1_000)
        for (start in 0 until 44_100 step 1024) {
            val frames = minOf(44_100 - start, 1024)
            val pts = 1_000_000 + start * 1_000_000L / 44_100
            clip.consume(pts, ByteBuffer.wrap(repeated(-2345, frames)), 44_100, 1, AudioFormat.ENCODING_PCM_16BIT)
        }
        assertArrayEquals(repeated(-2345, 16_000), clip.finish())
    }

    @Test fun floatUpsampleSaturatesBothSignsAndHonorsBufferOffsets() {
        val clip = ClipPcm(0, 1)
        val input = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        input.putFloat(0f).putFloat(-1.5f).putFloat(1.1f).putFloat(0f)
        input.position(4)
        input.limit(12)
        clip.consume(0, input, 8_000, 1, AudioFormat.ENCODING_PCM_FLOAT)
        assertArrayEquals(repeated(-32768, 2) + repeated(32767, 2), clip.finish())
    }
}
