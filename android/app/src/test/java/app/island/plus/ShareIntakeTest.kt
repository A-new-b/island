package app.island.plus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntakeTest {
    private val code = "BV1Q541167Qg"
    private val video = "https://www.bilibili.com/video/$code/"
    private val note = "https://www.xiaohongshu.com/explore/65afbedb000000001e0134c1"

    @Test fun bilibiliTitleUpgradesAnEarlierBareCodeButDifferentPartsStayDistinct() {
        val report = ShareIntake.parse(
            """
            $code
            【雨天街拍实录-哔哩哔哩】 ${video}?spm_id_from=abc
            【街拍的另一种说法】 https://m.bilibili.com/video/$code?p=1
            【雨天街拍续集】 ${video}?p=2&share_source=abc
            """.trimIndent()
        )
        assertEquals(2, report.duplicates)
        assertEquals(0, report.skipped)
        assertEquals(listOf("雨天街拍实录", "雨天街拍续集"), report.items.map { it.title })
        assertEquals(listOf("bili:$code:1", "bili:$code:2"), report.items.map { it.id })
        assertTrue(report.items.all { it.source == "B站" && it.tags.isEmpty() })
    }

    @Test fun plainTitleAndExplicitAuthorInterestsUseOnlyTheSubjectAsMaterial() {
        val report = ShareIntake.parse("去海边拍一次银河\n林老师 | 星野摄影、长曝光\n林老师｜星野摄影、长曝光")
        assertEquals(1, report.duplicates)
        assertEquals(2, report.items.size)
        assertEquals("去海边拍一次银河", report.items.first().title)
        val seed = report.items.last()
        assertEquals("手动", seed.source)
        assertEquals("星野摄影、长曝光", seed.title)
        assertEquals(listOf("星野摄影", "长曝光"), seed.hints)
        assertTrue(seed.tags.isEmpty() && seed.url.isEmpty())
        assertFalse(seed.toString().contains("林老师"))
        assertEquals(seed.id, ShareIntake.parse("林老师 | 星野摄影、长曝光").items.single().id)
    }

    @Test fun bracketOrExplicitLabelCanAppearOnThePreviousLine() {
        val report = ShareIntake.parse("【城市散步】\r\n$video\r\n标题：摄影布光\n$note")
        assertEquals(listOf("城市散步", "摄影布光"), report.items.map { it.title })
        assertEquals(listOf("B站", "小红书"), report.items.map { it.source })
        assertEquals("夜间拍摄", ShareIntake.parse("夜间拍摄 $code").items.single().title)
    }

    @Test fun aBareBvOrShortUrlStaysEditableAndDoesNotInventATitle() {
        val report = ShareIntake.parse("【】 $code\nhttps://b23.tv/S0mEid\nhttp://xhslink.com/a/3JkL45")
        assertEquals(3, report.items.size)
        assertEquals(0, report.skipped)
        assertEquals(video, report.items.first().url)
        assertTrue(report.items.all { it.title.isEmpty() && it.hints.isEmpty() && it.tags.isEmpty() })
        assertTrue(report.items.drop(1).all { it.id.startsWith("local:short:") && it.url.isEmpty() })
        assertEquals(listOf("B站", "B站", "小红书"), report.items.map { it.source })
        assertTrue(report.notice.contains("短链") && report.notice.contains("补充兴趣"))
    }

    @Test fun titledShortLinksDoNotSupplyOutboundUrlsOrFabricatedWorkIds() {
        val report = ShareIntake.parse(
            "【胶片街拍-哔哩哔哩】 https://b23.tv/AbC123?share_source=fake\n" +
                "b23.tv/AbC123\n【摄影构图】 http://xhslink.com/o/AbC123 复制后打开小红书！\n" +
                "【胶片街拍】 $video"
        )
        assertEquals(listOf("胶片街拍", "摄影构图", "胶片街拍"), report.items.map { it.title })
        assertEquals(1, report.duplicates)
        assertTrue(report.items.take(2).all { it.url.isEmpty() && "AbC123" !in it.toString() })
        assertFalse(report.items.toString().contains("fake"))
        assertTrue(report.notice.contains("未展开"))
    }

    @Test fun sixSourceUrlsUseTheExistingWorkIdentitiesAndKeepParametersOutOfTitles() {
        val urls = listOf(
            video, "$note?xsec_token=FAKE_MARKER&xsec_source=pc_share",
            "https://mp.weixin.qq.com/s/sYilAfmnP29AQ9Z3ZShCUg",
            "https://youtu.be/1oB1oDrDkHM?si=FAKE_MARKER",
            "https://github.com/android/nowinandroid",
            "https://www.ruanyifeng.com/blog/2015/12/git-workflow.html"
        )
        val report = ShareIntake.parse(urls.joinToString("\n") { "【示例作品】 $it" })
        assertEquals(listOf("B站", "小红书", "微信公众号", "YouTube", "GitHub", "博客"), report.items.map { it.source })
        assertEquals(urls.map { Sources.identity(it) }, report.items.map { it.id })
        assertEquals(urls, report.items.map { it.url })
        assertTrue(report.items.all { it.title == "示例作品" && it.summary.isEmpty() && it.hints.isEmpty() })
    }

    @Test fun explicitTechnicalTopicsDoNotRequireAnInventedAuthorOrSecondWord() {
        val report = ShareIntake.parse("AI\nKotlin\nPython\nunknownuser\n@AI\ntrain")
        assertEquals(listOf("AI", "Kotlin", "Python"), report.items.map { it.title })
        assertEquals(3, report.skipped)
        assertTrue(ShareIntake.parse("AI $video").items.single().title.isBlank())
    }

    @Test fun bareGithubSharesCanUseOnlyTheCleanRepositoryName() {
        val root = "https://github.com/pilot-owner/kotlin-photo-editor"
        val item = ShareIntake.parse("$root?access=DISCARD").items.single()
        assertEquals("kotlin-photo-editor", item.title)
        val preview = Imports.preview(listOf(item)).single()
        assertEquals(listOf("后期", "Kotlin"), preview.tags)
        val query = InterestRules.similarQuery(preview)
        assertFalse(query.contains("pilot-owner") || query.contains("DISCARD"))
        assertEquals("明确的摄影标题", ShareIntake.parse("$root\n【明确的摄影标题】 $root").items.single().title)
        for (address in listOf("$root/issues/42", "$root/blob/main/file.py",
            "https://github.com/pilot-owner/pilot-owner", "https://github.com/pilot-owner/sk-FAKE_ONLY")) {
            assertTrue(ShareIntake.parse(address).items.single().title.isEmpty())
        }
    }

    @Test fun aFolderCountsOnceAndNeverExpandsItsContents() {
        val report = ShareIntake.parse(
            "https://space.bilibili.com/12345/favlist?fid=98765\nhttps://www.bilibili.com/list/ml98765"
        )
        val seed = report.items.single()
        assertTrue(seed.id.startsWith("local:folder:"))
        assertTrue(seed.title.isEmpty() && seed.url.isEmpty())
        assertFalse(seed.toString().contains("12345"))
        assertTrue(report.notice.contains("未读取夹内作品"))
        assertEquals(1, report.duplicates)
    }

    @Test fun invalidLinksAndNestedIdsAreNotConvertedToManualInterests() {
        val bad = listOf(
            "https://www.bilibili.com/", "https://github.com/android", "https://www.example.org/2025/12/",
            "https://www.youtube.com/results?search_query=$code", "https://example.org/?redirect=$video",
            "https://example.org/video/$code", "https://example.org/away?next=https%3A%2F%2Fb23.tv%2Ffake",
            "https://b23.tv.evil.example/Abc", "http://www.bilibili.com/video/$code/",
            "https://name:pass@b23.tv/Abc", "https://b23.tv/", "https://xhslink.com/a/post/nested",
            "file:///data/$code", "javascript:$video", "https://127.0.0.1/$code", "https://b23.tv/%GG"
        )
        val report = ShareIntake.parse(bad.joinToString("\n"))
        assertTrue(report.items.isEmpty())
        assertEquals(bad.size, report.skipped)
        assertTrue(report.notice.contains("不支持") && report.notice.contains("每行"))
    }

    @Test fun suspiciousPrefixesNeverBecomeShareTitles() {
        val prefixes = listOf(
            "复制本条打开小红书", "口令【ZXTest12】", "@SampleUser", "UID12345", "作者：林老师",
            "无标题", "待补充兴趣", "user/private", "附言请关注", "账号：user", "访问参数?access=MARKER", "【样例@SampleUser】", "【标题一】【标题二】"
        )
        for (prefix in prefixes) {
            val result = ShareIntake.parse("$prefix $video")
            assertEquals(prefix, "", result.items.single().title)
            assertTrue(result.notice.contains("补充兴趣"))
        }
        val report = ShareIntake.parse("口令：FakeOnly\nUID12345\n@SampleUser\nBV12\n小张 |\n张三 | 李四 | 主题")
        assertTrue(report.items.isEmpty())
        assertEquals(6, report.skipped)
        assertTrue(report.notice.contains("分享附言"))
    }

    @Test fun boundedPreviewRetainsTheFirstHundredUniqueItemsAndSkipsPartialLines() {
        val report = ShareIntake.parse((1..101).joinToString("\n") { "https://www.bilibili.com/video/av$it" })
        assertEquals(100, report.items.size)
        assertEquals("bili:av100:1", report.items.last().id)
        assertEquals(1, report.skipped)
        assertTrue("100" in report.notice)

        val longLine = ShareIntake.parse("甲".repeat(4_097) + "\n$code")
        assertEquals(1, longLine.skipped)
        assertEquals(video, longLine.items.single().url)
        assertTrue("4,096" in longLine.notice)

        val truncated = ShareIntake.parse("街拍摄影\n" + "乙".repeat(32_768) + "\n$video")
        assertEquals("街拍摄影", truncated.items.single().title)
        assertTrue("32,768" in truncated.notice)
        assertTrue("每行" in ShareIntake.parse("  \n  ").notice)
    }
}
