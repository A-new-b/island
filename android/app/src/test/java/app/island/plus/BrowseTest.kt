package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class BrowseTest {
    private val live = Demo.items.map { it.copy(demo = false) }
    private val home = Anchor(live[2].id, 3, 221, live[3].id)
    private val first = Profile(feed = live.take(6), home = home, batch = 2, shown = setOf(live[1].id))

    @Test fun expandFromLiteralSearchToWholeDemo() {
        assertTrue(Demo.items.take(6).none { (it.title + it.reason).contains("手冲咖啡") })
        assertEquals(2, Browse.matches(Profile(), Demo.items, false, "手冲咖啡", false).size)
    }

    @Test fun relaxOnlyOnceAndRestoreExactConditionsAndPositionAfterRelaunch() {
        val old = first.copy(source = "博客", topic = "生活", query = "咖啡", homeSearch = "V60",
            exhausted = true, autoClaimed = true, reserve = live.takeLast(3))
        val choices = Browse.matches(old, Demo.items, false, "AI", false)
        assertTrue(choices.isNotEmpty())
        assertTrue(choices.none(old::accepts))
        val relaxed = Browse.display(old.searchScope(true), choices, "AI", false, false, true)
        assertEquals("", relaxed.filters())
        assertEquals("博客 · 生活", relaxed.searchScope(false).filters())
        val changed = relaxed.copy(memories = listOf("摄影"), hidden = mapOf("x" to "y"))
        val restored = LocalFormat.decode(LocalFormat.encode(IslandState().update(changed))).profile.resumeList()
        assertEquals(old.copy(memories = changed.memories, hidden = changed.hidden, batch = restored.batch), restored)
        assertNull(restored.previous)
    }

    @Test fun refreshStoresOnlyUnseenAndCacheContinuationsAreStable() {
        val p = first.copy(seen = setOf(live[0].id), hidden = mapOf(live[2].id to "隐藏"))
        val refreshed = Browse.display(p, live.drop(6), "", false, true, false)
        assertEquals(live.slice(3..5), refreshed.reserve)
        val extra = Browse.cached(refreshed.copy(home = home))!!
        assertEquals(home, extra.home)
        assertEquals(refreshed.feed + refreshed.reserve, extra.feed)
        assertNull(Browse.cached(extra))
        assertNull(Browse.cached(refreshed.copy(topic = "不存在")))
        assertEquals(live[4], Browse.cached(refreshed.copy(avoid = "编程、创作"))!!.feed.last())
    }

    @Test fun newTaskNeverReusesOldResults() {
        val p = first.copy(reserve = live.takeLast(2))
        assertTrue(Browse.display(p, live.drop(6), "AI", false, true, false).reserve.isEmpty())
        assertTrue(Browse.display(p, live.drop(6), "", false, true, false, freshTask = true).reserve.isEmpty())
        assertTrue(Browse.display(p, Demo.items, "", false, false, false).reserve.isEmpty())
    }

    @Test fun capPerPageAndPerFeed() {
        val full = List(303) { live[0].copy(url = "https://sample.example/article/${it + 1}") }
        val p = first.copy(feed = full.take(298), reserve = full.drop(298))
        val next = Browse.cached(p)!!
        assertTrue(next.exhausted)
        assertEquals(300, next.feed.size)
        assertFalse(Browse.mayExtend(next.copy(exhausted = false, source = "博客")))
        assertNull(Browse.cached(next))
        assertEquals(6, Browse.display(first, full, "", false, true, false).feed.size)
    }

    @Test fun refinedIntentRetainsExclusionsForLaterContinuation() {
        val query = Dialogue.refined("只要夜间的", listOf("想看摄影，不看导购"))
        val p = first.copy(query = query)
        assertTrue(query.contains("摄影"))
        assertTrue(p.rank(listOf(live.first().copy(title = "摄影导购")), false).isEmpty())
        assertEquals("阅读", Dialogue.refined("阅读", emptyList()))
    }

    @Test fun prefetchMarkSurvivesProcessDeathAndStaysInsideProfile() {
        val s = IslandState(real = true).update(first.copy(autoClaimed = true))
        val newState = LocalFormat.decode(LocalFormat.encode(s))
        assertTrue(newState.profile.autoClaimed)
        assertFalse(newState.copy(auto = true).profile.autoClaimed)
        assertFalse(Browse.display(newState.profile, live.drop(7), "", true, true, false).autoClaimed)
    }
}
