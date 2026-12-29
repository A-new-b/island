package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class InterestRulesTest {
    private val video = InterestSeed(
        id = "bili:BV1ncLw6LEiD:1", title = "街头摄影的后期处理", source = "B站",
        url = "https://www.bilibili.com/video/BV1ncLw6LEiD/"
    )
    private val github = InterestSeed(
        id = "gh:pilot-owner/reader", title = "Reader", source = "GitHub",
        url = "https://github.com/pilot-owner/reader",
        summary = "离线阅读和批注", hints = listOf("Kotlin", "android", "open-source", "kotlin")
    )
    private fun seed(id: String, vararg tags: String) =
        InterestSeed("local:text:$id", "用户指定", "手动", tags = tags.toList())

    @Test fun previewHandlesPersonalTopicsAndPublicProjectMetadata() {
        assertTrue(InterestRules.suggest(video).containsAll(listOf("街头摄影", "后期")))
        val tags = InterestRules.suggest(github)
        assertTrue(tags.containsAll(listOf("Kotlin", "Android 开发", "open-source", "阅读")))
        assertEquals(1, tags.count { it.equals("kotlin", true) })
        val daily = video.copy(title = "日常做饭和手冲咖啡")
        assertTrue(InterestRules.suggest(daily).containsAll(listOf("生活", "做饭", "手冲咖啡")))
        val tech = video.copy(title = "AI编程和机器学习")
        assertTrue(InterestRules.suggest(tech).containsAll(listOf("AI", "编程", "机器学习")))
        assertFalse("AI" in InterestRules.suggest(video.copy(title = "Train timetable")))
    }

    @Test fun noTitleOrBareIdCannotGuessButManualLabelsWork() {
        for (candidate in listOf(
            video.copy(title = ""), video.copy(title = "BV1ncLw6LEiD"),
            github.copy(title = ""), InterestSeed("local:short:opaque", "", "B站")
        )) {
            assertTrue(InterestRules.suggest(candidate).isEmpty())
            assertTrue(InterestRules.similarQuery(candidate).isEmpty())
            val edited = candidate.copy(tags = listOf("夜景"))
            val query = InterestRules.similarQuery(edited)
            assertTrue(query.contains("夜景"))
            assertFalse(query.contains("BV1ncLw6LEiD") || query.contains("离线阅读") || query.contains("opaque"))
        }
    }

    @Test fun previewAndDeletedWordsNeverProduceModelContextOrPoints() {
        val preview = listOf(video, github)
        assertTrue(InterestRules.merge(emptyList(), preview, 1L).isEmpty())
        assertTrue(InterestRules.terms(listOf(InterestBatch("draft", 0L, preview))).isEmpty())
        val picked = github.copy(tags = listOf("电子墨水屏"))
        val batch = InterestRules.merge(emptyList(), listOf(picked, video), 2L)
        assertEquals(listOf("电子墨水屏"), InterestRules.terms(batch))
        val item = batch.single().items.single()
        assertTrue(item.hints.isEmpty())
        assertFalse(InterestRules.similarQuery(item).contains("Kotlin"))
        assertTrue(InterestRules.similarQuery(github).isEmpty())
        val unrelated = Work(github.url, "Kotlin 项目", "编程", "示例", "电子墨水屏", "pc")
        assertEquals(0, InterestRules.bonus(unrelated, InterestRules.terms(batch)))
    }

    @Test fun sameWorkAndTrackingAliasesCollapseWithoutOverwritingTheOriginalBatch() {
        val selected = video.copy(tags = listOf("摄影", "AI", "ＡＩ", "ai", "摄影"))
        val alias = selected.copy(id = "other", url = video.url + "?p=1&spm_id_from=333")
        val first = InterestRules.merge(emptyList(), listOf(selected, alias), 12L)
        assertEquals(video.id, first.single().items.single().id)
        assertEquals(listOf("摄影", "AI"), InterestRules.terms(first))
        assertEquals(first, InterestRules.merge(first, listOf(alias.copy(tags = listOf("ai", "摄影"))), 13L))
        val secondPart = selected.copy(url = video.url + "?p=2")
        val withPart = InterestRules.merge(first, listOf(secondPart), 14L)
        assertEquals(2, withPart.size)
        assertEquals(InterestRules.terms(first), InterestRules.terms(withPart))
    }

    @Test fun eitherOverlappingBatchCanBeUndoneAndImportedAgain() {
        val shared = video.copy(tags = listOf("摄影"))
        val first = InterestRules.merge(emptyList(), listOf(shared, seed("a", "后期")), 7L)
        val second = listOf(shared, seed("b", "阅读"))
        val both = InterestRules.merge(first, second, 7L)
        assertEquals(2, both.size)
        assertNotEquals(both[0].id, both[1].id)
        assertEquals(listOf("摄影", "阅读", "后期"), InterestRules.terms(both))
        assertEquals(first, InterestRules.remove(both, both[0].id))
        val remaining = InterestRules.remove(both, both[1].id)
        assertEquals(listOf("摄影", "阅读"), InterestRules.terms(remaining))
        assertEquals(remaining, InterestRules.remove(remaining, both[1].id))
        val clear = InterestRules.remove(remaining, both[0].id)
        assertTrue(InterestRules.terms(clear).isEmpty())
        assertEquals(second.map { it.id }, InterestRules.merge(clear, second, 9L).single().items.map { it.id })
    }

    @Test fun similarSearchUsesOnlyOneCleanApprovedItem() {
        val dirty = github.copy(
            title = "Reader @SomeUser",
            url = github.url + "?token=FAKE_PARAMETER",
            summary = "离线阅读 备注：私人附言 https://example.org/SECRET",
            hints = listOf("NEVER-SELECTED"),
            tags = listOf("阅读", "@SomeUser", "pilot-owner", "x=PARAM", "example.org", "陌生\n备注")
        )
        val items = InterestRules.merge(emptyList(), listOf(dirty, seed("unrelated", "别的材料")), 3L)
        val stored = items.single().items.first()
        assertEquals(listOf("阅读"), stored.tags)
        assertEquals(github.url, stored.url)
        assertFalse(stored.toString().contains("FAKE_PARAMETER"))
        for (candidate in listOf(dirty, stored)) {
            val query = InterestRules.similarQuery(candidate)
            assertTrue(query.contains("Reader") && query.contains("离线阅读"))
            for (word in listOf("pilot-owner", "SomeUser", "私人", "https", "SECRET", "token", "PARAM",
                "example.org", "别的材料", "陌生", "NEVER-SELECTED")) assertFalse(word, query.contains(word))
        }
    }

    @Test fun rawNotesAndNumberedLinksNeverBecomeTags() {
        val imported = video.copy(
            title = "街拍 附言：编程和咖啡", tags = listOf(
                "摄影", "BV1ncLw6LEiD", "https://example.org", "ghp_fakevalue", "发布者：某某",
                "账号 名字", "user@example.org", "A".repeat(25)
            )
        )
        assertEquals(listOf("摄影"), InterestRules.selected(imported))
        assertFalse(InterestRules.suggest(imported).any { it == "咖啡" || it == "编程" })
        val query = InterestRules.similarQuery(imported)
        assertTrue(query.contains("街拍"))
        assertFalse(query.contains("编程") || query.contains("咖啡") || query.contains("BV1ncLw6LEiD"))
    }

    @Test fun boundedBonusCannotStackOrTrainOnSampleContent() {
        val work = Work(video.url, "AI影像和街拍", "摄影", "课后练习", "", "camera")
        assertEquals(0, InterestRules.bonus(work, emptyList()))
        assertEquals(0, InterestRules.bonus(work.copy(demo = true), listOf("摄影")))
        assertEquals(0, InterestRules.bonus(work.copy(title = "Train timetable"), listOf("AI")))
        assertEquals(6, InterestRules.bonus(work, listOf("街头摄影")))
        assertEquals(6, InterestRules.bonus(work, listOf("AI", "AI", "街头摄影")))
        assertEquals(8, InterestRules.bonus(work, listOf("AI", "摄影", "街头摄影")))
    }

    @Test fun oversizedImportsNeverSilentlyDisplaceConfirmedBatches() {
        fun rows(start: Int, n: Int) = List(n) { i -> seed("work-$start-$i", "方向$start-$i") }
        val first = InterestRules.merge(emptyList(), rows(1, 100), 1L)
        val second = InterestRules.merge(first, rows(2, 100), 2L)
        assertEquals(first, InterestRules.merge(first, rows(3, 101), 3L))
        assertEquals(second, InterestRules.merge(second, rows(3, 41), 3L))
        val full = InterestRules.merge(second, rows(3, 40), 3L)
        assertEquals(240, full.sumOf { it.items.size })
        assertEquals(24, InterestRules.terms(full).size)
        assertEquals("方向3-0", InterestRules.terms(full).first())
        assertEquals(second, InterestRules.remove(full, full.first().id))
    }
}
