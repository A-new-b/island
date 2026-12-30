package app.island.plus

import androidx.compose.runtime.*
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.*

/** Reading history can expire. Confirmed AI entries remain until the owner deletes them. */
internal object KnowledgePolicy {
    fun pending(state: IslandState): List<Work> {
        val shelf = state.shelf
        val skip = shelf.entries.mapTo(hashSetOf()) { it.work.id }.apply { addAll(shelf.excluded) }
        // A history snapshot carries more context than a neutral shared bookmark.
        return (shelf.history.asSequence().map { it.work } + state.bookmarks.asSequence())
            .filter { it.id !in skip && (shelf.excluded.isEmpty() || OriginKeys.store(it.id) !in shelf.excluded) }
            .filter { it.title.isNotBlank() && !PrivateText.suspect(it.title) && (!state.real || it.eligibleForAi) }
            .filter { skip.add(it.id) }
            .toList().asReversed()
    }

    fun fingerprint(state: IslandState, batch: List<Work>): String {
        val text = state.slot + "|" + state.aiIdentity + "|" + batch.joinToString("\n") { it.id }
        return androidIndependentDigest(text)
    }

    private fun androidIndependentDigest(text: String) = java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    fun automatic(state: IslandState): List<Work> {
        if (!state.real || state.shelf.autoProvider != state.aiIdentity) return emptyList()
        // A failed batch stays paused, even on a restart. A manual action resumes it.
        if (state.shelf.attempted.isNotEmpty()) return emptyList()
        return pending(state).take(5).takeIf { it.size == 5 }.orEmpty()
    }

    fun add(state: IslandState, rows: List<KnowledgeEntry>, allowed: Set<String>): IslandState {
        val valid = pending(state).filter { it.id in allowed }.associateBy { it.id }
        val entries = rows.mapNotNull { row ->
            valid[row.work.id]?.let { row.copy(work = it) }
        }.distinctBy { it.work.id }
        if (entries.isEmpty()) return state
        return state.withShelf(state.shelf.copy(
            entries = entries + state.shelf.entries, attempted = ""
        ))
    }

    fun forget(state: IslandState, ids: Set<String>): IslandState {
        val shelf = state.shelf
        return state.withShelf(shelf.copy(entries = shelf.entries.filterNot { it.work.id in ids },
            excluded = shelf.excluded + ids.map { OriginKeys.store(it) }, attempted = ""))
    }
}

internal class KnowledgeController(private val vm: IslandViewModel, private val scope: CoroutineScope) {
    var query by mutableStateOf("")
        private set
    fun draft(text: String) {
        if (busy || text.length > 400 || vm.privateInput(text)) return
        if (query != text) {
            query = text
            response = null
            status = ""
        }
    }
    var response by mutableStateOf<KnowledgeAnswer?>(null)
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    private var generation = 0L
    private var job: Job? = null
    private var timer: Job? = null
    private var foreground = false
    private var cleanup: Job? = null

    fun resumed() {
        foreground = true
        schedule()
        cleanup?.cancel()
        cleanup = scope.launch {
            while (isActive) {
                delay(60_000)
                if (vm.ready) vm.change(vm.state.pruneHistory())
            }
        }
    }
    fun paused() {
        foreground = false
        timer?.cancel()
        cleanup?.cancel()
    }

    fun reset() {
        stop()
        timer?.cancel()
        query = ""
        response = null
        status = ""
    }

    fun stop() {
        generation++
        job?.cancel()
        job = null
        busy = false
        status = "已停止，发出的请求仍可能计费。"
    }

    fun toggleAuto(enabled: Boolean) {
        if (enabled && vm.session() == null) { vm.access = true; return }
        if (!enabled && busy) stop()
        val s = vm.state
        vm.change(s.withShelf(s.shelf.copy(autoProvider = if (enabled) s.aiIdentity else "", attempted = "")))
        status = if (enabled) "已开启。每满 5 条会在前台整理，使用当前模型。" else "自动整理已关闭，已有资料会保留。"
        schedule()
    }

    fun schedule() {
        timer?.cancel()
        if (!foreground || !vm.ready || busy || vm.configuring || !vm.state.real ||
            vm.state.shelf.autoProvider != vm.state.aiIdentity) return
        timer = scope.launch {
            delay(1600)
            if (!foreground || busy || !vm.ready || vm.configuring || vm.session() == null) return@launch
            if (vm.used >= vm.state.limit) return@launch
            if (vm.access || vm.busy || vm.captions.visible || vm.tutorial != null) return@launch
            val batch = KnowledgePolicy.automatic(vm.state)
            if (batch.isNotEmpty()) organize(batch, automatic = true)
        }
    }

