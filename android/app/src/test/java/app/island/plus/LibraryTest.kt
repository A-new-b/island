package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val day = 86_400_000L
    private val start = 100L * day
    private val video = Work("https://www.bilibili.com/video/BV1ncLw6LEiD/", "夜间找光",
        "摄影", "实拍", "仅在我的档案显示", "camera")
    private val alias = video.copy(url = video.url + "?spm_id_from=333")
    private val project = Work("https://github.com/android/nowinandroid", "示例项目",
        "编程", "示例", "应用实践", "pc")
    private val entry = KnowledgeEntry(video, listOf("街拍", "夜景"), listOf("光线", "蓝调"), "等到路灯亮起。")
    private val live = IslandState(real = true)

    @Test fun repeatedOpensUseWorkIdentityAndMostRecentTimestampWithoutTraining() {
        val opened = live.copy(auto = true).recordVisit(video, start).recordVisit(project, start + 1)
            .recordVisit(alias, start + 2)
        assertEquals(video.id, alias.id)
        assertEquals(listOf(Visit(alias, start + 2, 2), Visit(project, start + 1, 1)), opened.shelf.history)
        assertEquals(Profile(), opened.profile)
        assertTrue(opened.bookmarks.isEmpty())
        val backdated = opened.recordVisit(project, start)
        assertEquals(listOf(video.id, project.id), backdated.shelf.history.map { it.work.id })
        val tied = opened.recordVisit(project, start + 2)
        assertEquals(project.id, tied.shelf.history.first().work.id)
    }

    @Test fun aPausedTimelineDoesNotAddUpdateOrLearnEvenForSharedFavorites() {
        val demo = video.copy(demo = true)
        val shared = IslandState().toggleBookmark(demo).copy(real = true, auto = true)
        val opened = shared.recordVisit(shared.bookmarks.single(), start)
        assertEquals(Visit(demo.bookmark(), start, 1), opened.shelf.history.single())
        assertTrue(opened.copy(real = false, auto = false).shelf.history.isEmpty())
        assertTrue(opened.profile.signals.isEmpty())
        val paused = opened.withShelf(opened.shelf.copy(paused = true))
        assertEquals(paused, paused.recordVisit(project, start + 1).recordVisit(demo, start + 2))
        val learningPaused = opened.update(Profile(paused = true))
        assertEquals(2, learningPaused.recordVisit(project, start + 1).shelf.history.size)
    }

    @Test fun expiryUsesTheLastVisitAndDoesNotResurrectAnExpiredCount() {
        val initial = live.recordVisit(video, start)
        assertEquals(30, initial.shelf.days)
        assertEquals(initial, initial.pruneHistory(start + 30 * day - 1))
        assertTrue(initial.pruneHistory(start + 30 * day).shelf.history.isEmpty())
        val recent = initial.recordVisit(video, start + 29 * day)
        assertEquals(2, recent.pruneHistory(start + 30 * day).shelf.history.single().count)
        assertEquals(1, recent.recordVisit(alias, start + 59 * day).shelf.history.single().count)
    }

    @Test fun shorteningRetentionClearsOnlyCurrentHistoryAndLengtheningCannotReviveExpiredItems() {
        val now = System.currentTimeMillis()
        val old = live.recordVisit(video, now - 12 * day)
        val both = old.copy(auto = true).recordVisit(project, now - 12 * day)
        val short = both.setHistoryDays(7)
        assertTrue(short.shelf.history.isEmpty())
        assertEquals(7, short.shelf.days)
        assertEquals(old.shelf, short.copy(auto = false).shelf)
        assertEquals(both, both.setHistoryDays(0))
        assertEquals(both, both.setHistoryDays(3651))
        val expired = live.recordVisit(project, now - 31 * day).setHistoryDays(3650)
        assertEquals(3650, expired.shelf.days)
        assertTrue(expired.shelf.history.isEmpty())
    }

    @Test fun expiryCoversInactiveAndPausedProfilesWithoutDeletingAnyIndependentData() {
        val metadata = Shelf(entries = listOf(entry), excluded = setOf(project.id), autoProvider = "test",
            attempted = "batch")
        val manual = live.createFolder("夜景").assignFolders(video, setOf("夜景"))
            .withShelf(metadata).recordVisit(video, start)
        val both = manual.copy(auto = true).withShelf(metadata.copy(days = 2, paused = true,
            history = listOf(Visit(project, start, 3))))
        val expired = both.copy(real = false).pruneHistory(start + 30 * day)
        assertEquals(metadata, expired.copy(real = true, auto = false).shelf)
        assertEquals(metadata.copy(days = 2, paused = true), expired.copy(real = true).shelf)
        assertEquals(manual.bookmarks, expired.bookmarks)
        assertEquals(manual.library.folders, expired.library.folders)
        assertEquals(2, expired.library.shelves.size)
    }

    @Test fun removingOneOrAllVisitsDoesNotTouchKnowledgeOrOtherProfiles() {
        val base = live.withShelf(Shelf(entries = listOf(entry))).recordVisit(video, start)
        val both = base.copy(auto = true).recordVisit(project, start).copy(auto = false)
            .recordVisit(project, start + 1)
        val one = both.removeVisit(alias.id)
        assertEquals(project.id, one.shelf.history.single().work.id)
        val cleared = one.clearHistory()
        assertEquals(Shelf(entries = listOf(entry)), cleared.shelf)
        assertEquals(both.copy(auto = true).shelf, cleared.copy(auto = true).shelf)
        assertEquals(cleared, cleared.removeVisit("missing").clearHistory())
    }

    @Test fun invalidOrCollidingNamesCannotOverwriteAFolder() {
        val original = live.createFolder("  Kotlin  ").createFolder("阅读")
            .assignFolders(project, setOf("Kotlin"))
        assertEquals(listOf("Kotlin", "阅读"), original.library.folders.keys.toList())
        for (bad in listOf("", " \t ", "开\n源", "岛".repeat(41))) {
            assertEquals(original, original.createFolder(bad))
            assertEquals(original, original.renameFolder("Kotlin", bad))
        }
        assertEquals(original, original.createFolder(" kotlin "))
        assertEquals(original, original.renameFolder("阅读", "KOTLIN"))
        assertEquals(original, original.renameFolder("不存在", "编程"))
        assertEquals(original, original.assignFolders(project, setOf("阅读", "已删除")))
        val renamed = original.renameFolder("Kotlin", " 开源项目 ")
        assertEquals(listOf("开源项目", "阅读"), renamed.library.folders.keys.toList())
        assertEquals(setOf(project.id), renamed.library.folders["开源项目"])
        assertTrue("📷".repeat(40) in renamed.createFolder("📷".repeat(40)).library.folders)
    }

    @Test fun assigningMultipleFoldersSavesOnceAndUnfilingKeepsTheBookmark() {
        val base = live.createFolder("街拍").createFolder("夜景")
        val filed = base.assignFolders(video, setOf("街拍", "夜景"))
        assertEquals(listOf(video.bookmark()), filed.bookmarks)
        assertTrue(filed.library.folders.values.all { it == setOf(video.id) })
        val other = filed.copy(auto = true).assignFolders(alias, setOf("夜景"))
        assertEquals(filed.bookmarks, other.bookmarks)
        assertTrue(other.library.folders.getValue("街拍").isEmpty())
        assertEquals(setOf(video.id), other.library.folders["夜景"])
        assertTrue(other.profile.signals.isEmpty())
        val unfiled = other.assignFolders(video, emptySet())
        assertTrue(unfiled.library.folders.values.all { it.isEmpty() })
        assertEquals(filed.bookmarks, unfiled.bookmarks)
        assertEquals(filed.bookmarks, live.assignFolders(video, emptySet()).bookmarks)
        assertEquals(filed.bookmarks, other.deleteFolder("夜景").bookmarks)
    }

    @Test fun unbookmarkEverywhereDoesNotForgetKnowledgeOrHistory() {
        val filed = live.createFolder("街拍").createFolder("夜景")
            .assignFolders(video, setOf("街拍", "夜景")).assignFolders(project, setOf("夜景"))
            .withShelf(Shelf(entries = listOf(entry))).recordVisit(video, start)
        val removed = filed.copy(auto = true).toggleBookmark(alias)
        assertEquals(listOf(project.bookmark()), removed.bookmarks)
        assertTrue(removed.library.folders.getValue("街拍").isEmpty())
        assertEquals(setOf(project.id), removed.library.folders.getValue("夜景"))
        assertEquals(filed.shelf, removed.copy(auto = false).shelf)
        assertTrue(removed.toggleBookmark(video).library.folders.values.none { video.id in it })
    }
}
