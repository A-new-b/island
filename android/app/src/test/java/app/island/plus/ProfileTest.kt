package app.island.plus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTest {
    private val video = Work(
        "https://www.bilibili.com/video/BV1ncLw6LEiD/", "夜间找光", "摄影", "实拍",
        "跟随摄影师观察现场光线", "camera"
    )
    private val project = Work(
        "https://github.com/android/nowinandroid", "一个示例工程", "编程", "示例",
        "从列表入手阅读源码", "pc"
    )

    @Test fun profilesHaveIndependentModesAndPartnersShareOnlyTheActiveProfile() {
        val sample = LocalFormat.decode(emptyList())
        assertFalse(sample.auto)
        assertEquals(6, sample.profile.feed.size)
        assertTrue(sample.profile.feed.all { it.demo })
        val manual = sample.update(sample.profile.copy(query = "演示手动", messages = listOf(Line("甲", true))))
        val learned = manual.copy(auto = true).seeded()
        assertEquals("", learned.profile.query)
        assertTrue(learned.profile.messages.isEmpty())
        val withChat = learned.update(learned.profile.copy(messages = listOf(Line("乙", false, true))))
        assertEquals(withChat.profile, withChat.copy(gull = true).profile)
        val live = withChat.copy(real = true).seeded()
        assertEquals(Profile(), live.profile)
        val all = live.update(Profile(query = "真实自动")).copy(auto = false)
            .update(Profile(query = "真实手动")).seeded()
        assertEquals(4, all.profiles.size)
        assertEquals("真实手动", all.profile.query)
        assertEquals("真实自动", all.copy(auto = true).profile.query)
        assertEquals(manual.profile, all.copy(real = false).seeded().profile)
        assertEquals(withChat.profile, all.copy(real = false, auto = true).profile)
    }

    @Test fun reconstructionRetainsOrderedFeedFiltersAnchorsAndFeedbackPerProfile() {
        val manual = Profile(
            feed = listOf(project, video), source = "B站", format = "视频", topic = video.topic,
            query = "找光", hidden = mapOf(project.id to project.title), less = setOf("解说"),
            messages = listOf(Line("先看摄影", true), Line("好的", false, true)),
            memories = listOf("喜欢实拍"), seen = setOf(video.id),
            home = Anchor(video.id, 1, 173), saved = Anchor(project.id, 0, 54), batch = 2
        )
        val auto = Profile(
            feed = listOf(project), signals = listOf(Signal(project.topic, "点开", 1, project.id)),
            paused = true, home = Anchor(project.id, 0, 36), exhausted = true
        )
        val state = IslandState(real = true, tab = 1, overlay = true, limit = 9, gull = true)
            .toggleBookmark(project).update(manual).copy(auto = true).update(auto)
        val restored = LocalFormat.decode(LocalFormat.encode(state).reversed())
        assertEquals(state, restored)
        assertEquals(auto, restored.profile)
        assertEquals(manual, restored.copy(auto = false).profile)
    }

    @Test fun sharedBookmarkCarriesPublicWorkDetailsWithoutPersonalContext() {
        val privateWork = video.copy(
            reason = "PRIVATE-reason", topic = "PRIVATE-topic", style = "PRIVATE-style", photo = "PRIVATE-photo"
        )
        val p = Profile(
            feed = listOf(privateWork), query = "PRIVATE-query", wish = "PRIVATE-wish",
            messages = listOf(Line("PRIVATE-chat", true)), memories = listOf("PRIVATE-memory"),
            less = setOf("PRIVATE-less"), hidden = mapOf(project.id to "PRIVATE-hidden")
        )
        val state = IslandState(real = true).update(p).toggleBookmark(privateWork)
        assertTrue(state.profile.signals.isEmpty())
        val other = state.copy(auto = true).update(Profile(query = "另一个档案"))
        val rows = LocalFormat.encode(other)
        assertTrue(rows.single { it.slot == state.slot }.payload.contains("PRIVATE-query"))
        for (row in rows.filterNot { it.slot == state.slot }) {
            assertFalse("Private data in ${row.slot}", row.payload.contains("PRIVATE-"))
        }
        val restored = LocalFormat.decode(rows)
        val shared = restored.bookmarks.single()
        assertEquals(video.title, shared.title)
        assertEquals(video.url, shared.url)
        assertEquals(video.id, shared.id)
        assertTrue(shared.reason.isEmpty() && shared.style.isEmpty() && shared.topic.isEmpty())
        assertFalse(restored.profile.preference(true).contains("PRIVATE-"))
        assertEquals(p, restored.copy(auto = false).profile)
    }

    @Test fun removingInManualModeDoesNotEraseOrDoubleTheAutomaticSignal() {
        val auto = IslandState(real = true, auto = true).toggleBookmark(video)
        assertEquals(mapOf(video.topic to 4), auto.profile.weights())
        val alias = video.copy(url = video.url + "?spm_id_from=333")
        val manual = auto.copy(auto = false).toggleBookmark(alias)
        assertTrue(manual.bookmarks.isEmpty())
        assertTrue(manual.profile.signals.isEmpty())
        val back = manual.copy(auto = true)
        assertEquals(auto.profile, back.profile)
        val again = back.toggleBookmark(alias)
        assertEquals(auto.profile.signals, again.profile.signals)
        val opened = again.update(again.profile.note(true, Signal(video.topic, "点开", 1, video.id)))
        val removed = opened.toggleBookmark(video)
        assertTrue(removed.bookmarks.isEmpty())
        assertEquals(mapOf(video.topic to 1), removed.profile.weights())
    }

    @Test fun pausedOrWrongModeBookmarksAreStillSharedWithoutTraining() {
        val live = IslandState(real = true, auto = true)
        val paused = live.update(Profile(paused = true)).toggleBookmark(video)
        assertEquals(video.id, paused.bookmarks.single().id)
        assertTrue(paused.profile.signals.isEmpty())
        val demo = video.copy(demo = true)
        assertTrue(live.toggleBookmark(demo).profile.signals.isEmpty())
        assertTrue(live.copy(real = false).toggleBookmark(video).profile.signals.isEmpty())
        val sample = live.copy(real = false).toggleBookmark(demo)
        assertEquals(mapOf(video.topic to 4), sample.profile.weights())
        assertTrue(sample.copy(real = true).profile.signals.isEmpty())
    }

    @Test fun learningIgnoresManualPausedBlankAndRepeatedOpens() {
        val base = Profile(wish = "仅手动修改的愿望")
        val click = Signal(video.topic, "点开", 1, video.id)
        assertEquals(base, base.note(false, click))
        assertEquals(base, base.note(true, click.copy(topic = "  ")))
        val once = base.note(true, click)
        assertEquals(base.wish, once.wish)
        assertEquals(mapOf(video.topic to 1), once.weights())
        assertEquals(once, once.note(true, click.copy(topic = "被重新分类")))
        val paused = once.copy(paused = true)
        assertEquals(paused, paused.note(true, click.copy(work = "另一条")))
        val resumed = paused.copy(paused = false).note(true, click.copy(work = "另一条"))
        assertEquals(mapOf(video.topic to 2), resumed.weights())
    }

    @Test fun weightsSaturateAtBothEndsAndOnlyTheLastTwoHundredEventsCount() {
        val old = Signal("已过期", "点开", 1, "old")
        val profile = (1..200).fold(Profile(signals = listOf(old))) { p, n ->
            p.note(true, if (n % 2 == 0) Signal("摄影", "点开", 1, "work$n")
                         else Signal("编程", "隐藏", -2, "work$n"))
        }
        assertEquals(200, profile.signals.size)
        assertFalse(old in profile.signals)
        assertEquals(mapOf("摄影" to 10, "编程" to -10), profile.weights())
    }

    @Test fun clearingLearnedSignalsSurvivesRestartWithoutRelearningFromSavedWorks() {
        val trained = IslandState(real = true, auto = true).toggleBookmark(project)
        val candidates = listOf(video, project)
        assertEquals(listOf(project, video), trained.profile.rank(candidates, true))
        assertEquals(candidates, trained.profile.rank(candidates, false))
        val cleared = trained.update(trained.profile.copy(signals = emptyList()))
        val restored = LocalFormat.decode(LocalFormat.encode(cleared))
        assertEquals(project.id, restored.bookmarks.single().id)
        assertTrue(restored.profile.weights().isEmpty())
        assertEquals(candidates, restored.profile.rank(candidates, true))
    }

    @Test fun preferenceOnlyExposesSummariesAndOmitsLearnedTopicsInManualMode() {
        val p = Profile(
            query = "RAW-query", messages = listOf(Line("RAW-chat", true)),
            hidden = mapOf("RAW-id" to "RAW-title"), seen = setOf("RAW-seen"),
            signals = listOf(Signal("古建", "点开", 1, "RAW-work")),
            memories = listOf("旧记忆", "甲", "乙", "丙", "最新记忆")
        )
        assertFalse(p.preference(false).contains("古建"))
        assertTrue(p.preference(true).contains("古建"))
        for (auto in listOf(false, true)) {
            val summary = p.preference(auto)
            assertFalse(summary.contains("RAW-"))
            assertFalse(summary.contains("旧记忆"))
            assertTrue(summary.contains("最新记忆"))
        }
    }

    @Test fun currentIntentBeatsSixOlderHitsEvenWithOpposingLearnedWeights() {
        val old = (1..6).map { project.copy(url = "https://github.com/owner/repo$it") }
        val fresh = (1..6).map { video.copy(url = video.url + "?p=$it") }
        val p = Profile(
            wish = "编程", query = "今天想看摄影",
            signals = listOf(Signal("编程", "收藏", 10), Signal("摄影", "少看", -10))
        )
        for (auto in listOf(false, true)) {
            assertEquals(fresh, p.rank(old + fresh, auto).take(6))
            assertEquals(fresh.take(2), p.copy(feed = old).rank(fresh.take(2), auto))
        }
    }

    @Test fun currentIntentStillWinsWhenTheMatchingStyleWasPreviouslyReduced() {
        val p = Profile(
            wish = "编程", query = "今天想看摄影", less = setOf(video.style),
            signals = listOf(Signal("编程", "收藏", 10), Signal("摄影", "少看", -10))
        )
        val tutorial = video.copy(url = video.url + "?p=2", style = "教程")
        assertEquals(
            listOf(tutorial, video, project),
            p.rank(listOf(project, video, tutorial), auto = true)
        )
    }

    @Test fun exclusionTermsCannotSpanSeparateWorkFields() {
        val p = Profile(avoid = "直播带货")
        val first = video.copy(title = "摄影师的第一次直播", style = "带货分析")
        val second = project.copy(style = "直播", topic = "带货分析")
        val banned = video.copy(url = video.url + "?p=2", title = "直播带货入门")
        assertEquals(listOf(first, second), p.rank(listOf(first, second, banned), auto = true))
    }

    @Test fun explicitExclusionsOverrideStrongSignalsAndTopicMatches() {
        val p = Profile(
            query = "编程", wish = "编程", avoid = " 导购、广告，SPAM,抽奖\n带货；卖课 ",
            signals = listOf(Signal("编程", "收藏", 10))
        )
        for (term in listOf("导购", "广告", "spam", "抽奖", "带货", "卖课")) {
            for (banned in listOf(project.copy(title = "最新$term"), project.copy(style = term),
                                  project.copy(topic = term))) {
                for (auto in listOf(false, true)) {
                    assertEquals(listOf(video), p.rank(listOf(banned, video), auto))
                }
            }
        }
    }

    @Test fun rankingDeduplicatesTrackingAliasesWhileHidingOnlyTheSelectedPart() {
        val tracked = video.copy(url = video.url + "?spm_id_from=333&p=1")
        val partTwo = video.copy(url = video.url + "?p=2")
        val candidates = listOf(video, tracked, partTwo)
        val base = Profile()
        assertEquals(listOf(video, partTwo), base.rank(candidates, false))
        val hidden = base.copy(hidden = mapOf(tracked.id to tracked.title))
        assertEquals(listOf(partTwo), hidden.rank(candidates, true))
        assertEquals(listOf(video, partTwo), hidden.copy(hidden = emptyMap()).rank(candidates, true))
    }

    @Test fun reducingOneStyleDoesNotBanTheTopicOrDisturbTies() {
        val alternative = video.copy(url = video.url + "?p=2", style = "教学")
        val candidates = listOf(video, alternative, project)
        val p = Profile(less = setOf(video.style))
        assertEquals(listOf(alternative, project, video), p.rank(candidates, false))
        assertEquals(candidates, p.copy(less = emptySet()).rank(candidates, false))
    }

    @Test fun activeFiltersMustAllMatch() {
        val p = Profile(source = "B站", format = "视频", topic = "摄影")
        assertTrue(p.accepts(video))
        assertFalse(p.accepts(video.copy(url = "https://youtu.be/1oB1oDrDkHM")))
        assertFalse(p.accepts(video.copy(url = "https://www.bilibili.com/opus/455121707084189523")))
        assertFalse(p.accepts(video.copy(topic = "自然")))
        assertTrue(Profile().accepts(project))
    }
}
