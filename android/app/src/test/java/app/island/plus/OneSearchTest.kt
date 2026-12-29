package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class OneSearchTest {
    private fun turn(p: Profile, text: String, success: Boolean = true) =
        Dialogue.end(Dialogue.begin(p, text), text, "收到", false, true, success)

    @Test fun acknowledgedFollowUpUsesTheSameSiteForHintsDispatchAndRelaxation() {
        val original = turn(Profile(source = "博客"), "只找 GitHub 开源阅读器")
        val history = turn(original, "再找两条")
        val site = RequestedSource.forTurn(history.messages, "还有吗")
        assertEquals("GitHub", site)
        assertTrue(RequestedSource.conflicts(original.source, site))
        val retry = Relaxation("还有吗", listOf(repo, blog), site)
        val once = history.forQuestion(retry.requested, true)
        assertEquals(site, once.source)
        assertEquals(listOf(repo), Browse.matches(once, retry.choices, false, retry.query, true, retry.requested))
        assertEquals("博客", once.resumeList().source)
    }

    @Test fun laterRequestCanReplaceOrCancelAnInheritedPlatform() {
        val original = turn(Profile(), "只找 GitHub 开源阅读器")
        assertEquals("B站", RequestedSource.forTurn(original.messages, "只看 B站"))
        assertNull(RequestedSource.forTurn(original.messages, "不要 GitHub"))
        assertNull(RequestedSource.forTurn(original.messages, "新话题，街拍"))
        assertNull(RequestedSource.forTurn(original.messages, "摄影"))
        assertNull(RequestedSource.forTurn(turn(original, "不要 GitHub").messages, "再来两个"))
        assertNull(RequestedSource.forTurn(turn(original, "再来两个", false).messages, "继续"))
        assertEquals("博客", RequestedSource.forTurn(turn(original, "只看博客").messages, "再来两个"))
    }

    @Test fun oneClearDestinationOnly() {
        for ((input, site) in mapOf(
            "只找 GitHub 开源阅读器" to "GitHub", "请只在 B 站上找街拍" to "B站",
            "只找 B 站摄影" to "B站", "B站街拍，不要器材导购" to "B站", "只看博客" to "博客",
            "只找小红书的图文" to "小红书", "只在公众号找摄影" to "微信公众号", "只看 YouTube" to "YouTube",
            "换成 GitHub" to "GitHub", "只找 GitHub" to "GitHub", "来源：微信公众号" to "微信公众号"
        )) assertEquals(input, site, RequestedSource.read(input))
        for (input in listOf("不看 B站", "介绍 GitHub 的 B 站视频", "GitHub Actions 教程", "博客搭建",
            "GitHub 和 YouTube", "我想了解 B站 的产品体验", "B站先不看", "B站以外", "别推荐公众号",
            "请介绍 GitHub", "b站之外的摄影", "只看githubusercontent", "找".repeat(590) + "短片 GitHub")) {
            assertNull(input, RequestedSource.read(input))
        }
    }

    @Test fun aRequestedSourceCannotSilentlySpendAgainstTheWrongSite() {
        val query = "只找 GitHub"
        val requested = RequestedSource.read(query)
        val p = Profile(feed = listOf(blog), source = "博客", topic = "生活", home = Anchor(blog.id, 1, 69))
        assertTrue(RequestedSource.conflicts(p.source, requested))
        assertFalse(RequestedSource.conflicts("全部", requested))
        val active = p.forQuestion(requested, true)
        assertEquals("GitHub", active.source)
        assertEquals("全部", active.topic)
        assertFalse(active.relaxable(requested))
        assertEquals(listOf(repo), Browse.matches(active, listOf(blog, repo), false, query, true))
        val result = Browse.display(active, listOf(repo), query, false, true, false, freshTask = true)
        val restored = result.resumeList()
        assertEquals(p.feed, restored.feed)
        assertEquals(p.source, restored.source)
        assertEquals(p.topic, restored.topic)
        assertEquals(p.home, restored.home)
        val neutral = p.copy(source = "全部", topic = "全部")
        assertEquals(neutral, neutral.forQuestion(null, false))
        assertEquals(neutral.home, neutral.forQuestion(requested, false).resumeList().home)
    }

    @Test fun explicitDemoSearchSuggestionsAlwaysHaveARealLocalCandidate() {
        for (text in listOf("只找 GitHub", "只找 B 站摄影")) {
            val selected = RequestedSource.read(text)
            val p = Profile().forQuestion(selected, false)
            val found = Browse.matches(p, Demo.items, false, text, false)
            assertTrue(text, found.isNotEmpty() && found.all { it.source == selected })
        }
    }

    @Test fun longTermAvoidanceRespectsExplicitDisclaimers() {
        val p = Profile(avoid = "器材导购")
        val allowed = Demo.items[0].copy(title = "相机街拍，不含器材导购")
        val blocked = Demo.items[1].copy(title = "镜头怎么选？")
        assertEquals(listOf(allowed), p.permitted(listOf(blocked, allowed)))
    }

    private val blog = Demo.items[1].copy(demo = false)
    private val repo = Demo.items[3].copy(demo = false)
    private fun bili(title: String, style: String = "实践") =
        Demo.items.first().copy(title = title, topic = "街拍", style = style, demo = false)

    @Test fun aSpecificRequestNeverIncludesAReviewOnAnotherPlatform() {
        val items = listOf(blog, repo)
        assertEquals(listOf(repo), Browse.matches(Profile(), items, false, "只找 GitHub 开源阅读器", true))
        assertEquals(items, Browse.matches(Profile(), items, false, "介绍 GitHub 的 B 站视频", true))
    }

    @Test fun aCompoundShoppingBanUsesTheSubjectAndTheSalesPitchTogether() {
        val intent = "B站街拍，不想看器材导购"
        val guard = DemoMatch(intent)
        assertTrue(guard.excludes(bili("街拍相机怎么选？五款镜头导购", "器材推荐")))
        assertTrue(guard.excludes(bili("镜头怎么选？")))
        assertTrue(guard.excludes(bili("五款单反横评", "选购指南")))
        assertFalse(guard.excludes(bili("我如何用手机拍夜景，分享取景过程")))
        assertFalse(guard.excludes(bili("相机的逆光实拍，不含导购")))
        assertFalse(guard.excludes(bili("雨天街拍相机设置").copy(reason = "这次不推荐器材导购")))
        assertFalse(guard.excludes(bili("摄影图册选购指南")))
    }
}
