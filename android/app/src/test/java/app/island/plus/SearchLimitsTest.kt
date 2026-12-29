package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class SearchLimitsTest {
    @Test fun replacingAnIncompatiblePriorDestinationKeepsTopicAndOtherExclusions() {
        val first = "只找 GitHub 开源阅读器，不要导购"
        val p = Dialogue.end(Dialogue.begin(Profile(), first), first, "确认", false, true, true)
        for (next in listOf("不要 GitHub", "不要项目", "只看 B 站")) {
            val h = Dialogue.history(p, next, true)
            assertEquals(listOf("开源阅读器，不要导购"), h)
            assertEquals(first, p.messages.first().text)
            assertNull(SearchLimits.draft(p, next, false))
            assertNull(SearchLimits.conflict("全部", "全部", Dialogue.refined(next, h)))
        }
        assertEquals(listOf(first), Dialogue.history(p, "再来两个", true))
        assertEquals(listOf(first), Dialogue.history(p, "不要 GitHub Actions 教程", true))
    }

    @Test fun incompatibleReselectionCannotLeaveAnImpossibleRefresh() {
        val query = "只找 GitHub 开源阅读器"
        assertNotNull(SearchLimits.conflict("B站", "全部", query))
        assertNotNull(SearchLimits.conflict("全部", "视频", query))
        assertNotNull(SearchLimits.conflict("YouTube", "图文", ""))
        assertNotNull(SearchLimits.conflict("全部", "项目", "不要 GitHub"))
        assertNull(SearchLimits.conflict("全部", "全部", query))
        assertNull(SearchLimits.conflict("GitHub", "项目", query))
        assertNull(SearchLimits.conflict("B站", "图文", ""))
        assertNull(SearchLimits.conflict("小红书", "视频", ""))
    }

    @Test fun excludeASiteOrItsOnlySupportedFormatBeforeCharging() {
        val p = Profile(source = "GitHub")
        val history = Dialogue.end(Dialogue.begin(p, "只找 GitHub"), "只找 GitHub", "收到", false, true, true)
        for (scope in listOf(p, history)) {
            for (text in listOf("不要 GitHub", "不要 GitHub，只看教程", "GitHub 先不看", "不要项目")) {
                assertNotNull(text, SearchLimits.draft(scope, text, false))
                assertNull(text, SearchLimits.draft(scope, text, true))
            }
            for (text in listOf("不要 GitHub Actions 教程", "少看 GitHub", "不要 GitHub 的营销软文", "GitHub 项目"))
                assertNull(text, SearchLimits.draft(scope, text, false))
        }
        assertNotNull(SearchLimits.draft(Profile(), "只找 B站，不要 B 站", true))
        assertNotNull(SearchLimits.draft(Profile(avoid = "GitHub"), "只找 GitHub", true))
        assertNotNull(SearchLimits.draft(Profile(format = "视频"), "只找 GitHub", false))
        assertNull(SearchLimits.draft(Profile(format = "视频"), "只找 GitHub", true))
    }

    @Test fun platformCatalogAgreesWithEveryDemoWork() {
        for (work in Demo.items) {
            assertNull(work.title, SearchLimits.conflict(work.source, work.kind, ""))
            assertNotNull(work.title, SearchLimits.conflict(work.source, work.kind, "不要" + work.source))
            assertNotNull(work.title, SearchLimits.conflict(work.source, work.kind, "不要" + work.kind))
        }
    }

    @Test fun aPositionRemainsRestorableAfterAppendingButNotWhenHiddenOrRemoved() {
        val w = Demo.items[2]
        val saved = Anchor(w.id, 3, 52)
        assertTrue(saved.canReturnTo(Demo.items.take(6), emptySet()))
        assertTrue(saved.canReturnTo(Demo.items.take(12), emptySet()))
        assertFalse(saved.canReturnTo(Demo.items.take(12), setOf(w.id)))
        assertFalse(saved.canReturnTo(Demo.items.filterNot { it == w }, emptySet()))
        assertTrue(Anchor("@head", 0, 87).canReturnTo(Demo.items, emptySet()))
    }
}
