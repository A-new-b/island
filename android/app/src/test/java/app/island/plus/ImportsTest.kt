package app.island.plus

import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ImportsTest {
    private fun seed(i: Int) = InterestSeed("local:$i", "一段摄影记录 $i", "B站", tags = listOf("摄影"))
    private val u = InterestUi(preview = listOf(seed(1)), previewing = true)

    @Test fun confirmFromSampleManualDoesNotSwitchOrTeachAnotherProfile() {
        val initial = IslandState(bookmarks = listOf(Demo.items.first().bookmark())).seeded()
        val manual = Profile(wish = "阅读", messages = listOf(Line("private", true)))
        val s = initial.copy(real = true).update(manual).copy(real = false)
        val (updated, after) = Imports.confirm(s, u, 1)
        assertEquals(s.slot, updated.slot)
        assertEquals(s.bookmarks, updated.bookmarks)
        assertEquals(s.profile, updated.profile)
        assertEquals(manual, updated.copy(real = true).profile)
        assertTrue(updated.copy(auto = true).profile.interests.isEmpty())
        assertEquals(1, updated.learning.interests.size)
        assertEquals(2, after.tab)
        assertEquals(updated.learning, LocalFormat.decode(LocalFormat.encode(updated)).learning)
        assertFalse(updated.learning.preference(false).contains("摄影"))
        val request = updated.learning.preference(true)
        assertTrue(request.contains("摄影"))
        for (secret in listOf("local:1", "一段摄影记录", "private")) assertFalse(request.contains(secret))
    }

    @Test fun feedbackAndExplicitExclusionsOverrideImportedInterests() {
        val p = Imports.confirm(IslandState(), u, 1).first.learning
        val live = listOf(Demo.items[1], Demo.items[0]).map { it.copy(demo = false) }
        assertEquals(live, p.rank(live, false))
        assertEquals(live.reversed(), p.rank(live, true))
        assertEquals(live.take(1), p.rank(live, true, "不看摄影"))
        assertEquals(live.take(1), p.copy(avoid = "摄影").rank(live, true))
        assertEquals(live, p.copy(less = setOf(live[1].style)).rank(live, true))
        assertEquals(live, p.rank(live, true, "我想看编程"))
    }

    @Test fun pausedAndUnconfirmedNeverWrite() {
        val x = IslandState(real = true, auto = true).update(Profile(paused = true))
        assertSame(x, Imports.confirm(x, u, 5).first)
        val y = IslandState()
        assertSame(y, Imports.confirm(y, u.copy(previewing = false), 6).first)
        assertSame(y, Imports.confirm(y, u.copy(busy = true), 7).first)
        val edited = Imports.edit(u, "local:1", listOf("https://example.org", "@test"))
        assertTrue(edited.preview.first().tags.isEmpty())
        assertSame(y, Imports.confirm(y, edited, 8).first)
    }

    @Test fun batchesAreCappedAndReversible() {
        val s = IslandState(real = true, auto = true).update(Profile(signals = listOf(Signal("手作", "收藏", 4))))
        val (one, left) = Imports.confirm(s, u.copy(preview = (1..130).map(::seed)), 3)
        assertEquals(100, one.profile.interests.single().items.size)
        assertEquals(30, left.preview.size)
        val (two, end) = Imports.confirm(one, left, 3)
        assertFalse(end.previewing)
        assertTrue(end.username.isBlank() && end.text.isBlank())
        val (latest, original) = two.profile.interests
        assertNotEquals(latest.id, original.id)
        val undone = two.withImports(InterestRules.remove(two.profile.interests, latest.id))
        assertEquals(one, undone)
        assertEquals(s, undone.withImports(emptyList()))
    }

    @Test fun identicalFirstPageDoesNotBlockNewSecondPage() {
        val page = u.copy(preview = (1..100).map(::seed))
        val (s, _) = Imports.confirm(IslandState(), page, 1)
        val more = u.copy(preview = (1..161).map(::seed), batches = s.learning.interests)
        assertEquals(100, Imports.plan(more).duplicates)
        val (updated, _) = Imports.confirm(s, more, 2)
        assertEquals(61, updated.learning.interests.first().items.size)
        val partial = u.copy(preview = (201..300).map(::seed))
        val (full, left) = Imports.confirm(updated, partial, 3)
        assertEquals(240, full.learning.interests.sumOf { it.items.size })
        assertEquals(21, left.preview.size)
    }

    @Test fun accessParametersNeverBecomePersistentInterestData() {
        val urls = listOf("https://youtu.be/1oB1oDrDkHM?v=FAKE_PRIVATE",
            "https://www.bilibili.com/opus/12345?p=FAKE_PRIVATE",
            "https://blog.example.org/notes/demo?share_id=FAKE_PRIVATE",
            "https://github.com/android/nowinandroid?token=FAKE_PRIVATE")
        val seeds = urls.map { url -> InterestSeed(Sources.identity(url)!!, "摄影教程", Sources.name(url), url, tags = listOf("摄影")) }
        val (stored, _) = Imports.confirm(IslandState(), u.copy(preview = seeds), 9)
        assertEquals(urls.size, stored.learning.interests.single().items.size)
        assertFalse(LocalFormat.encode(stored).toString().contains("FAKE_PRIVATE"))
        val input = urls.map { Work(it, "别名", "摄影", "", "", "lake") }
        assertTrue(stored.learning.rank(input, true).isEmpty())
        assertEquals(input, stored.learning.rank(input, false))
    }

    @Test fun previewIsOfflineAndUndoDoesNotNeedActiveLearningProfile() = runBlocking {
        var s = IslandState().seeded()
        var requests = 0
        val vm = ImportController(this, { s }, { s = it }, { fail() },
            readPage = { _, _ -> requests++; error("forbidden") }, worker = Dispatchers.Unconfined)
        vm.start("【街头摄影】 https://www.bilibili.com/video/BV1ncLw6LEiD/?spm=test")
        yield()
        val view = vm.ui!!
        assertTrue(view.previewing)
        assertTrue(s.learning.interests.isEmpty())
        vm.act(InterestAction.Confirm)
        assertEquals(1, s.learning.interests.size)
        vm.act(InterestAction.Undo(s.learning.interests.first().id))
        assertTrue(s.learning.interests.isEmpty())
        assertEquals(0, requests)
    }

    @Test fun makingSpaceDoesNotDiscardTheLastEditedPreviewOrRereadStars() = runBlocking {
        val old = (1..239).map(::seed).chunked(100).mapIndexed { i, rows -> InterestBatch("old$i", i.toLong(), rows) }
        var s = IslandState().seeded().withImports(old)
        var requests = 0
        val vm = ImportController(this, { s }, { s = it }, { fail() },
            readPage = { _, _ -> requests++; StarsPage(listOf(seed(300), seed(301)), false) },
            worker = Dispatchers.Unconfined)
        vm.start()
        vm.act(InterestAction.Tab(1))
        vm.act(InterestAction.Username("public-test"))
        vm.act(InterestAction.Preview)
        yield()
        vm.act(InterestAction.Tags(seed(301).id, listOf("夜间肖像")))
        vm.act(InterestAction.Confirm)
        val held = vm.ui!!.preview
        assertEquals(listOf("夜间肖像"), held.single().tags)
        assertEquals(0, Imports.plan(vm.ui!!).room)
        vm.act(InterestAction.Undo("old2"))
        assertEquals(39, Imports.plan(vm.ui!!).room)
        assertEquals(held, vm.ui!!.preview)
        assertTrue(vm.ui!!.previewing)
        vm.act(InterestAction.Confirm)
        assertEquals(held.single().tags, s.learning.interests.first().items.single().tags)
        assertEquals(202, s.learning.interests.sumOf { it.items.size })
        assertEquals(1, requests)
    }

    @Test fun explicitPublicPagesPreserveEditsAndDoNotReviveRemovals() = runBlocking {
        var s = IslandState()
        val requested = mutableListOf<Int>()
        val vm = ImportController(this, { s }, { s = it }, { fail() },
            readPage = { user, page ->
                assertEquals("public-test", user)
                requested += page
                StarsPage(listOf(seed(1), seed(2), seed(page + 2)), true)
            }, worker = Dispatchers.Unconfined)
        vm.start()
        vm.act(InterestAction.Tab(1))
        vm.act(InterestAction.Username("public-test"))
        assertTrue(requested.isEmpty())
        vm.act(InterestAction.Preview)
        yield()
        vm.act(InterestAction.Tags(seed(2).id, listOf("速写")))
        vm.act(InterestAction.Remove(seed(1).id))
        vm.act(InterestAction.More)
        yield()
        val second = vm.ui!!.preview
        assertTrue(second.none { it.id == seed(1).id })
        assertEquals(listOf("速写"), second.first().tags)
        assertEquals(3, second.size)
        vm.act(InterestAction.More)
        yield()
        vm.act(InterestAction.More)
        yield()
        assertEquals(listOf(1, 2, 3), requested)
        assertFalse(vm.ui!!.hasMore)
        assertTrue(s.learning.interests.isEmpty())
    }

    @Test fun pageErrorAndCancellationKeepAcceptedDataUntouched() = runBlocking {
        val dispatch = CompletableDeferred<Unit>()
        var attempt = 0
        val vm = ImportController(this, { IslandState() }, { fail() }, { fail() }, readPage = { _, page ->
            if (page == 2 && ++attempt == 1) throw IOException("达到上限")
            if (page == 2) dispatch.await()
            StarsPage(listOf(seed(page)), true)
        }, worker = Dispatchers.Unconfined)
        vm.start()
        vm.act(InterestAction.Tab(1))
        vm.act(InterestAction.Username("public-test"))
        vm.act(InterestAction.Preview)
        yield()
        val items = vm.ui!!.preview
        vm.act(InterestAction.More)
        yield()
        assertEquals("达到上限", vm.ui!!.notice)
        assertEquals(items, vm.ui!!.preview)
        vm.act(InterestAction.More)
        yield()
        vm.act(InterestAction.Cancel)
        dispatch.complete(Unit)
        yield()
        assertEquals(items, vm.ui!!.preview)
        assertFalse(vm.ui!!.busy)
        vm.stop()
        assertNull(vm.ui)
    }
}
