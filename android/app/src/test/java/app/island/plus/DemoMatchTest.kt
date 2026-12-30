package app.island.plus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoMatchTest {
    private val works = Demo.items
    private fun results(text: String) = works.filter(DemoMatch(text)::matches)

    @Test fun blankMeansBrowseButAnUnmatchedRequestCannotFillTheFeed() {
        assertEquals(works, results("  "))
        for (query in listOf("我想看", "量子水母", "摄影 夜间街拍", "GitHub火星漫游", "手冲咖啡烘焙机")) {
            assertTrue(query, results(query).isEmpty())
        }
    }

    @Test fun platformAndTopicIntersectEvenWhenUsersTypeSpacesOrAliases() {
        val expected = works.filter { it.source == "B站" && it.topic == "摄影" }
        assertTrue(expected.isNotEmpty())
        for (query in listOf("B站摄影", "b 站的摄影", "哔哩哔哩 摄影", "请帮我找一些 BiliBili 上的摄影视频")) {
            assertEquals(query, expected, results(query))
        }
        assertTrue(results("GitHub 摄影").isEmpty())
    }

    @Test fun alternativesWithinOneDimensionDoNotBroadenOtherDimensions() {
        val expected = works.filter {
            it.source in setOf("B站", "YouTube") && it.topic in setOf("摄影", "手作") && it.kind == "视频"
        }
        assertTrue(expected.map { it.source }.distinct().size == 2)
        assertTrue(expected.map { it.topic }.distinct().size == 2)
        assertEquals(expected, results("B站或YouTube的摄影、手作视频"))
        assertEquals(works.filter { it.topic in setOf("摄影", "编程") }, results("摄影和编程"))
        assertNull(DemoMatch("摄影或编程").positiveTopic)
    }

    @Test fun explicitNegationDoesNotTeachTheRejectedTopic() {
        val expected = works.filter { it.topic == "编程" }
        for (query in listOf("不想看摄影，只想看编程", "摄影先不看，改看编程", "想看编程，别推荐摄影", "不看摄影只看编程")) {
            assertEquals(query, expected, results(query))
            assertEquals(query, "编程", DemoMatch(query).positiveTopic)
        }
        assertNull(DemoMatch("我对摄影不感兴趣").positiveTopic)
        assertNull(DemoMatch("不喜欢摄影").positiveTopic)
        assertNull(DemoMatch("摄影，不要摄影").positiveTopic)
        assertTrue(results("摄影，不要摄影").isEmpty())
    }

    @Test fun exclusionsCanRemoveOnlyOnePlatformOrOneDetail() {
        val notPhotos = works.filterNot { it.topic == "摄影" }
        assertEquals(notPhotos, results("不看摄影"))
        val notBili = works.filter { it.topic == "摄影" && it.source != "B站" }
        assertEquals(notBili, results("摄影，排除B站"))
        assertEquals(works.filter { it.source == "B站" && "水温" in it.title }, results("手冲咖啡，不要V60"))
        assertEquals(works.filterNot { it.source == "B站" && it.topic == "摄影" }, results("避开B站摄影"))
    }

    @Test fun keepExactExpressionsNamesFormatsAndFineGrainedDetails() {
        val v60 = works.single { "V60" in it.title }
        val temperature = works.single { "水温" in it.title }
        assertEquals(listOf(v60, temperature), results("手冲咖啡"))
        assertEquals(listOf(v60), results("手冲咖啡 视频"))
        assertEquals(listOf(temperature), results("手冲咖啡水温实测"))
        assertEquals(listOf(temperature), results("B站手冲咖啡 图文"))
        assertEquals(listOf(v60), results("james hoffmann"))
        assertEquals(works.filter { "Kotlin" in it.title }, results("GitHub 上的 Kotlin 项目"))
        assertEquals(works.filter { "竹林听雨" in it.title }, results("竹林听雨"))
    }

    @Test fun everyDemoSuggestionFindsSomeWorkAndAiIsNotAnEnglishSubstring() {
        for (query in listOf("摄影", "手冲咖啡", "编程", "手作", "自然")) {
            assertFalse(query, results(query).isEmpty())
        }
        assertNull(DemoMatch("train").positiveTopic)
        assertEquals("AI", DemoMatch("我想看ai").positiveTopic)
    }

    @Test fun applyingThenRemovingAFilterKeepsTheOriginalQueryAndHiddenExclusions() {
        val p = Profile(query = "手冲咖啡")
        fun filtered(profile: Profile) = profile.rank(works, false).filter(profile::accepts)
            .filter(DemoMatch(profile.query)::matches)
        assertTrue(filtered(p.copy(source = "GitHub")).isEmpty())
        assertEquals(results(p.query), filtered(p))
        val hidden = filtered(p).first()
        assertEquals(filtered(p).drop(1), filtered(p.copy(hidden = mapOf(hidden.id to hidden.title))))
    }
}
