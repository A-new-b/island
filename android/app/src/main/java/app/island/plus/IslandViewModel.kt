package app.island.plus

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** All changes run on the main thread. The queue persists them in UI order, including the final anchor before launch. */
class IslandViewModel(app: Application) : AndroidViewModel(app) {
    var state by mutableStateOf(IslandState())
        private set
    var ready by mutableStateOf(false)
        private set
    var storageError by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var used by mutableIntStateOf(0)
        private set
    var remembered by mutableStateOf(false)
        private set
    var hasKey by mutableStateOf(false)
        private set
    var access by mutableStateOf(false)
    var chat by mutableStateOf(false)
    val feedAdvance = FeedAdvance()
    var visibleCard: Work? = null
    private var chatCard: Work? = null
    fun beginChat() {
        touched()
        chatCard = if (state.tab == 0) visibleCard else null
        chat = true
    }
    var scrollToken by mutableIntStateOf(0)
        private set
    var pending by mutableStateOf<List<Work>?>(null)
        private set
    var configuring by mutableStateOf(false)
        private set
    private var key = ""
    private var generation = 0
    private var running: Job? = null
    private val notices = Channel<String>(Channel.BUFFERED)
    val notifications = notices.receiveAsFlow()
    fun notifyUser(msg: String) { notices.trySend(msg) }
    private val vault = KeyVault(app)
    private val budget = Allowance(app)
    private val db = IslandDb.get(app).snapshots()
    private data class Write(val value: IslandState, val done: CompletableDeferred<Boolean>? = null)
    private val writes = Channel<Write>(Channel.UNLIMITED)
    private var started = false
    private var interacted = false
    private var usageRefresh = 0

    init {
        viewModelScope.launch(Dispatchers.IO) {
            var previous: List<Snapshot> = emptyList()
            for ((value, done) in writes) {
                try {
                    val rows = LocalFormat.encode(value)
                    val changed = rows.filterNot(previous::contains)
                    if (changed.isNotEmpty()) db.put(changed)
                    previous = rows
                    done?.complete(true)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    done?.complete(false)
                    notifyUser("本次更改未保存，请检查设备空间")
                }
            }
        }
        load()
    }

