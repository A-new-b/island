package app.island.plus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesTest {
    @Test fun fallbackSearchIdentifiersStripTrackingAndNeverInventATitle() {
        val bv = SearchHint.from("https://m.bilibili.com/video/BV1ncLw6LEiD/?p=2&ts=PRIVATE")
        assertEquals(SearchHint("BV 号", "BV1ncLw6LEiD", "B 站"), bv)
        assertEquals("复制 BV 号", bv?.copyAction)
        assertEquals("av32809", SearchHint.from("https://www.bilibili.com/video/av32809")?.text)
        val repo = SearchHint.from("https://github.com/Prof18/RSS-Parser/releases/tag/6.2.0?token=PRIVATE")
        assertEquals(SearchHint("仓库名", "prof18/rss-parser", "GitHub"), repo)
        assertEquals("复制仓库名", repo?.copyAction)
        assertNull(SearchHint.from("https://github.com/Prof18"))
        assertNull(SearchHint.from("https://github.com.example.org/Prof18/RSS-Parser"))
        assertNull(SearchHint.from("https://www.bilibili.com/opus/455121707084189523"))
        assertNull(SearchHint.from("https://example.org/video/BV1ncLw6LEiD"))
        assertNull(SearchHint.from("https://mp.weixin.qq.com/s/sYilAfmnP29AQ9Z3ZShCUg"))
    }

    @Test fun workAndDirectClassificationStayConsistentAcrossCopiesAndRestore() {
        val samples = Demo.items + listOf("https://github.com/", "https://b23.tv/abc",
            "https://www.bilibili.com/video/BV1ncLw6LEiD/?p=2", "https://youtu.be/1oB1oDrDkHM", "bad-url"
        ).map { Demo.items.first().copy(url = it) }
        val state = IslandState().update(Profile(feed = samples))
        for (w in LocalFormat.decode(LocalFormat.encode(state)).profile.feed) {
            assertEquals(Sources.identity(w.url) ?: w.url, w.id)
            assertEquals(Sources.name(w.url), w.source)
            assertEquals(Sources.kind(w.url), w.kind)
        }
        assertTrue(LocalFormat.encode(state).none { it.payload.contains("\"address\":") })
    }

    private val video = "https://www.bilibili.com/video/BV1ncLw6LEiD/"
    private val note = "68c3e15a000000001b022342"
    private val youtube = "1oB1oDrDkHM"

    private fun id(url: String): String = requireNotNull(Sources.identity(url)) { url }

    private fun reject(vararg urls: String) {
        for (url in urls) assertNull(url, Sources.identity(url))
    }

    @Test fun demoHasDistinctRealWorkLinksAndCoversAllSixSources() {
        val items = Demo.items
        val sources = setOf("B站", "小红书", "微信公众号", "YouTube", "GitHub", "博客")
        assertEquals(23, items.size)
        for (topic in listOf("摄影", "编程", "AI", "生活")) {
            assertTrue(topic, items.count { it.topic == topic && DemoMatch(topic).matches(it) } >= 2)
        }
        assertEquals(sources, items.take(6).map { Sources.name(it.url) }.toSet())
        assertTrue(items.groupBy { Sources.name(it.url) }.values.all { it.size >= 2 })
        assertEquals(items.size, items.map { id(it.url) }.toSet().size)
        val photos = setOf("lake", "mac", "coffee2", "forest", "wood", "ice", "pc", "book", "alps",
            "camera", "coffee", "work", "city", "peak", "desk")
        items.forEach {
            assertTrue(it.demo && it.photo in photos)
            assertTrue(it.title.isNotBlank() && it.reason.isNotBlank() && it.topic.isNotBlank())
        }
    }

    @Test fun fixtureAKeepsSixFreshWorksAheadOfOldFavorites() {
        val old = Demo.items.take(6).map { it.copy(topic = "旧爱好") }
        val next = Demo.items.drop(6).take(6).map { it.copy(topic = "新主题", style = "同一种表达") }
        val profile = Profile(feed = old, wish = "旧爱好", query = "这次想看新主题",
            signals = listOf(Signal("旧爱好", "收藏", 10)))
        for (auto in listOf(false, true)) {
            val ranked = profile.rank(old + next, auto)
            assertEquals(12, ranked.size)
            assertEquals(next.map { id(it.url) }.toSet(), ranked.take(6).map { id(it.url) }.toSet())
            assertEquals(next.take(2), profile.rank(next.take(2), auto))
        }
    }

    @Test fun fixtureBRejectsHomeAndDeduplicatesTheTwoOriginalVideoLinks() {
        val batch = listOf("https://www.bilibili.com/", video, "$video?spm_id_from=333")
        assertEquals(listOf(video), batch.filter { Sources.identity(it) != null }.distinctBy(::id))
        assertEquals(id(video), id("https://m.bilibili.com/video/BV1ncLw6LEiD?p=1&t=32"))
        assertNotEquals(id(video), id("${video}?p=2"))
        assertNotEquals(id("${video}?p=3"), id("${video}?p=2"))
        assertEquals("视频", Sources.kind(video))
        assertEquals("图文", Sources.kind("https://www.bilibili.com/opus/455121707084189523"))
        assertEquals(id("https://t.bilibili.com/111111"), id("https://www.bilibili.com/opus/111111"))
        reject("${video}?p=2&p=3", "${video}?p=0", "${video}?p", "https://www.bilibili.com/video/",
            "https://search.bilibili.com/all?keyword=abc", "https://www.bilibili.com/video/BV1/",
            "https://space.bilibili.com/12345", "https://b23.tv/unknown")
    }

    @Test fun youtubeAliasesMapToOneVideoAndNotToAnEntirePlaylist() {
        val urls = listOf(
            "https://www.youtube.com/watch?v=$youtube&list=abc&t=12",
            "https://m.youtube.com/shorts/$youtube?si=abc",
            "https://youtu.be/$youtube?t=23",
            "https://www.youtube.com/embed/$youtube"
        )
        assertEquals(1, urls.map(::id).toSet().size)
        assertTrue(urls.all { Sources.name(it) == "YouTube" && Sources.kind(it) == "视频" })
        reject("https://www.youtube.com/@android", "https://youtube.com/watch?list=abc",
            "https://www.youtube.com/playlist?list=12345678901", "https://youtu.be/short",
            "https://www.youtube.com/watch?v=$youtube&v=$youtube")
    }

    @Test fun noteAndWeChatCompareByWorkWithoutDroppingOriginalQueryParameters() {
        val full = "https://www.xiaohongshu.com/discovery/item/$note?type=video&share_source=sample"
        val work = Demo.items.first { it.url.contains(note) }.copy(url = full)
        assertEquals(id("https://www.xiaohongshu.com/explore/$note"), id(work.url))
        assertEquals("视频", Sources.kind(work.url))
        assertEquals(full, work.url)
        val wx = "https://mp.weixin.qq.com/s?__biz=ABC%3D%3D&mid=101"
        assertEquals(id("$wx&idx=1&scene=3"), id("$wx&idx=1&scene=7"))
        assertNotEquals(id("$wx&idx=1"), id("$wx&idx=2"))
        assertEquals("微信公众号", Sources.name("$wx&idx=1"))
        reject(wx, "$wx&idx=0", "https://mp.weixin.qq.com/s/", "https://mp.weixin.qq.com/mp/homepage?id=1",
            "https://www.xiaohongshu.com/explore", "https://www.xiaohongshu.com/user/profile/$note",
            "https://www.xiaohongshu.com/search_result?keyword=photo", "https://xhslink.com/a/xyz")
    }

    @Test fun githubDistinguishesProjectsTagsAndIndividualDiscussions() {
        val project = "https://github.com/prof18/RSS-Parser"
        assertEquals("项目", Sources.kind(project))
        assertEquals(id(project), id("https://github.com/PROF18/rss-parser.git/#readme"))
        assertNotEquals(id(project), id("$project/releases/tag/6.2.0"))
        assertNotEquals(id("$project/releases/tag/vOne"), id("$project/releases/tag/vone"))
        assertNotEquals(id("$project/issues/42"), id("$project/discussions/42"))
        reject("https://github.com/prof18", "https://github.com/topics/android",
            "https://github.com/search?q=photo", "https://github.com/settings/profile",
            "$project/releases", "$project/releases/latest", "$project/discussions")
    }

    @Test fun blogRemovesTrackingButKeepsIdentifiersAndPaginationOfTheArticle() {
        val post = "https://example.org/posts/a-guide"
        assertEquals(id(post), id("$post/?utm_campaign=test&gclid=123#heading"))
        assertEquals(id("$post?id=1&part=2"), id("$post?part=2&id=1"))
        assertNotEquals(id("$post?id=1"), id("$post?id=2"))
        assertNotNull(Sources.identity("https://example.org/?p=120"))
        reject("https://example.org/", "https://example.org/index.html",
            "https://example.org/tags/photo", "https://example.org/search/coffee",
            "https://example.org/page/2", "https://example.org/redirect?url=https://github.com",
            "https://example.org/download.apk", "https://www.google.com/search?q=island")
    }

    @Test fun malformedUnsafeAndDisguisedLinksCannotBecomeBlogPosts() {
        reject("", "not a url", "file:///sdcard/note", "javascript:alert(1)", "intent://open/#Intent;end",
            "http://example.org/blog/post", "https://127.0.0.1/path", "https://[::1]/path",
            "https://localhost/path", "https://local.lan/path", "https://example.org:8443/article",
            "https://github.com@evil.org/owner/project", "https://www.youtube.com.evil.org/watch?v=$youtube",
            "https://example.org/unsafe%0D%0A", "https://example.org/a%2Fb", "https://example.org/a/../post",
            "https://example.org/%2e%2e/post", "https://example.org/path%zz", "https://example.org/a\\b",
            "https://example.org/a b", "https://example.org/" + "x".repeat(4096))
    }
}
