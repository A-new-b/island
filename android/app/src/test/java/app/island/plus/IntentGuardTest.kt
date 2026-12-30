package app.island.plus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentGuardTest {
    private val photo = Work(
        "https://www.bilibili.com/video/BV1ncLw6LEiD/", "街头找光", "摄影", "实拍",
        "看摄影师如何选择机位", "camera"
    )
    private val code = Work(
        "https://github.com/android/nowinandroid", "离线列表", "编程", "开源示例",
        "从代码看数据流", "pc"
    )

    @Test fun t02ExplicitRejectionWinsOverHistoryInEitherMode() {
        val p = Profile(
            query = "想看摄影，不看编程", wish = "编程",
            signals = listOf(Signal("摄影", "点开", 1), Signal("编程", "收藏", 4))
        )
        for (auto in listOf(false, true)) {
            assertEquals(listOf(photo), p.rank(listOf(code, photo), auto))
            assertTrue(p.rank(listOf(code), auto).isEmpty())
            // A new request supersedes the previous temporary instruction.
            assertEquals(listOf(code), p.rank(listOf(code, photo), auto, "想看编程，不看摄影"))
        }
    }

    @Test fun negatedMentionsAreNotPositiveSignals() {
        for (query in listOf(
            "编程先不看，想看摄影", "暂时不想看编程，只想看摄影", "想看摄影，别给我推荐编程",
            "不看编程只看摄影", "摄影，排除编程相关内容", "我对编程不感兴趣。改看摄影"
        )) {
            val guard = DemoMatch(query)
            assertTrue(query, guard.excludes(code))
            assertFalse(query, guard.excludes(photo))
            assertFalse(query, guard.boosts("编程"))
            assertTrue(query, guard.boosts("摄影"))
            assertEquals(query, "摄影", guard.positiveTopic)
        }
    }

    @Test fun negativeStyleCannotBanAnEntirePositiveTopic() {
        val guard = DemoMatch("摄影，不看导购")
        assertTrue(guard.boosts("摄影"))
        assertFalse(guard.boosts("导购"))
        assertFalse(guard.excludes(photo))
        assertTrue(guard.excludes(photo.copy(title = "镜头导购清单")))
        assertTrue(guard.excludes(photo.copy(style = "器材导购")))
        assertTrue(guard.excludes(photo.copy(topic = "镜头导购")))
    }

    @Test fun noBanFromExplanationsFieldJoinsOrDisclaimers() {
        val guard = DemoMatch("摄影，不看导购")
        assertFalse(guard.excludes(photo.copy(reason = "按你的要求避开器材导购")))
        assertFalse(guard.excludes(photo.copy(title = "镜头导", style = "购物")))
        for (title in listOf("非导购实拍", "这不是导购", "拒绝导购，聊聊构图", "不含任何导购")) {
            assertFalse(title, guard.excludes(photo.copy(title = title)))
        }
        assertTrue(guard.excludes(photo.copy(title = "非导购？本期附镜头导购表")))
    }

    @Test fun newTopicsAreNotRequiredToAppearInTheDemoDictionary() {
        val guard = DemoMatch("想看潮汐锁定的模拟，量子光学暂时不看")
        assertTrue(guard.boosts("潮汐锁定"))
        assertFalse(guard.boosts("量子光学"))
        assertTrue(guard.excludes(code.copy(topic = "量子光学")))
        val unexpectedTag = photo.copy(topic = "行星动力学", title = "地月轨道可视化")
        assertFalse(guard.excludes(unexpectedTag))
        assertFalse(guard.matches(unexpectedTag))
        assertEquals(listOf(unexpectedTag), Profile().rank(listOf(unexpectedTag), false, "潮汐锁定"))
    }

    @Test fun processEachExplicitExclusionIncludingCustomLists() {
        val guard = DemoMatch("找街拍，不要器材测评、导购和广告；还要避开卖课，别推荐抽奖")
        for (term in listOf("器材测评", "导购", "广告", "卖课", "抽奖")) {
            assertTrue(term, guard.excludes(photo.copy(style = term)))
            assertFalse(term, guard.boosts(term))
        }
        assertFalse(guard.excludes(photo.copy(title = "街拍常用器材")))
        assertTrue(guard.boosts("街拍"))
    }

    @Test fun aSourceScopedBanDoesNotBecomeAGlobalBan() {
        val guard = DemoMatch("想看摄影，避开B站摄影")
        assertTrue(guard.excludes(photo))
        assertFalse(guard.excludes(photo.copy(url = "https://sspai.com/post/79795")))
        assertFalse(guard.excludes(photo.copy(topic = "风景")))
        assertTrue(guard.boosts("摄影"))
        assertTrue(DemoMatch("不要 GitHub").excludes(code))
        assertFalse(DemoMatch("不看视频").excludes(code))
    }

    @Test fun respectLiteralPunctuationAndLatinTokenBoundaries() {
        val guard = DemoMatch("想看 Kotlin，不看 AI、Java、C++")
        assertTrue(guard.boosts("kOtLiN"))
        assertFalse(guard.boosts("AI"))
        assertFalse(guard.excludes(code.copy(title = "Training with JavaScript")))
        for (term in listOf("AI辅助", "Java 入门", "C++17")) {
            assertTrue(term, guard.excludes(code.copy(title = term)))
        }
        assertFalse(DemoMatch("train").boosts("AI"))
    }

    @Test fun preferenceToSeeLessOrIncompleteNegativeDoesNotHardBlockLiveWorks() {
        for (query in listOf("", "我不想看", "少看编程", "并非不看编程", "不是不喜欢编程")) {
            assertFalse(query, DemoMatch(query).excludes(code))
        }
        assertFalse(DemoMatch("少看编程").boosts("编程"))
        assertFalse(DemoMatch("摄影").boosts("  "))
    }

    @Test fun directConflictHasNoPositiveBonusAndNoAutomaticLearning() {
        val guard = DemoMatch("这次想看摄影，但不要摄影")
        assertFalse(guard.boosts("摄影"))
        assertTrue(guard.excludes(photo))
        assertNull(guard.positiveTopic)
    }
}