    fun forget(ids: Set<String>) {
        if (busy) stop()
        response = null
        val s = vm.state
        vm.change(KnowledgePolicy.forget(s, ids))
        status = "已移出 AI 收藏夹，原历史和手动收藏未改变。"
    }

    fun restore() {
        val s = vm.state
        vm.change(s.withShelf(s.shelf.copy(excluded = emptySet(), attempted = "")))
        status = "仍在历史或手动收藏中的作品可以重新整理。"
    }

    private fun execute(description: String, block: suspend (IslandState, AiSession?, () -> Boolean) -> Unit) {
        if (busy || vm.configuring) return
        val initial = vm.state
        val session = vm.session()
        if (initial.real && session == null) { vm.access = true; return }
        if (initial.real && vm.used >= initial.limit) { status = "今日 AI 额度已用完。已有主题仍可浏览。"; return }
        val ticket = ++generation
        busy = true
        status = description
        response = null
        fun current() = ticket == generation && vm.state.slot == initial.slot &&
            vm.state.aiIdentity == initial.aiIdentity && !vm.configuring
        job = scope.launch(start = CoroutineStart.LAZY) {
            var next = false
            try {
                block(initial, session, ::current)
                next = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (current()) {
                    val msg = e.message.orEmpty()
                    status = if ((e is IOException || e is IllegalArgumentException || e is IllegalStateException) &&
                        msg.any { it in '一'..'龥' } && !vm.privateInput(msg) && "://" !in msg) msg.take(120)
                        else "本次没有得到可核对的结果，请稍后再试。"
                    if (initial.real && vm.state.shelf.attempted.isNotBlank()) status += " 自动整理已暂停，请手动重试。"
                }
            } finally {
                if (ticket == generation) {
                    job = null
                    busy = false
                    if (next) schedule()
                }
            }
        }
        job?.start()
    }

    fun organize(selected: List<Work>, automatic: Boolean = false) {
        val current = KnowledgePolicy.pending(vm.state).associateBy { it.id }
        val batch = selected.distinctBy { it.id }.mapNotNull { current[it.id] }.take(10)
        if (batch.isEmpty()) { status = "暂无新作品。"; return }
        if (automatic && batch != KnowledgePolicy.automatic(vm.state)) return
        execute("正在整理 ${batch.size} 条作品…") { s, session, active ->
            if (s.real && (automatic || s.shelf.autoProvider == s.aiIdentity)) {
                val mark = KnowledgePolicy.fingerprint(s, batch)
                vm.change(s.withShelf(s.shelf.copy(attempted = mark)))
                check(vm.saveLibrary()) { "无法保存本批次，请检查空间后重试。" }
                if (!active() || (automatic && !foreground)) return@execute
                val available = KnowledgePolicy.pending(vm.state).mapTo(hashSetOf()) { it.id }
                if (batch.any { it.id !in available }) { status = "历史或收藏已变化，请重新整理。"; return@execute }
            }
            val charge = vm.captionCharge()
            val rows = withContext(Dispatchers.IO) {
                if (session == null) KnowledgeEngine.sample(batch)
                else KnowledgeEngine.organize(session, batch, s.shelf.entries, charge)
            }
            if (!active()) return@execute
            val before = vm.state
            val next = KnowledgePolicy.add(before, rows, batch.mapTo(hashSetOf()) { it.id })
            val added = next.shelf.entries.size - before.shelf.entries.size
            check(added > 0) { "没有新增可用资料。" }
            vm.change(next)
            status = if (session == null) "本地练习已整理 $added 条，未调用 AI。" else "新归档 $added 条，点主题查看原作。"
        }
    }

    fun ask(question: String) {
        val q = question.trim()
        if (q.isEmpty() || q.length > 400) { status = "请用 400 字以内提问。"; return }
        if (vm.privateInput(q)) { status = "请先去掉可能的密钥。"; return }
        if (vm.state.shelf.entries.isEmpty()) { status = "先整理几条作品再提问。"; return }
        execute("正在从这个档案的 AI 收藏夹找依据…") { s, session, active ->
            val charge = vm.captionCharge()
            val answer = withContext(Dispatchers.IO) {
                if (session == null) {
                    val local = KnowledgeEngine.retrieve(s.shelf.entries, q).map { it.work }
                    KnowledgeAnswer(if (local.isEmpty()) "本地练习没有匹配，试试作品主题。"
                        else "本地练习找到以下相关作品。启用真实模型后可基于资料回答。", local)
                } else KnowledgeEngine.ask(session, q, s.shelf.entries, charge)
            }
            if (active()) {
                val valid = vm.state.shelf.entries.mapTo(hashSetOf()) { it.work.id }
                if (answer.sources.all { it.id in valid }) {
                    response = answer
                    status = ""
                }
            }
        }
    }
}
