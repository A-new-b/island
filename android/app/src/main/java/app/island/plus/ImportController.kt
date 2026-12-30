package app.island.plus

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import kotlinx.coroutines.*

/** Input survives a rotation, never a process restart. This controller does not have a model or a quota. */
internal class ImportController(
    private val scope: CoroutineScope,
    private val snapshot: () -> IslandState,
    private val save: (IslandState) -> Unit,
    private val similar: (InterestSeed) -> Unit,
    private val readPage: suspend (String, Int) -> StarsPage = Stars::read,
    private val worker: CoroutineDispatcher = Dispatchers.Default
) {
    var ui by mutableStateOf<InterestUi?>(null)
        private set
    private var task: Job? = null
    private var revision = 0
    private var known = emptySet<String>()

    private fun InterestUi.sync(): InterestUi = snapshot().let {
        copy(batches = it.learning.interests, paused = it.learning.paused, live = it.real)
    }

    /** A completed import can accept the next share. Never overwrite a draft, including one on another tab. */
    fun start(shared: String? = null): Boolean {
        val active = ui
        if (shared != null && active != null && (active.busy || active.previewing ||
                active.text.isNotEmpty() || active.username.isNotEmpty())) return false
        stop()
        val excess = shared != null && shared.length > 32768
        ui = InterestUi(text = if (excess) "" else shared.orEmpty(),
            notice = when {
                excess -> "分享内容太长，请分几次粘贴。"
                shared != null && shared.isBlank() -> "这次分享没有可用的文字，请复制作品链接后粘贴。"
                else -> ""
            }).sync()
        if (!shared.isNullOrBlank() && !excess) load(false)
        return true
    }

    fun stop() {
        revision++
        task?.cancel()
        task = null
        ui = null
        known = emptySet()
    }

    fun act(action: InterestAction) {
        val u = ui?.sync() ?: return
        if (u.busy && action != InterestAction.Cancel && action != InterestAction.Back) return
        when (action) {
            InterestAction.Back -> if (u.busy) act(InterestAction.Cancel) else if (u.previewing) {
                known = emptySet()
                ui = u.copy(previewing = false, preview = emptyList(), excluded = emptySet(),
                    notice = "", hasMore = false, page = 0)
            } else stop()
            InterestAction.Cancel -> {
                revision++
                task?.cancel()
                task = null
                ui = u.copy(busy = false, notice = "已取消读取，未更改兴趣。")
            }
            is InterestAction.Tab -> if (action.tab in 0..2 && !u.previewing)
                ui = u.copy(tab = action.tab, notice = "", username = "", hasMore = false, page = 0)
            is InterestAction.Text -> if (action.value.length <= 32768) ui = u.copy(text = action.value, notice = "")
            is InterestAction.Username -> if (action.value.length <= 80) ui = u.copy(username = action.value, notice = "")
            InterestAction.Preview -> if (u.tab in 0..1 && !u.previewing) load(false)
            InterestAction.More -> if (u.tab == 1 && u.previewing && u.hasMore && u.page < Imports.MAX_PAGES) load(true)
            is InterestAction.Tags -> ui = TopicSelection.edit(Imports.edit(u, action.id, action.tags), u.excluded)
            is InterestAction.Topics -> if (u.previewing) ui = TopicSelection.edit(u, action.excluded)
            is InterestAction.Remove -> ui = TopicSelection.edit(
                u.copy(preview = u.preview.filterNot { it.id == action.id }), u.excluded)
            InterestAction.Resume -> {
                val s = snapshot()
                if (s.learning.paused && u.previewing) {
                    save(s.copy(profiles = s.profiles + ("live-learn" to s.learning.copy(paused = false))))
                    ui = u.copy(notice = "已恢复自动学习，请检查兴趣词后再确认。").sync()
                }
            }
            InterestAction.Confirm -> {
                val (next, view) = Imports.confirm(snapshot(), u, System.currentTimeMillis())
                if (next != snapshot()) save(next)
                ui = view
                if (!view.previewing) known = emptySet()
            }
            is InterestAction.Undo -> {
                val s = snapshot()
                val rows = InterestRules.remove(s.learning.interests, action.batchId)
                val full = s.learning.interests.sumOf { it.items.size } >= InterestRules.MAX_ITEMS
                if ((!u.previewing || full) && rows != s.learning.interests) {
                    save(s.withImports(rows))
                    ui = u.copy(notice = if (u.previewing) "已腾出空间，保留了预览。请核对后再确认。"
                        else "已撤销这批兴趣，收藏和其他批次保留。").sync()
                }
            }
            is InterestAction.Similar -> if (u.tab == 2 && u.batches.any { action.seed in it.items }) similar(action.seed)
        }
    }

    private fun load(more: Boolean) {
        val u = ui ?: return
        if (u.busy) return
        val stars = u.tab == 1
        val page = if (more) u.page + 1 else 1
        val existing = if (more) known else emptySet()
        val request = ++revision
        ui = u.copy(busy = true, notice = "")
        task = scope.launch {
            try {
                val response = if (stars) readPage(u.username.trim(), page) else null
                val report = withContext(worker) {
                    val raw = response?.let { InputReport(it.items) } ?: ShareIntake.parse(u.text)
                    val proposed = Imports.preview(raw.items.filterNot { it.id in existing })
                    raw.copy(items = proposed, duplicates = raw.duplicates + raw.items.size - proposed.size)
                }
                if (request != revision) return@launch
                known = existing + report.items.map { it.id }
                val preview = (if (more) u.preview else emptyList()) + report.items
                val hasMore = response?.hasMore == true && page < Imports.MAX_PAGES
                val notice = listOfNotNull(
                    report.notice.takeIf { it.isNotBlank() },
                    if (report.duplicates > 0 && !report.notice.contains("重复")) "已去重 ${report.duplicates} 条。" else null,
                    if (preview.isEmpty() && report.notice.isBlank()) "没有可导入的内容，请换个标题或作品链接。" else null,
                    if (!hasMore && response?.hasMore == true) "本次最多预览最近 300 条。" else null
                ).joinToString(" ")
                ui = u.copy(busy = false, preview = preview, page = page, hasMore = hasMore,
                    previewing = preview.isNotEmpty() || hasMore, notice = notice).sync()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (request == revision) ui = u.copy(busy = false,
                    notice = if (stars && e is IOException) e.message.orEmpty().take(128).ifBlank { "暂时无法读取 GitHub 公开收藏。" }
                    else "暂时无法读取，请检查内容或换成作品链接。").sync()
            } finally {
                if (request == revision) task = null
            }
        }
    }
}
