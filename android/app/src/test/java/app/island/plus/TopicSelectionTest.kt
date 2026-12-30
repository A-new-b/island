package app.island.plus

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TopicSelectionTest {
    private fun row(i: Int, vararg tags: String) =
        InterestSeed("local:$i", "主题示例 $i", "手动", tags = tags.toList())
    private val ui = InterestUi(previewing = true, preview = (1..50).map {
        when {
            it <= 2 -> row(it, "工作", "摄影", "AI")
            it <= 5 -> row(it, "工作", "摄影")
            else -> row(it, "工作")
        }
    })

    @Test fun removeATopicFromFiftyWorksAndRestoreBeforeWriting() {
        val groups = TopicSelection.groups(ui.preview)
        assertEquals(listOf(50, 5, 2), groups.map { it.count })
        val reduced = TopicSelection.edit(ui, setOf("工作"))
        val planned = Imports.plan(reduced)
        assertEquals(5, planned.next.size)
        assertEquals(45, planned.missing)
        assertEquals(listOf("摄影", "AI"), planned.next.first().tags)
        assertEquals(ui, TopicSelection.edit(reduced, emptySet()))
        val original = IslandState().seeded()
        val (result, next) = Imports.confirm(original, reduced, 45)
        assertTrue(next.excluded.isEmpty())
        assertEquals(original.profile, result.profile)
        assertEquals(5, result.learning.interests.single().items.size)
        assertEquals(listOf("摄影", "AI"), InterestRules.terms(result.learning.interests))
        assertFalse(result.learning.preference(true).contains("工作"))
        val undone = result.withImports(emptyList())
        assertTrue(undone.learning.interests.isEmpty())
        assertEquals(original.profile, undone.profile)
    }

    @Test fun aliasesCountOncePerRowAndSelectNoneDoesNotWrite() {
        val x = ui.copy(preview = listOf(row(1, "AI", "ai"), row(2, "Ai")))
        assertEquals(2, TopicSelection.groups(x.preview).single().count)
        val blocked = TopicSelection.edit(x, setOf("AI", "unknown"))
        assertEquals(setOf("ai"), blocked.excluded)
        assertEquals(0, TopicSelection.remaining(x.preview, blocked.excluded))
        val s = IslandState()
        assertSame(s, Imports.confirm(s, blocked, 1).first)
        assertEquals(2, TopicSelection.remaining(x.preview, emptySet()))
    }

    @Test fun masksAreAppliedBeforeDuplicatesAndBeforeSplittingBatches() {
        val (one, _) = Imports.confirm(IslandState(), ui.copy(preview = listOf(row(1, "摄影"))), 1)
        val next = ui.copy(preview = (1..111).map { row(it, "工作", "摄影") },
            batches = one.learning.interests, excluded = setOf("工作"))
        assertEquals(1, Imports.plan(next).duplicates)
        val (two, extra) = Imports.confirm(one, next, 2)
        assertEquals(10, extra.preview.size)
        assertTrue(extra.preview.all { it.tags == listOf("摄影") })
        assertEquals(100, two.learning.interests.first().items.size)
        assertEquals(listOf("摄影"), InterestRules.terms(Imports.confirm(two, extra, 3).first.learning.interests))
    }

    @Test fun laterPagesRespectTermsUntilTheUserLeavesPreview() = runBlocking {
        var s = IslandState()
        val controller = ImportController(this, { s }, { s = it }, { fail() },
            readPage = { _, page -> StarsPage(listOf(row(page).copy(title = "AI 摄影 $page")), page < 3) },
            worker = Dispatchers.Unconfined)
        controller.start()
        controller.act(InterestAction.Tab(1))
        controller.act(InterestAction.Preview)
        yield()
        controller.act(InterestAction.Topics(setOf("AI")))
        controller.act(InterestAction.More)
        yield()
        val view = controller.ui!!
        assertEquals(2, view.preview.size)
        assertTrue(Imports.plan(view).next.all { it.tags == listOf("摄影") })
        controller.act(InterestAction.Remove("local:1"))
        assertEquals(setOf("ai"), controller.ui!!.excluded)
        controller.act(InterestAction.Tags("local:2", listOf("摄影")))
        assertTrue(controller.ui!!.excluded.isEmpty())
        controller.act(InterestAction.Topics(setOf("摄影")))
        controller.act(InterestAction.Back)
        assertTrue(controller.ui!!.excluded.isEmpty())
        assertTrue(s.learning.interests.isEmpty())
    }
}
