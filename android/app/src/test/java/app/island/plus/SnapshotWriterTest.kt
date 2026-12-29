package app.island.plus

import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SnapshotWriterTest {
    private val large = List(300) { i ->
        Work("https://snapshot.example.org/story/$i", "标题 $i" + "🎞".repeat(40), "摄影", "实测",
            "有标点、换行和补充字符的记录。📷\n".repeat(54), "lake")
    }
    private val initial = IslandState(real = true).update(Profile(feed = large, batch = 50, home = Anchor(index = 4, offset = 31)))

    @Test fun singleHugeRowIsSplitLosslesslyAndShrinkingRemovesEveryExtraRow() {
        val s = initial.update(initial.profile.copy(previous = ReturnList.from(initial.profile)))
        val rows = LocalFormat.layout(s)
        assertTrue(rows.rows.size > 5)
        assertTrue(rows.rows.values.all { it.payload.toByteArray().size < 512 * 1024 })
        val disk = rows.rows.values.map { it.copy(payload = String(it.payload.toByteArray(), Charsets.UTF_8)) }
        assertEquals(s, LocalFormat.decode(disk.reversed()))
        val shrunk = s.update(Profile())
        val next = LocalFormat.layout(shrunk, rows)
        assertTrue(next.removed(rows).any { it.startsWith("@part:") })
        assertTrue(next.removed(rows).any { it.startsWith("@nav:") })
        val map = rows.rows.toMutableMap()
        next.removed(rows).forEach { map.remove(it) }
        next.changed(rows).forEach { map[it.slot] = it }
        assertEquals(shrunk, LocalFormat.decode(map.values.toList()))
        assertTrue(map.values.none { it.payload.contains("摄影") })
    }

    @Test fun missingPartFailsClosed() {
        val rows = LocalFormat.encode(initial)
        val truncated = rows.filterNot { it.slot.startsWith("@part:0:") }
        assertTrue(runCatching { LocalFormat.decode(truncated) }.isFailure)
    }

    @Test fun v4InlineAnchorMigratesAndLaterMovesChangeOnlyOneSmallRow() {
        val legacy = listOf(Snapshot("sample-manual", """{"home":{"key":"old","index":4,"offset":97},"wish":"walk"}"""))
        val restored = LocalFormat.decode(legacy)
        assertEquals(97, restored.profile.home.offset)
        val migrated = LocalFormat.layout(restored, LocalFormat.Layout(legacy))
        assertEquals(restored, LocalFormat.decode(migrated.rows.values.toList()))
        val old = LocalFormat.layout(initial)
        val moved = initial.update(initial.profile.copy(home = Anchor(index = 6, offset = 815)))
        val next = LocalFormat.layout(moved, old)
        assertSame(old.segments[initial.slot], next.segments[initial.slot])
        assertEquals("@nav:live-manual", next.changed(old).single().slot)
        assertTrue(next.changed(old).single().payload.toByteArray().size < 250)
        assertEquals(moved, LocalFormat.decode(next.rows.values.toList()))
    }

    @Test fun scrollBurstCoalescesButOutboundCheckpointIsNeverSkipped() = runBlocking {
        val job = SupervisorJob()
        val disk = linkedMapOf<String, Snapshot>()
        val started = CompletableDeferred<Unit>()
        val unblock = CompletableDeferred<Unit>()
        val positions = mutableListOf<Int>()
        fun position(i: Int) = IslandState(real = true).update(Profile(home = Anchor(index = i)))
        val writer = SnapshotWriter(CoroutineScope(job), { rows, removed ->
            if (positions.isEmpty()) { started.complete(Unit); unblock.await() }
            removed.forEach { disk.remove(it) }
            rows.forEach { disk[it.slot] = it }
            positions += LocalFormat.decode(disk.values.toList()).profile.home.index
        }) { fail("Unexpected write failure") }
        try {
            writer.offer(position(1))
            withTimeout(3000) { started.await() }
            for (i in 2..70) writer.offer(position(i))
            val saved = async(start = CoroutineStart.UNDISPATCHED) { writer.flush(position(71)) }
            for (i in 72..130) writer.offer(position(i))
            val last = async(start = CoroutineStart.UNDISPATCHED) { writer.flush(position(131)) }
            unblock.complete(Unit)
            withTimeout(3000) { assertTrue(saved.await()); assertTrue(last.await()) }
            assertEquals(listOf(1, 71, 131), positions)
        } finally { job.cancel() }
    }

    @Test fun failedCommitNeverAdvancesThePersistedState() = runBlocking {
        val job = SupervisorJob()
        var attempts = 0
        val writer = SnapshotWriter(CoroutineScope(job), { rows, _ ->
            if (++attempts == 1) throw IOException("full")
            assertTrue(rows.isNotEmpty())
        }) {}
        try {
            withTimeout(3000) {
                assertFalse(writer.flush(initial))
                assertTrue(writer.flush(initial))
            }
            assertEquals(2, attempts)
        } finally { job.cancel() }
    }
}
