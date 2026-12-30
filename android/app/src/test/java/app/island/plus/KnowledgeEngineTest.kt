package app.island.plus

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class KnowledgeEngineTest {
    private val engine = KnowledgeEngine
    private val testKey = "仅用于本地合成测试"
    private fun work(n: Int, title: String = "示例作品$n", reason: String = "") =
        Work("https://example.org/notes/$n?utm_source=PrivateCampaign", title,
            "旧话题", "私人分组", reason, "照片路径", demo = false)

    private fun entry(n: Int, title: String, topic: String, vararg tags: String) =
        KnowledgeEntry(work(n, title), listOf(topic), tags.toList(), "")

    @Test fun requestedFieldsOnlyAndCrossBatchReuse() {
        val old = entry(7, "上批标题", "Kotlin", "上批标签").copy(
            topics = listOf("Kotlin", "kotlin", "私人账单.pdf", "https://example.org/secret", testKey))
        val rows = listOf(
            work(7).copy(url = "https://example.org/notes/7"),
            work(2, "雨夜街头", "使用橱窗光线构图。"),
            work(2, "不应重复"),
            work(3, "我的应用", "符合你之前的搜索偏好。").copy(demo = true)
        )
        val batch = engine.organization(rows, listOf(old), testKey)
        val root = Json.parseToJsonElement(batch.input).jsonObject
        assertEquals(setOf("existingTopics", "items"), root.keys)
        assertEquals(listOf("Kotlin"), batch.topics)
        val items = root.getValue("items").jsonArray
        assertEquals(2, items.size)
        assertEquals(setOf("n", "source", "title", "intro"), items[0].jsonObject.keys)
        assertEquals(setOf("n", "source", "title"), items[1].jsonObject.keys)
        assertEquals("使用橱窗光线构图。", items[0].jsonObject.getValue("intro").jsonPrimitive.content)
        listOf("PrivateCampaign", "example.org", "上批", "不应重复", "旧话题", "私人", "照片", "偏好", testKey)
            .forEach { assertFalse(it, batch.input.contains(it)) }
        val raw = """{"items":[{"n":2,"topics":["kotlin"],"tags":["Compose","UI"]},
            {"n":1,"topics":["街头摄影","夜间观察"],"tags":["取景","构图","灯光"]}]}"""
        val result = engine.readEntries(batch, raw, testKey)
        assertSame(rows[1], result.first().work)
        assertEquals(listOf("街头摄影", "夜间观察"), result.first().topics)
        assertEquals(listOf("取景", "构图", "灯光"), result.first().tags)
        assertEquals("使用橱窗光线构图。", result.first().summary)
        assertEquals(listOf("Kotlin"), result.last().topics)
        assertTrue(result.last().summary.contains("仅有标题"))
    }

    @Test fun organizationIsBoundedAndAllowsOneItemWithNoPredefinedTaxonomy() {
        val works = (1..14).map { work(it) }
        assertEquals(works.take(10), engine.organization(works, emptyList(), testKey).rows.map { it.work })
        val one = engine.organization(works.take(1), emptyList(), testKey)
        assertTrue(one.topics.isEmpty())
        val raw = """{"items":[{"n":1,"topics":["海底地貌"],"tags":["洋脊","海沟"]}]}"""
        val decoded = engine.readEntries(one, "```json\n$raw\n```", testKey).single()
        assertEquals(listOf("海底地貌"), decoded.topics)
        assertTrue(engine.organization(works.take(1), listOf(decoded), testKey).rows.isEmpty())
    }

    @Test fun neitherRouteSendsPathsIdsCredentialsHandlesOrAccessParameters() {
        val unsafe = listOf(
            "C:\\SecretFolder\\PrivateFile.mov", "/storage/SecretFolder/PrivateFile.srt",
            "私人账单.pdf", "ID:Sensitive123", "https://example.org/SecretFolder?a=PrivateCampaign",
            "privateOwner/privateRepo", "privateMail@example.org", testKey, "sk-synthetic000000000",
            "Bearer synthetic000000000", "BV1ncLw6LEiD", "文件名：PrivateFile.mp4"
        )
        for (value in unsafe) {
            val w = work(1, "夜景 $value", "街头摄影 $value")
            val item = KnowledgeEntry(w, listOf("摄影"), listOf("夜景"), "简介 $value")
            val organizing = engine.organization(listOf(w), emptyList(), testKey)
            val asking = engine.question(listOf(item), "怎样拍夜景？", testKey)
            for (batch in listOf(organizing, asking)) {
                for (secret in listOf("SecretFolder", "Private", "私人账单", "Sensitive123", "example.org",
                    "synthetic", testKey, "BV1ncLw6LEiD")) assertFalse(value, batch.input.contains(secret, true))
            }
            assertThrows(IllegalArgumentException::class.java) { engine.question(listOf(item), "夜景 $value", testKey) }
        }
        val yt = work(5, "合成 aB3cdEfG12Z").copy(url = "https://youtu.be/aB3cdEfG12Z")
        assertTrue(engine.organization(listOf(yt), emptyList(), testKey).rows.isEmpty())
        val bad = work(1, "合成").copy(url = "http://example.org/notes/1")
        assertTrue(engine.organization(listOf(bad), emptyList(), testKey).rows.isEmpty())
    }

    @Test fun oneInvalidItemRejectsWholeBatchWithoutEchoingThePayload() {
        val batch = engine.organization(listOf(work(1), work(2)), emptyList(), testKey)
        val item = """{"n":1,"topics":["街头摄影"],"tags":["夜景","构图"]}"""
        val good = item.replace(":1", ":2")
        for (bad in listOf(
            item, good.replace(":2", ":3"), good.replace(":2", ":\"2\""), good.replace(":2", ":2.0"),
            good.replace(":2", ":0,\"n\":2"), good.replace("\"夜景\",", ""), good.replace("夜景", "构图"),
            good.replace("夜景", testKey), good.replace("夜景", "https://example.org/1"),
            good.replace("夜景", "字".repeat(21)), good.replace("\"街头摄影\"", "null"),
            good.replace("\"街头摄影\"", ""), good.replace("\"tags\"", "\"summary\":\"伪造摘要\",\"tags\"")
        )) {
            val error = assertThrows(IOException::class.java) {
                engine.readEntries(batch, """{"items":[$item,$bad]}""", testKey)
            }
            assertFalse(error.message.orEmpty().contains(testKey))
        }
        assertThrows(IOException::class.java) { engine.readEntries(batch, """{"items":[$item]}""", testKey) }
        assertThrows(IOException::class.java) { engine.readEntries(batch, """{"items":[$item,$good]} extra""", testKey) }
    }

    @Test fun naturalQueriesMatchFragmentsTagsTopicsAndNeighboursWithStableDeduplication() {
        val night = entry(1, "雨后橱窗", "城市影像", "街头摄影", "灯光构图")
        val related = entry(2, "清晨的市集", "城市影像", "人群", "街拍")
        val tool = entry(3, "Train schedules", "旅行", "交通", "时刻表")
        val model = entry(4, "本地部署", "开发", "AI", "C++")
        val older = night.copy(work = work(1, "旧标题").copy(url = "https://example.org/notes/1"), tags = emptyList())
        val entries = listOf(related, tool, older, night, model)
        assertEquals(listOf(night, related), engine.retrieve(entries, "帮我找之前那篇讲橱窗灯光怎么构图的文章"))
        assertEquals(night, engine.retrieve(entries, "街头摄影", 1).single())
        assertEquals(related, engine.retrieve(entries, "城市影像", 1).single())
        assertEquals(listOf(model), engine.retrieve(entries, "ai"))
        assertEquals(listOf(model), engine.retrieve(entries, "Ｃ＋＋"))
        assertTrue(engine.retrieve(entries, "天体力学").isEmpty())
        assertTrue(engine.retrieve(entries, "街头摄影", 0).isEmpty())
        assertEquals(4, engine.retrieve(entries, "").size)
    }

    @Test fun questionUsesOnlySelectedRowsAndBindsOriginalWorksInReferenceOrder() {
        val side = entry(1, "不应传出的其他作品", "生活", "咖啡")
        val one = entry(2, "夜景练习", "光影", "日落原片")
        val two = entry(3, "雨后街头", "光影", "反射").copy(summary = "拍摄玻璃上的夜景")
        val batch = engine.question(listOf(side, two, one), "夜景怎么拍？", testKey)
        assertEquals(listOf(one.work, two.work), batch.rows.map { it.work })
        assertFalse(batch.input.contains("不应传出"))
        assertFalse(batch.input.contains("日落原片"))
        assertFalse(batch.input.contains("existingTopics"))
        assertTrue(batch.input.contains("玻璃"))
        val raw = """{"answer":"根据简介，可以看看雨后玻璃的反射。","refs":[2,1]}"""
        val response = engine.readAnswer(batch, raw, testKey)
        assertEquals(listOf(two.work, one.work), response.sources)
        assertSame(two.work, response.sources.first())
    }

    @Test fun disjointVocabularyUsesSmallDiverseFallbackAndNoUnsupportedAnswer() {
        val entries = (1..9).map { entry(it, "样本$it", if (it < 6) "光影" else "主题$it", "标签") }
        val batch = engine.question(entries, "城市里的明暗对比", testKey)
        assertEquals(listOf(1, 6, 7, 8).map { entries[it - 1].work }, batch.rows.map { it.work })
        val unsupported = engine.readAnswer(batch, """{"answer":"虚构细节","refs":[]}""", testKey)
        assertTrue(unsupported.sources.isEmpty())
        assertFalse(unsupported.text.contains("虚构"))
    }

    @Test fun unknownReferencesWrongTypesAndUntrustedInlineLinksAreRejected() {
        val batch = engine.question(listOf(entry(1, "图像", "夜间", "街头")), "图像", testKey)
        val result = engine.readAnswer(batch, """{"answer":"候选作品1的标题符合描述。","refs":[1]}""", testKey)
        assertTrue(result.text.contains("《图像》"))
        for (bad in listOf(
            """{"answer":"候选作品2的标题符合描述。","refs":[1]}""",
            """{"answer":"说明","refs":[2]}""", """{"answer":"说明","refs":[0]}""",
            """{"answer":"说明","refs":[1,1]}""", """{"answer":"说明","refs":["1"]}""",
            """{"answer":"说明","refs":[1.0]}""", """{"answer":"说明","refs":[2],"refs":[1]}""",
            """{"answer":"说明 [9]","refs":[1]}""", """{"answer":"https://example.org/post","refs":[1]}""",
            """{"answer":"$testKey","refs":[1]}""", """{"answer":" ","refs":[1]}""",
            """{"answer":"说明","refs":[1],"url":"https://example.org"}""", "not JSON"
        )) assertThrows(IOException::class.java) { engine.readAnswer(batch, bad, testKey) }
    }

    @Test fun demoAndEmptyShelfNeverRequireModelOrQuota() = runBlocking {
        val sample = engine.sample(listOf(work(1), work(1)))
        assertEquals(1, sample.size)
        assertTrue(sample.single().summary.contains("本地演示"))
        val noSession = AiSession(AiProvider.BAILIAN, "", "")
        val never = RequestCharge { fail("不应扣次") }
        assertTrue(engine.organize(noSession, listOf(work(1)), sample, never).isEmpty())
        assertTrue(engine.ask(noSession, "城市", emptyList(), never).sources.isEmpty())
    }
}
