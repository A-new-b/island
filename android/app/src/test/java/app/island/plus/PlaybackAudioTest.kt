package app.island.plus

import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

/** Synthetic signals only. Android capture permission and OEM support require a separate device test. */
class PlaybackAudioTest {
    private fun sample(pcm: ByteArray, n: Int): Int =
        (pcm[2 * n].toInt() and 255) or (pcm[2 * n + 1].toInt() shl 8)

    @Test fun mono16kPreservesSignedLittleEndianExtremesAndPacketOwnership() {
        val encoder = PlaybackPcm(16_000, 1)
        val values = shortArrayOf(0, 1, -1, 0x1234, Short.MIN_VALUE, Short.MAX_VALUE)
        val source = ShortArray(encoder.inputSize) { values[it % values.size] }
        val frame = encoder.encode(source)
        assertEquals(3_200, frame.size)
        assertTrue(encoder.hasSignal)
        assertEquals(0x34, frame[6].toInt())
        assertEquals(0x12, frame[7].toInt())
        assertFalse(frame === encoder.encode(ShortArray(source.size)))
        assertFalse(encoder.hasSignal)
        for (i in source.indices) assertEquals(source[i].toInt(), sample(frame, i))
    }

    @Test fun stereoUsesBothChannelsWithoutOverflowOrDoublingDuration() {
        val encoder = PlaybackPcm(16_000, 2)
        val values = shortArrayOf(32767, 32767, -32768, -32768, 1000, -1000, 0, 2000)
        val out = encoder.encode(ShortArray(encoder.inputSize) { values[it % values.size] })
        assertEquals(3_200, out.size)
        assertEquals(32767, sample(out, 0))
        assertEquals(-32768, sample(out, 1))
        assertEquals(0, sample(out, 2))
        assertEquals(1000, sample(out, 3))
    }

    @Test fun voiceBandSurvivesFractionalResamplingAndPacketBoundaries() {
        for (rate in listOf(44_100, 48_000)) {
            val encoder = PlaybackPcm(rate, 2)
            val frequency = 3_117.0
            // Non-integer cycles in 100 ms. This also detects dropping the filter tail between frames.
            repeat(3) { block ->
                val input = ShortArray(encoder.inputSize) { i ->
                    val time = (block * rate / 10 + i / 2).toDouble() / rate
                    (12_000 * sin(2 * PI * frequency * time)).roundToInt().toShort()
                }
                val frame = encoder.encode(input)
                assertEquals(3_200, frame.size)
                assertTrue(encoder.hasSignal)
                for (i in 0 until 1_600) {
                    if (block == 0 && i < 80) continue
                    val time = (block * 1_600 + i) / 16_000.0 - 80.0 / rate
                    val expected = 12_000 * sin(2 * PI * frequency * time)
                    assertTrue("rate=$rate, block=$block, index=$i", abs(expected - sample(frame, i)) < 4.0)
                }
            }
        }
    }

    @Test fun ultrasonicForOutputDoesNotAliasIntoSpeech() {
        for (rate in listOf(44_100, 48_000)) {
            val encoder = PlaybackPcm(rate, 1)
            val highTone = ShortArray(encoder.inputSize) {
                (20_000 * sin(2 * PI * 11_000 * it / rate)).roundToInt().toShort()
            }
            encoder.encode(highTone)
            val frame = encoder.encode(highTone)
            assertFalse(encoder.hasSignal)
            assertTrue((0 until 1_600).all { abs(sample(frame, it)) < 5 })
            encoder.clear()
            assertTrue(encoder.encode(ShortArray(encoder.inputSize)).all { it.toInt() == 0 })
        }
    }

    @Test fun noDataAndSilenceShareADeadlineAndPausesRemainAfterSpeech() {
        val gate = PlaybackSilence(3_000)
        assertFalse(gate.update(22_999, false))
        assertTrue(gate.update(23_000, true))
        assertTrue(gate.update(42_999, false))
        val error = assertThrows(IOException::class.java) { gate.update(43_000, false) }
        assertTrue(error.message.orEmpty().contains("播放音频"))
        assertThrows(IOException::class.java) { PlaybackSilence(0).update(20_000, false) }
    }

    @Test fun digitalDitherStaysQuietAndInvalidFramesAreRejected() {
        val encoder = PlaybackPcm(48_000, 1)
        encoder.encode(ShortArray(encoder.inputSize) { if (it % 2 == 0) 1 else -1 })
        assertFalse(encoder.hasSignal)
        assertThrows(IllegalArgumentException::class.java) { encoder.encode(ShortArray(12)) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackPcm(8_000, 1) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackPcm(16_000, 3) }
    }
}
