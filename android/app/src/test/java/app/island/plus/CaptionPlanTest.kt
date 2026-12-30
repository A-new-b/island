package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class CaptionPlanTest {
    @Test fun audioStopsAtBudgetAndEnd() {
        assertEquals(0, CaptionPlan.segments(80_000L, 0, 0))
        assertEquals(0, CaptionPlan.segments(80_000L, 80_000, 10))
        assertEquals(2, CaptionPlan.segments(80_000L, 50_000, 30))
        assertEquals(1, CaptionPlan.segments(80_000L, 79_999, 3))
        assertEquals(3, CaptionPlan.segments(90_000L, 0, 3))
        assertEquals(12, CaptionPlan.segments(600_000L, 0, 999))
    }

    @Test fun recognitionKeepsAdjacentCues() {
        val source = CaptionPlan.sample()
        val cue = CaptionCue(4800, 9500, "A different line")
        assertEquals(listOf(source.first(), cue, source.last()), CaptionPlan.merge(source, cue))
    }

    @Test fun previewMatchesBilingualExportAfterTimingChange() {
        val original = CaptionPlan.sample()
        val rendered = CaptionFile.toSrt(CaptionPlan.shifted(original, 500), CaptionDisplay.BOTH)
        val rows = CaptionFile.parse(rendered.toByteArray())
        assertNull(CaptionFile.active(rows, 499))
        assertEquals(CaptionFile.displayText(original[1], CaptionDisplay.BOTH), CaptionFile.active(rows, 5300)?.text)
        assertEquals(0L, original.first().startMs)
    }

    @Test fun earlierExportOmitsExpiredCuesAndClipsAtZero() {
        val rows = CaptionPlan.shifted(CaptionPlan.sample(), -5000)
        assertEquals(2, rows.size)
        assertEquals(0L, rows.first().startMs)
        assertEquals(4500L, rows.first().endMs)
        assertThrows(IllegalArgumentException::class.java) { CaptionPlan.shifted(rows, -60000) }
    }
}
