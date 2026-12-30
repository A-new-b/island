package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class CardExplanationTest {
    private val article = Demo.items.first().copy(title = "清晨的街拍练习", topic = "摄影", style = "实录",
        reason = "看现场构图", demo = false)
    private val seed = InterestSeed("private-id", "原始材料", "文字", summary = "个人备注",
        tags = listOf("街头摄影", "摄影", "编程", "实录"))
    private val batches = listOf(InterestBatch("one", 1L, listOf(seed)))
    private val state = IslandState(auto = true, real = true)
        .update(Profile(feed = listOf(article), interests = batches))

    @Test fun localExplanationOnlyNamesConfirmedTitleOrTopicMatches() {
        val overlap = CardExplanation.overlap(article, state).orEmpty()
        assertTrue(overlap, "街头摄影、摄影" in overlap)
        assertFalse("编程" in overlap || "实录" in overlap)
        val reply = CardExplanation.reply(article, state)
        assertTrue(overlap in reply)
        assertFalse("原始材料" in reply || "个人备注" in reply || "private-id" in reply)
        assertNull(CardExplanation.overlap(article.copy(title = "星空", topic = "天文"), state))
    }

    @Test fun neverAttributeAcrossProfilesBookmarksDemoOrAfterUndo() {
        for (other in listOf(state.copy(auto = false), state.copy(tab = 1), state.copy(real = false),
            state.withImports(emptyList()))) {
            assertNull(CardExplanation.overlap(article, other))
            assertFalse("街头摄影" in CardExplanation.reply(article, other))
        }
        assertNull(CardExplanation.overlap(article.copy(demo = true), state))
    }
}
