package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class ReturnStateTest {
    private val work = Demo.items[1]
    private val home = Anchor("@head", 0, 137, work.id)
    private val saved = Anchor(work.id, 1, 75, work.id)

    @Test fun otherBookmarkChangesKeepTheVisibleWorkAndOffsetAcrossRestart() {
        val s = IslandState(bookmarks = listOf(work.bookmark(), Demo.items[2].bookmark())).seeded()
        val old = s.update(s.profile.copy(saved = saved, savedSearch = "开发"))
        val plus = old.toggleBookmark(Demo.items[3])
        val restored = LocalFormat.decode(LocalFormat.encode(plus))
        assertEquals(saved, restored.profile.saved)
        assertEquals("开发", restored.profile.savedSearch)
        assertEquals(2, saved.indexIn(listOf("@head") + restored.bookmarks.map { it.id }))
        assertEquals(old, restored.toggleBookmark(Demo.items[3]))
        val removed = old.toggleBookmark(work)
        assertTrue(removed.profile.saved.opened.isBlank())
        assertEquals(1, removed.profile.saved.indexIn(listOf("@head", Demo.items[2].id)))
        assertEquals(Anchor(), removed.toggleBookmark(Demo.items[2]).profile.saved)
    }

    @Test fun nextRegularVisitConsumesAnEarlierRelatedCheckpoint() {
        val entry = IslandState().seeded()
        val details = RelatedReturn(listOf(work), home, "全部", fromImports = true)
        val related = entry.beforeOpen(work, saved, details)
        assertEquals(details.copy(anchor = saved), related.profile.relatedReturn)
        val normal = related.beforeOpen(work, home)
        val again = LocalFormat.decode(LocalFormat.encode(normal))
        assertNull(again.profile.relatedReturn)
        assertEquals(home, again.profile.home)
        val fromBookmark = related.copy(tab = 1).beforeOpen(work, saved)
        assertNull(fromBookmark.profile.relatedReturn)
        assertEquals(saved, fromBookmark.profile.saved)
    }

    @Test fun fullRestoreIncludesTheOpenedWorkAndSearchForBothTabsAndNoOtherProfile() {
        val manual = IslandState().seeded()
        val filtered = manual.profile.copy(home = home, saved = saved, homeSearch = "开发", savedSearch = "博客")
        val state = manual.update(filtered).copy(auto = true).seeded()
        val restored = LocalFormat.decode(LocalFormat.encode(state))
        assertNull(restored.profile.homeSearch)
        assertEquals(filtered, restored.copy(auto = false).profile)
    }

    @Test fun changingOneSearchResetsOnlyItsOwnScroll() {
        val p = Profile(home = home, saved = saved, homeSearch = "摄影", savedSearch = "博客")
        assertEquals(p.copy(home = Anchor(), homeSearch = null), p.withSearch(false, null))
        assertEquals(p.copy(saved = Anchor(), savedSearch = "AI"), p.withSearch(true, "AI"))
        assertEquals(120, p.withSearch(false, "x".repeat(500)).homeSearch?.length)
    }

    @Test fun identityWinsOverOrdinalEvenAfterRemovingAnEarlierBookmark() {
        assertEquals(2, saved.indexIn(listOf("@head", "new", work.id)))
        assertEquals(0, saved.indexIn(listOf("@head")))
    }

    @Test fun olderSnapshotsDoNotInventASearchOrRequireAnOpenedWork() {
        val old = Snapshot("sample-manual", """{"home":{"key":"@head","offset":15}}""")
        val profile = LocalFormat.decode(listOf(old)).profile
        assertNull(profile.homeSearch)
        assertEquals(Anchor("@head", 0, 15), profile.home)
    }

    @Test fun reducingAStyleIsReversibleAndNeverHidesTheWork() {
        val p = Profile().feedback(work, true, true)
        assertTrue(p.hidden.isEmpty())
        assertTrue(work.style in p.less)
        assertEquals(p, p.feedback(work, true, true))
        assertEquals(work, p.rank(listOf(work), true).single())
        assertFalse(p.feedback(work, false, true).rank(listOf(work), true).contains(work))
        assertTrue(Profile().feedback(work, true, false).signals.isEmpty())
    }
}