    fun load() {
        if (ready) return
        storageError = false
        viewModelScope.launch {
            try {
                val restored = withContext(Dispatchers.IO) { LocalFormat.decode(db.all()) }
                key = withContext(Dispatchers.IO) { vault.load() }.orEmpty()
                remembered = key.isNotBlank()
                hasKey = remembered
                state = restored
                refreshUsage()
                ready = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { storageError = true }
        }
    }

    fun refreshUsage() {
        val revision = ++usageRefresh
        viewModelScope.launch(Dispatchers.IO) {
            val count = runCatching { budget.used() }.getOrDefault(999)
            withContext(Dispatchers.Main) { if (revision == usageRefresh) used = count }
        }
    }

    fun onFirstDisplay(restoring: Boolean) {
        if (started || !ready) return
        started = true
        val p = state.profile
        if (restoring || state.tab != 0 || !state.real || !state.automatic || !hasKey ||
            p.lastAuto == LocalDate.now().toString() || p.home.index > 0 || p.home.offset > 0 ||
            p.homeSearch != null || p.home.opened.isNotBlank() || p.query.isNotBlank()) return
        update(p.copy(lastAuto = LocalDate.now().toString()))
        request("", true, daily = true)
    }

    fun change(next: IslandState) {
        if (!ready || next == state) return
        state = next
        writes.trySend(Write(next))
    }
    fun update(p: Profile) = change(state.update(p))
    fun touched() { interacted = true }
    fun tab(i: Int) { touched(); if (i != state.tab) change(state.copy(tab = i)) }
    fun switch() {
        cancel()
        change(state.copy(auto = !state.auto).seeded())
        notifyUser(if (state.auto) "已切换到自动学习" else "已切换到自己掌舵")
    }
    fun swapPet() = change(state.copy(gull = !state.gull))
    fun cancel() {
        feedAdvance.cancel()
        generation++
        running?.cancel()
        running = null
        busy = false
        pending = null
    }
    fun setAccess(raw: String, keep: Boolean, limit: Int, automatic: Boolean, live: Boolean, clear: Boolean) {
        if (configuring) return
        val newKey = if (clear) "" else raw.trim().ifBlank { key }
        if (live && newKey.isBlank() && !clear) { notifyUser("请先输入北京地域的百炼 Key"); return }
        if (newKey.isNotEmpty() && (newKey.length !in 8..512 || newKey.any { it.code !in 33..126 })) {
            notifyUser("请检查 Key 的格式"); return
        }
        cancel()
        configuring = true
        if (clear) {
            key = ""
            hasKey = false
            change(state.copy(real = false, automatic = false, tab = 0).seeded())
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (keep && newKey.isNotBlank()) vault.save(newKey) else vault.clear()
                }
                key = newKey
                hasKey = newKey.isNotBlank()
                remembered = keep && hasKey
                change(state.copy(real = live && hasKey, limit = limit.coerceIn(1, 999),
                    automatic = automatic && hasKey, tab = 0).seeded())
                access = false
                notifyUser(when {
                    clear -> "已清除 Key，回到本地演示"
                    state.real -> "已启用百炼，点击「找作品」开始"
                    else -> "已切换到本地演示"
                })
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                notifyUser(if (clear) "已停用 Key，本机存储清除失败，请重试" else "设置未保存，请检查本机凭证存储")
            }
            finally { configuring = false }
        }
    }

    fun chooseFilter(source: String, format: String, topic: String) {
        cancel()
        val p = state.profile.copy(source = source, format = format, topic = topic, exhausted = false, home = Anchor())
        if (!state.real) {
            val options = p.rank(Demo.items, state.auto).filter(p::accepts).filter(DemoMatch(p.query)::matches)
            update(p.copy(feed = options.take(6), batch = 1, exhausted = options.size <= 6))
        } else update(p)
        scrollToken++
    }

    fun anchor(slot: String, tab: Int, a: Anchor) {
        if (!ready || state.slot != slot || tab != state.tab || tab == 2) return
        val p = state.profile
        update(if (tab == 0) p.copy(home = a) else p.copy(saved = a))
    }

    suspend fun prepareOpen(w: Work, anchor: Anchor): Boolean {
        touched()
        cancel()
        val s = state
        val p = s.profile
        val destination = anchor.copy(opened = w.id)
        update(if (s.tab == 0) p.copy(home = destination) else p.copy(saved = destination))
        val done = CompletableDeferred<Boolean>()
        writes.send(Write(state, done))
        return done.await()
    }

    fun hide(w: Work, style: Boolean) {
        val s = state
        val p = s.profile
        update(p.feedback(w, style, s.auto && w.demo != s.real))
        notifyUser(if (style) "后续会减少这种讲法，当前作品保留" else "已隐藏，可在偏好里恢复")
    }

    fun ask(text: String, search: Boolean): Boolean {
        if (busy || !ready || configuring || text.isBlank()) return false
        if ((key.isNotBlank() && text.contains(key)) || Regex("(?i)sk-[A-Za-z0-9_-]{12,}").containsMatchIn(text)) {
            notifyUser("这段话可能含有 Key，请删去后重试")
            return false
        }
        touched()
        if (!search && CardExplanation.recognizes(text)) {
            val p = state.profile
            val reply = CardExplanation.reply(chatCard, state)
            val exchange = listOf(Line(text.trim(), true, local = true), Line(reply, false, state.gull, local = true))
            update(p.copy(messages = (p.messages + exchange).takeLast(60)))
            return true
        }
        if (state.real && !hasKey) { access = true;return false }
        if (state.real && used >= state.limit) { refreshUsage(); return false }
        request(text.trim(), search, fromChat = true)
        return true
    }

    fun loadMore(automatic: Boolean) {
        if (state.tab != 0 || busy || state.profile.exhausted || pending != null) return
        if (automatic && state.real && (!state.automatic || !hasKey || used >= state.limit)) return
        request(state.profile.query, true, append = true)
    }

    fun refresh() {
        if (!busy) { touched();request(state.profile.query, true) }
    }

    fun acceptPending() {
        pending?.let { results ->
            val p = state.profile
            update(p.copy(feed = results, home = Anchor(), batch = p.batch + 1, exhausted = false))
            scrollToken++
        }
        pending = null
    }

    private fun request(text: String, search: Boolean, append: Boolean = false, daily: Boolean = false,
                        fromChat: Boolean = false) {
        if (busy || !ready || configuring) return
        val s = state
        val p = s.profile
        if (s.real && !hasKey) { if (!daily) access = true;return }
        if (s.real && used >= s.limit) { notifyUser("今天的 AI 次数已用完，可查看缓存或调整上限");return }
        val ticket = ++generation
        val history = if (fromChat) Dialogue.history(p, text, search) else emptyList()
        val token = key
        val query = if (append && text.isNotBlank()) "$text。请补充其他作品，避开刚才列出的内容。" else text
        val match = DemoMatch(text)
        val topic = match.positiveTopic
        if (fromChat) update(Dialogue.begin(p, text))
        busy = true
        pending = null
        running = viewModelScope.launch {
            fun current() = generation == ticket && state.slot == s.slot
            fun addReply(reply: String, success: Boolean = false) {
                var next = Dialogue.end(state.profile, text, reply, s.gull, search, accepted = success && s.real)
                if (success && topic != null) next = next.note(s.auto, Signal(topic, "对话", 1))
                update(next)
            }
            val charge: () -> Unit = {
                if (!budget.reserve(s.limit)) throw IllegalStateException("今天的 AI 次数已用完")
            }
            try {
                if (!search) {
                    val msg = if (!s.real) {
                        delay(220)
                        if (s.gull) "海风正好，想出航去看看什么？切到「找作品」，我可以从演示选集里挑几条。"
                        else "我在灯塔下听着呢。现在是本地演示，可以试试找摄影、编程或生活作品。"
                    } else withContext(Dispatchers.IO) {
                        Bailian.chat(token, text, p.memories.takeLast(4).joinToString(), history, s.gull, charge)
                    }
                    if (current()) addReply(msg, success = true)
                    return@launch
                }
                val candidates = if (s.real) withContext(Dispatchers.IO) {
                    val exclude = if (append) p.feed.takeLast(6).joinToString("、") { it.title.take(20) } else ""
                    val q = if (exclude.isEmpty()) query else "$query 已有作品：$exclude"
                    Bailian.search(token, q, p.preference(s.auto), p.source, history, charge)
                } else { delay(180); Demo.items }
                if (!current()) return@launch
                val now = state.profile
                val previousIds = now.feed.mapTo(hashSetOf()) { it.id }
                var sorted = now.rank(candidates, s.auto, text).filter(now::accepts)
                if (!s.real) sorted = sorted.filter(match::matches)
                val fresh = if (append) sorted.filterNot { it.id in previousIds || it.id in now.seen }
                    else sorted.sortedBy { when { it.id in now.seen -> 2; !fromChat && it.id in previousIds -> 1; else -> 0 } }
                val batch = fresh.take(6)
                if (batch.isEmpty()) {
                    if (append) update(now.copy(exhausted = true))
                    val tip = if (append) "暂时没有新作品了" else if (s.real) "没有符合筛选条件的作品，试试调整筛选" else "演示选集里暂无匹配，试试摄影、编程或生活"
                    if (fromChat) addReply(tip) else notifyUser(tip)
                    return@launch
                }
                if (daily && (interacted || state.tab != 0 || chat)) {
                    pending = batch
                    return@launch
                }
                val feed = if (append) now.feed + batch else batch
                update(now.copy(feed = feed, query = text, home = if (append) now.home else Anchor(),
                    homeSearch = if (append) now.homeSearch else null,
                    batch = now.batch + 1, exhausted = (!s.real && fresh.size <= 6) || feed.size >= 300))
                if (!append) scrollToken++
                if (fromChat) {
                    addReply("为你挑出 ${batch.size} 条${if (s.real) "作品" else "演示作品"}，已经放在发现页。", success = true)
                    chat = false
                    tab(0)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!current()) return@launch
                val message = when (e) {
                    is IOException -> e.message?.take(95) ?: "联网失败，请重试"
                    is IllegalStateException -> if (e.message?.contains("次数") == true) "今天的 AI 次数已用完" else "请求未能完成，请检查用量设置"
                    else -> "这次没有完成，请稍后再试"
                }
                if (append) update(state.profile.copy(exhausted = true))
                if (fromChat) addReply(message) else notifyUser(message)
            } finally {
                if (current()) { busy = false; running = null }
                if (s.real) refreshUsage()
            }
        }
    }
}
