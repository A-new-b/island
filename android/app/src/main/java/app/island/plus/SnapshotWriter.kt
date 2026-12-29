package app.island.plus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Consecutive scroll updates may coalesce. An outbound checkpoint has to be durably saved first. */
internal class SnapshotWriter(
    scope: CoroutineScope,
    private val persist: suspend (List<Snapshot>, List<String>) -> Unit,
    private val onFailure: () -> Unit
) {
    private data class Pending(val state: IslandState, val done: CompletableDeferred<Boolean>? = null)
    private val inbox = Channel<Unit>(Channel.CONFLATED)
    private val gate = Any()
    private val queue = ArrayDeque<Pending>()
    private var disk = LocalFormat.Layout(emptyList())

    /** Called once after a successful load, before accepting any UI input. */
    fun existing(rows: List<Snapshot>) { synchronized(gate) { disk = LocalFormat.Layout(rows) } }

    private fun send(next: Pending) {
        synchronized(gate) {
            if (queue.lastOrNull()?.done == null && queue.isNotEmpty()) queue.removeLast()
            queue.addLast(next)
        }
        inbox.trySend(Unit)
    }

    fun offer(value: IslandState) = send(Pending(value))
    suspend fun flush(value: IslandState): Boolean {
        val done = CompletableDeferred<Boolean>()
        send(Pending(value, done))
        return done.await()
    }

    init {
        scope.launch(Dispatchers.IO) {
            for (signal in inbox) {
                while (true) {
                    val next = synchronized(gate) { queue.removeFirstOrNull() } ?: break
                    try {
                        val previous = disk
                        val layout = LocalFormat.layout(next.state, previous)
                        val changed = layout.changed(previous)
                        val removed = layout.removed(previous)
                        if (changed.isNotEmpty() || removed.isNotEmpty()) persist(changed, removed)
                        disk = layout
                        next.done?.complete(true)
                    } catch (e: CancellationException) {
                        next.done?.cancel(e)
                        throw e
                    } catch (_: Exception) {
                        next.done?.complete(false)
                        onFailure()
                    }
                }
            }
        }
    }
}
