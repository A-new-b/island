package app.island.plus

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SequentialShareTest {
    private val first = "【街头摄影】 https://www.bilibili.com/video/BV1ncLw6LEiD/?spm=alpha"
    private val second = "【木工手作】 https://www.bilibili.com/video/BV19i4y1G7J6/?spm=beta"

    private class Session(scope: CoroutineScope) {
        var state = IslandState().seeded()
        val controller = ImportController(scope, { state }, { state = it }, { fail() },
            readPage = { _, _ -> error("A text share must not contact GitHub") },
            worker = Dispatchers.Unconfined)
    }

    @Test fun nextItemAfterConfirmationAlwaysNeedsItsOwnConfirmation() = runBlocking {
        val session = Session(this)
        val vm = session.controller
        vm.start(first)
        yield()
        vm.act(InterestAction.Confirm)
        val saved = session.state
        val original = saved.learning.interests.single()
        assertEquals(2, vm.ui!!.tab)
        vm.start(second)
        yield()
        assertEquals("木工手作", vm.ui!!.preview.single().title)
        assertEquals(saved, session.state)
        vm.act(InterestAction.Confirm)
        val both = session.state.learning.interests
        assertEquals(2, both.size)
        assertEquals(original, both.last())
        vm.act(InterestAction.Undo(both.first().id))
        assertEquals(saved, session.state)
    }

    @Test fun repeatedShareUsesTheAlreadySavedWorkDespiteTrackingChanges() = runBlocking {
        val session = Session(this)
        val vm = session.controller
        vm.start(first)
        yield()
        vm.act(InterestAction.Confirm)
        val saved = session.state
        vm.start(first.replace("alpha", "next"))
        yield()
        assertEquals(1, Imports.plan(vm.ui!!).duplicates)
        assertTrue(Imports.plan(vm.ui!!).next.isEmpty())
        vm.act(InterestAction.Confirm)
        assertEquals(saved, session.state)
    }

    @Test fun anEditedPreviewIsNeverReplacedByAnIncomingShare() = runBlocking {
        val session = Session(this)
        val vm = session.controller
        vm.start(first)
        yield()
        vm.act(InterestAction.Tags(vm.ui!!.preview.single().id, listOf("夜景构图")))
        val edited = vm.ui
        vm.start(second)
        yield()
        assertSame(edited, vm.ui)
        assertTrue(session.state.learning.interests.isEmpty())
    }

    @Test fun aDraftHiddenBehindSavedBatchesStillBelongsToTheUser() = runBlocking {
        val session = Session(this)
        val vm = session.controller
        vm.start()
        vm.act(InterestAction.Text("未完成的摄影清单"))
        vm.act(InterestAction.Tab(2))
        val draft = vm.ui
        vm.start(second)
        yield()
        assertSame(draft, vm.ui)
        assertTrue(session.state.learning.interests.isEmpty())
    }

    @Test fun incomingLinksDoNotInterruptAStarLookupOrReplaceAUsername() = runBlocking {
        val wait = CompletableDeferred<Unit>()
        var reads = 0
        val vm = ImportController(this, { IslandState() }, { fail() }, { fail() },
            readPage = { _, _ ->
                reads++
                wait.await()
                StarsPage(listOf(InterestSeed("local:first", "摄影", "GitHub")), false)
            }, worker = Dispatchers.Unconfined)
        vm.start()
        vm.act(InterestAction.Tab(1))
        vm.act(InterestAction.Username("public-test"))
        val editing = vm.ui
        vm.start(first)
        yield()
        assertSame(editing, vm.ui)
        assertEquals(0, reads)
        vm.act(InterestAction.Preview)
        yield()
        val reading = vm.ui
        assertTrue(reading!!.busy)
        vm.start(second)
        yield()
        wait.complete(Unit)
        assertSame(reading, vm.ui)
        yield()
        assertEquals(1, reads)
        assertEquals("GitHub", vm.ui!!.preview.single().source)
    }
}
