package app.island.plus

import kotlinx.serialization.Serializable

@Serializable
data class InterestSeed(
    val id: String, val title: String, val source: String,
    val url: String = "", val summary: String = "",
    val hints: List<String> = emptyList(), val tags: List<String> = emptyList(),
    val projectFamily: String = ""
)

@Serializable
data class InterestBatch(val id: String, val createdAt: Long, val items: List<InterestSeed>)
data class InputReport(val items: List<InterestSeed>, val skipped: Int = 0, val duplicates: Int = 0, val notice: String = "")

/** No account, raw share, clipboard or draft flag ever becomes part of the profile. */
internal val IslandState.learning: Profile get() = profiles["live-learn"] ?: Profile()

internal fun IslandState.withImports(batches: List<InterestBatch>): IslandState {
    val p = learning
    // Cached ordering from a withdrawn batch must not be used to prepare a new page.
    val updated = p.copy(interests = batches, reserve = emptyList(),
        previous = p.previous?.copy(reserve = emptyList()))
    return if (p.interests == batches) this else copy(profiles = profiles + ("live-learn" to updated))
}

internal object Imports {
    const val MAX_PAGES = 3
    fun preview(seeds: List<InterestSeed>) = seeds.distinctBy { it.id }.map {
        val proposed = it.copy(tags = InterestRules.suggest(it))
        proposed.copy(tags = InterestRules.selected(proposed))
    }

    data class Plan(val next: List<InterestSeed>, val later: List<InterestSeed>,
                    val duplicates: Int, val missing: Int, val room: Int)

    fun plan(ui: InterestUi): Plan {
        val stored = ui.batches.flatMap { it.items }
        val room = (InterestRules.MAX_ITEMS - stored.size).coerceAtLeast(0)
        fun identity(seed: InterestSeed) = OriginKeys.store(seed.id) to seed.tags.map { it.lowercase() }.toSet()
        val previous = stored.mapTo(hashSetOf(), ::identity)
        val selected = ui.preview.map { TopicSelection.visible(it, ui.excluded) }.filter { it.tags.isNotEmpty() }
        val fresh = selected.filter { previous.add(identity(it)) }
        val limit = minOf(room, InterestRules.MAX_BATCH)
        return Plan(fresh.take(limit), fresh.drop(limit), selected.size - fresh.size,
            ui.preview.size - selected.size, room)
    }

    fun edit(ui: InterestUi, id: String, tags: List<String>) = ui.copy(preview = ui.preview.map {
        if (it.id != id) it else it.copy(tags = InterestRules.selected(it.copy(tags = tags)))
    }, notice = "")

    fun confirm(s: IslandState, ui: InterestUi, now: Long): Pair<IslandState, InterestUi> {
        fun unchanged(text: String) = s to ui.copy(notice = text)
        val p = s.learning
        if (p.paused) return unchanged("学习已暂停。先恢复真实自动档的学习，再确认导入。")
        if (ui.busy || !ui.previewing) return s to ui
        val plan = plan(ui.copy(batches = p.interests))
        val first = plan.next
        if (first.isEmpty()) return unchanged("没有可添加的条目，请检查重复、兴趣词或剩余容量。")
        val next = InterestRules.merge(p.interests, first, now)
        if (next == p.interests) return unchanged("这批兴趣已导入或没有有效兴趣词，原记录不变。")
        val updated = s.withImports(next)
        val count = next.first().items.size
        val more = plan.later
        val after = if (more.isEmpty()) InterestUi(tab = 2,
            notice = "已导入 $count 条。下次真实自动推荐会参考这里的兴趣词。")
        else ui.copy(text = "", preview = more, excluded = emptySet(),
            notice = "已导入 $count 条。剩余 ${more.size} 条请另行确认。")
        return updated to after.copy(batches = next, paused = p.paused, live = s.real)
    }
}
