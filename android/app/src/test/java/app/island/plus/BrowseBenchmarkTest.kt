package app.island.plus

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T09. Warm host JVM only. Inputs are already in memory. No Room I/O, network,
 * Compose rendering, cold-start timing or assertions about elapsed time.
 * Keep this file identical when sampling the V4 and candidate classpaths.
 */
class BrowseBenchmarkTest {
    private val warmupRounds = 8
    private val measuredRounds = 13

    // Make each result escape without walking or hashing it inside the timed loop.
    @Volatile private var sink: Any? = null

    private fun medianUs(reps: Int, block: () -> Any): Double {
        repeat(warmupRounds) { repeat(reps) { sink = block() } }
        val elapsed = LongArray(measuredRounds) {
            val start = System.nanoTime()
            repeat(reps) { sink = block() }
            System.nanoTime() - start
        }
        elapsed.sort()
        return elapsed[elapsed.size / 2] / 1000.0 / reps
    }

    private fun fixture(size: Int): IslandState {
        val topics = listOf("生活", "摄影", "编程")
        val works = List(size) { i ->
            val topic = topics[i % topics.size]
            Work(
                url = "https://bench.example.org/notes/island-$i",
                title = "$topic · 离线样本 $i",
                topic = topic,
                style = if (i % 2 == 0) "实测" else "笔记",
                reason = "用具体例子记录从准备到复盘的过程。",
                photo = "lake",
                demo = true
            )
        }
        val index = size / 2 // List header occupies 0, works occupy 1..size.
        val profile = Profile(
            feed = works, batch = size / 6, query = "摄影",
            home = Anchor(works[index - 1].id, index, 20),
            hidden = mapOf(works.last().id to works.last().title),
            signals = listOf(Signal("摄影", "收藏", 2), Signal("生活", "点开", 1))
        )
        return IslandState(auto = true).update(profile)
    }

    @Test fun localBrowseMedians() {
        println("T09_JVM warmup=$warmupRounds samples=$measuredRounds median_us_per_op " +
            "single_profile synthetic_data excludes_Room_IO_and_UI")
        for (size in listOf(6, 60, 300)) {
            val state = fixture(size)
            val profile = state.profile
            val rows = LocalFormat.encode(state)
            val restored = LocalFormat.decode(rows)
            val moved = state.update(profile.copy(home = profile.home.copy(offset = 77)))
            val filter = profile.copy(source = "博客", format = "图文", topic = "摄影")
            fun filtered() = filter.feed.filter { it.id !in filter.hidden && filter.accepts(it) }
            fun ranked() = profile.rank(profile.feed, true, profile.query)

            assertEquals(state, restored)
            assertEquals(moved, LocalFormat.decode(LocalFormat.encode(moved)))
            assertEquals(size, restored.profile.feed.map { it.id }.toSet().size)
            assertTrue(restored.profile.feed.all { it.id.startsWith("blog:") })
            assertEquals(size / 3, filtered().size)
            assertTrue(filtered().all { it.topic == "摄影" })
            val ordered = ranked()
            assertEquals(size - 1, ordered.size)
            assertTrue(ordered.none { it.id in profile.hidden })
            assertEquals("摄影", ordered.first().topic)

            // Amortize timer granularity for short lists. One operation processes a whole list.
            val reps = (240 / size).coerceIn(1, 32)
            val filterReps = 3840 / size
            val decode = medianUs(reps) { LocalFormat.decode(rows) }
            val anchorEncode = medianUs(reps) { LocalFormat.encode(moved) }
            val filtering = medianUs(filterReps) { filtered() }
            val ranking = medianUs(reps) { ranked() }
            val bytes = rows.sumOf { it.payload.toByteArray(Charsets.UTF_8).size }
            println(String.format(Locale.ROOT,
                "T09_JVM works=%d json_bytes=%d reps=%d filter_reps=%d " +
                    "decode_us=%.3f anchor_full_encode_us=%.3f filter_us=%.3f rank_us=%.3f",
                size, bytes, reps, filterReps, decode, anchorEncode, filtering, ranking
            ))
        }
        sink = null
    }
}
