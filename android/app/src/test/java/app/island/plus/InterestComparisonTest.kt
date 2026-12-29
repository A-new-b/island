package app.island.plus

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class InterestComparisonTest {
    private fun entry(i: Int, subject: String) = Work("https://example.org/post/$i",
        "作品 $i · $subject", subject, "体验", "介绍", "lake")
    private val a = entry(1, "编程")
    private val b = entry(2, "阅读")
    private val c = entry(3, "散步")
    private val d = entry(4, "摄影")
    private val seed = InterestSeed("seed", "街边的人像练习", "文字", tags = listOf("摄影"))
    private val topics = listOf(InterestBatch("1", 9L, listOf(seed)))
    private val base = Profile(feed = listOf(a,b,c,d), interests = topics, wish = "", avoid = "")

    @Test fun onlyTheInterestBonusChangesAndBothSidesCanAppearFirst() {
        val outcomes = (1..32).map { InterestComparison.prepare(base, Random(it)) }
        assertEquals(setOf(true, false), outcomes.map { it.importedFirst }.toSet())
        for (pair in outcomes) {
            assertEquals(4, pair.count)
            assertTrue(pair.changed)
            val with = if (pair.importedFirst) pair.a else pair.b
            val without = if (pair.importedFirst) pair.b else pair.a
            assertEquals(listOf(a, b, c), without)
            assertEquals(listOf(d, a, b), with)
        }
        assertEquals(listOf(a,b,c,d), base.feed)
        assertEquals(topics, base.interests)
        assertTrue(base.signals.isEmpty())
    }

    @Test fun importedOriginalHiddenDemoDuplicatesAndOtherSitesNeverAppearInEitherGroup() {
        val original = entry(0, "摄影")
        val specific = seed.copy(id = original.id)
        val p = base.copy(source = "博客", avoid = "阅读", hidden = mapOf(c.id to c.title),
            interests = listOf(InterestBatch("1", 3L, listOf(specific))),
            feed = listOf(original, a, a, b, c, d, Demo.items.first().copy(demo = false), entry(9, "摄影").copy(demo = true)))
        val pair = InterestComparison.prepare(p)
        assertEquals(2, pair.count)
        assertEquals(setOf(a, d), pair.a.toSet())
        assertEquals(setOf(a, d), pair.b.toSet())
    }

    @Test fun neutralTieOrderDoesNotRememberAnAlreadyBiasedList() {
        val left = InterestComparison.prepare(base, Random(1))
        val right = InterestComparison.prepare(base.copy(feed = base.feed.reversed()), Random(1))
        assertEquals(left, right)
        assertFalse(InterestComparison.prepare(base.copy(interests = emptyList())).changed)
        assertFalse(InterestComparison.prepare(base.copy(query = "只想看摄影")).changed)
        assertFalse(InterestComparison.prepare(base.copy(feed = listOf(a,d.copy(demo = true)))).changed)
        assertEquals(0, InterestComparison.prepare(base.copy(feed = emptyList())).count)
    }

    @Test fun limitAndFeedbackApplyToBothVariants() {
        val huge = base.copy(feed = (1..300).map { entry(it, "编程") })
        val fixed = InterestComparison.prepare(huge)
        assertEquals(InterestComparison.POOL, fixed.count)
        assertFalse(fixed.changed)
        val manual = base.copy(signals = listOf(Signal("阅读", "收藏", 10)))
        val pair = InterestComparison.prepare(manual)
        assertEquals(b, pair.a.first())
        assertEquals(b, pair.b.first())
        assertTrue(pair.changed)
    }
}
