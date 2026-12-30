package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class SeedTextTest {
    @Test fun ordinaryChineseAndProgrammingTopicsArePreserved() {
        for (term in listOf(
            "雨天街拍实录", "星野摄影、长曝光", "手冲咖啡 V60", "AI编程", "Kotlin", "AI",
            "C++", "C#", "F#", ".NET", "Node.js", "ASP.NET", "Android 开发", "machine-learning",
            "open-source", "task-manager", "Lens", "r100", "摄影与构图"
        )) assertEquals(term, term, SeedText.clean(term))
        assertEquals("AI 摄影", SeedText.clean(" ＡＩ　\t摄影 "))
    }

    @Test fun unsafeSuffixesDoNotTurnIntoTopicsOrPartialCredentials() {
        val tails = listOf(
            "https://example.org/AI?session=private", "www.example.org/编程", "b23.tv/ABC",
            "example.org/path?a=1", "https%3A%2F%2Fexample.org", "xsec_token=DEMO",
            "Bearer DEMO", "API-Key: DEMO", "cookie: DEMO", "github_pat_FAKE_VALUE",
            "ghp_demoForTest", "sk-" + "DemoOnly", "密码：DEMO", "访问令牌：DEMO",
            "UID123456", "BV1Q541167Qg", "av1234", "local:short:marker",
            "作者：编程", "账号：开发", "附言：编程", "备注：AI", "复制这条打开客户端",
            "<a href='https://example.org'>程序设计</a>", "12345678901"
        )
        for (tail in tails) {
            val actual = SeedText.clean("摄影 $tail")
            assertEquals(tail, "摄影", actual)
        }
        assertEquals("摄影", SeedText.clean("摄影 https://example.org/a?secret=DEMO", 8))
    }

    @Test fun pathsEmailsAndHandlesAreNotReturnedAsMaterial() {
        val result = SeedText.clean("Owner42/Lens by @SampleUser for reader@example.org, photo editor")
        assertTrue(result.contains("photo editor"))
        for (privateText in listOf("Owner42", "Lens", "SampleUser", "reader", "example.org", "@", "/")) {
            assertFalse(privateText, result.contains(privateText))
        }
        assertEquals("", SeedText.clean("Owner42/archive"))
        assertEquals("", SeedText.clean("username: PrivateHandle"))
        assertEquals("", SeedText.clean("账号持有人 | 摄影"))
        assertEquals("摄影", SeedText.clean("摄影 ＠SomeAccount"))
        assertEquals("摄影", SeedText.clean("摄影 https://example.org/AI?user=Account"))
    }

    @Test fun wideCharactersInvisibleMarkersAndMultilineNotesStayLocal() {
        assertEquals("街拍", SeedText.clean("街拍 ＵＩＤ：PRIVATE"))
        assertEquals("街拍", SeedText.clean("街拍 h\u200Bttps://example.org/PRIVATE"))
        assertEquals("街拍", SeedText.clean("街拍 附\u200B言：PRIVATE"))
        for (separator in listOf("\n", "\r\n", "\u2028", "\u2029")) {
            assertEquals("街拍", SeedText.clean("街拍" + separator + "PRIVATE"))
        }
    }

    @Test fun limitsApplyAfterCleaningAndDoNotSplitAnEmoji() {
        assertEquals("", SeedText.clean("内容", 0))
        assertEquals("", SeedText.clean("内容", -5))
        assertEquals("", SeedText.clean("甲".repeat(4097)))
        assertEquals("AI", SeedText.clean("AI😀摄影", 3))
        assertEquals(140, SeedText.clean("甲".repeat(150)).length)
        assertEquals(1024, SeedText.clean("甲".repeat(1100), Int.MAX_VALUE).length)
        assertEquals("", SeedText.clean(" ".repeat(90)))
    }

    @Test fun privateShareSuffixesCannotInfluencePreviewOrSimilarity() {
        val item = InterestSeed(
            id = "gh:someone/lens", source = "GitHub", title = "Lens",
            summary = "街头摄影 附言：AI编程", hints = listOf("Kotlin", "UID12345", "author/account"),
            tags = listOf("摄影", "uid12345", "ghp_test", "account:demo", "user@example.org")
        )
        val suggestions = InterestRules.suggest(item)
        assertTrue("街头摄影" in suggestions && "Kotlin" in suggestions)
        assertFalse(suggestions.any { it in listOf("编程", "AI", "UID12345", "author/account") })
        val confirmed = InterestRules.merge(emptyList(), listOf(item), 10L)
        assertEquals(listOf("摄影"), InterestRules.terms(confirmed))
        val query = InterestRules.similarQuery(confirmed.single().items.single())
        assertTrue(query.contains("街头摄影"))
        for (s in listOf("someone", "附言", "编程", "AI", "uid", "ghp_", "account", "example.org")) {
            assertFalse(s, query.contains(s, ignoreCase = true))
        }
    }
}
