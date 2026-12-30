package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class LibraryPersistenceTest {
    private val work = Work("https://github.com/android/nowinandroid", "示例应用", "开发",
        "项目", "个人资料", "pc")
    private val entry = KnowledgeEntry(work, listOf("编程", "开源"), listOf("手机", "安卓"), "开发入门")
    private val live = IslandState(real = true).update(Profile(home = Anchor(index = 1, offset = 20)))

    @Test fun v22BookmarksAndPositionsSurviveWithoutFabricatingHistoricalVisits() {
        val rows = listOf(
            Snapshot("shared", """{"real":true,"tutorialSeen":true,"bookmarks":[{"url":"https://github.com/android/nowinandroid","title":"示例应用","topic":"","style":"","reason":"","photo":"lake"}]}"""),
            Snapshot("live-manual", """{"seen":["existing-id"],"batch":2}"""),
            Snapshot("@nav:live-manual", """{"home":{"index":1,"offset":42},"savedSearch":"示例"}""")
        )
        val restored = LocalFormat.decode(rows)
        assertEquals(LibraryState(), restored.library)
        assertEquals(AiProvider.BAILIAN, restored.provider)
        assertTrue(restored.models.isEmpty())
        assertTrue(restored.tutorialSeen)
        assertEquals(listOf(work.bookmark()), restored.bookmarks)
        assertEquals(setOf("existing-id"), restored.profile.seen)
        assertEquals(42, restored.profile.home.offset)
        assertEquals("示例", restored.profile.savedSearch)
        val upgraded = restored.createFolder("测试").assignFolders(work, setOf("测试")).recordVisit(work, 1234L)
        assertEquals(upgraded, LocalFormat.decode(LocalFormat.encode(upgraded)))
    }

    @Test fun fourShelvesRemainSeparateEvenWithoutCorrespondingRecommendationFeeds() {
        var state = live.createFolder("常看").assignFolders(work, setOf("常看"))
            .copy(provider = AiProvider.DEEPSEEK, models = mapOf("DEEPSEEK" to "model"))
        for (real in listOf(false, true)) for (auto in listOf(false, true)) {
            val current = state.copy(real = real, auto = auto)
            val item = work.copy(reason = "仅本档-${current.slot}", demo = !real)
            state = current.withShelf(Shelf(days = if (auto) 10 else 90,
                entries = listOf(entry.copy(work = item)), excluded = setOf(current.slot),
                autoProvider = "test", attempted = "batch-${current.slot}"))
                .recordVisit(item, 10L)
        }
        assertEquals(4, state.library.shelves.size)
        val rows = LocalFormat.encode(state)
        assertTrue(rows.none { it.slot in setOf("shared", "@folders") && "仅本档" in it.payload })
        val restored = LocalFormat.decode(rows.reversed())
        assertEquals(state, restored)
        for ((slot, shelf) in restored.library.shelves) {
            assertEquals("仅本档-$slot", shelf.history.single().work.reason)
            assertEquals("仅本档-$slot", shelf.entries.single().work.reason)
        }
    }

    @Test fun scrollReusesLargeRowsAndClearingHistoryRemovesOnlyItsChunks() {
        val history = List(180) { i ->
            Visit(work.copy(url = "https://github.com/example/repo$i",
                title = "历史$i", reason = "相机📷".repeat(420)), 300L - i, 1)
        }
        val shelf = Shelf(history = history, entries = listOf(entry.copy(summary = "资料📷".repeat(40_000))))
        val state = live.withShelf(shelf)
        val initial = LocalFormat.layout(state)
        assertTrue(initial.rows.keys.any { it.startsWith("@part:") && it.endsWith("@history:live-manual") })
        assertTrue(initial.rows.keys.any { it.startsWith("@part:") && it.endsWith("@entries:live-manual") })
        assertTrue(initial.rows.values.all { it.payload.toByteArray().size < 512 * 1024 })
        val encoded = initial.rows.values.map { it.copy(payload = String(it.payload.toByteArray(), Charsets.UTF_8)) }
        assertEquals(state, LocalFormat.decode(encoded.reversed()))
        val moved = state.update(state.profile.copy(home = Anchor(index = 2)))
        val scroll = LocalFormat.layout(moved, initial)
        assertEquals("@nav:live-manual", scroll.changed(initial).single().slot)
        assertSame(initial.segments["@history:live-manual"], scroll.segments["@history:live-manual"])
        val cleared = moved.clearHistory()
        val next = LocalFormat.layout(cleared, scroll)
        assertSame(scroll.segments["@entries:live-manual"], next.segments["@entries:live-manual"])
        val disk = scroll.rows.toMutableMap()
        next.removed(scroll).forEach { disk.remove(it) }
        next.changed(scroll).forEach { disk[it.slot] = it }
        assertTrue(disk.keys.none { it.endsWith("@history:live-manual") })
        assertEquals(cleared, LocalFormat.decode(disk.values.toList()))
    }

    @Test fun incompleteHistoryOrKnowledgeFailsInsteadOfReplacingStoredData() {
        val state = live.withShelf(Shelf(entries = listOf(entry))).recordVisit(work, 7L)
        val rows = LocalFormat.encode(state)
        for (key in listOf("@shelf:live-manual", "@history:live-manual", "@entries:live-manual")) {
            val truncated = rows.filterNot { it.slot == key }
            assertTrue(runCatching { LocalFormat.decode(truncated) }.isFailure)
            val wrongCount = rows.map { if (it.slot == key) it.copy(payload = "[]") else it }
            assertTrue(runCatching { LocalFormat.decode(wrongCount) }.isFailure)
        }
    }
}
