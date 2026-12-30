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
    private val keys = mutableStateMapOf<AiProvider, String>()
    private val savedKeys = mutableStateMapOf<AiProvider, Boolean>()
    fun hasProvider(provider: AiProvider) = !keys[provider].isNullOrEmpty()
    fun isRemembered(provider: AiProvider) = savedKeys[provider] == true
    fun modelFor(provider: AiProvider) = state.modelFor(provider)
    val remembered get() = isRemembered(state.provider)
    val hasKey get() = hasProvider(state.provider)
    private val key get() = keys[state.provider].orEmpty()
    internal fun session(): AiSession? = if (state.real && hasKey && !configuring)
        AiSession(state.provider, modelFor(state.provider), key) else null
    internal fun privateInput(value: String) = PrivateText.suspect(value) ||
        keys.values.any { it.isNotEmpty() && value.contains(it) }

    var libraryTab by mutableIntStateOf(0)
    var folderWork by mutableStateOf<Work?>(null)
        private set
    fun pickFolder(work: Work?) { folderWork = work }
    internal val knowledge = KnowledgeController(this, viewModelScope)
    fun onFront() {
        if (ready) change(state.pruneHistory())
        knowledge.resumed()
    }
    fun onBackground() { knowledge.paused() }
    internal fun visit(w: Work, accepted: Boolean, chooser: Boolean) {
        val fromLibrary = related == null && state.tab == 1 && libraryTab != 0
        val next = if (fromLibrary) state else state.afterLaunch(w, accepted, chooser)
        change(if (accepted && !chooser) next.recordVisit(w) else next)
    }
    internal fun overlayFavorite(w: Work): OverlayFavorite {
        val slot = state.slot
        return OverlayFavorite(w.title, { state.bookmarks.any { it.id == w.id } }, {
            if (state.slot == slot && state.bookmarks.none { it.id == w.id }) change(state.toggleBookmark(w))
        })
    }
    var access by mutableStateOf(false)
    var chat by mutableStateOf(false)
    val feedAdvance = FeedAdvance()
    internal val captions = CaptionController(app, viewModelScope)
    internal fun captionKey() = keys[AiProvider.BAILIAN]?.takeIf { state.real && !configuring }
    internal fun captionCharge() = charge(state.limit)
    internal suspend fun saveLibrary() = writer.flush(state)
    override fun onCleared() {
        captions.stop()
        super.onCleared()
    }
    internal val imports = ImportController(viewModelScope, { state }, ::change, ::fromInterest)

    fun importInterests(shared: String? = null) {
        touched()
        if (shared != null && (shared.isBlank() || shared.length > 32768)) {
            notifyUser("分享内容为空或太长，请分次粘贴作品链接")
            return
        }
        val occupied = shared != null && (captions.visible || folderWork != null || related != null || chat || access || busy || configuring)
        if (occupied || !imports.start(shared)) {
            notifyUser("保留当前操作。请完成后重新分享，或复制链接到「导入兴趣」。")
            return
        }
        cancel()
        chat = false
        access = false
    }

    private fun fromInterest(seed: InterestSeed) = beginRelated(seed, fromImports = true)

    internal var related by mutableStateOf<RelatedUi?>(null)
        private set

    fun beginRelated(seed: InterestSeed, fromImports: Boolean) {
        if (busy || configuring) {
            notifyUser("请等当前查找完成，或先取消")
            return
        }
        touched()
        feedAdvance.cancel()
        related = RelatedUi(seed, fromImports = fromImports)
    }

    fun closeRelated() {
        cancel()
        related = null
        if (state.profile.relatedReturn != null) update(state.profile.copy(relatedReturn = null))
    }

    // Both system Back and the toolbar must read the active state at event time.
    // A callback retained from the first form has no previous results to return to.
    fun backFromRelated() {
        when (related?.backAction(busy) ?: return) {
            RelatedBack.CANCEL -> cancel()
            RelatedBack.RESULTS -> adjustRelated(false)
            RelatedBack.ORIGIN -> closeRelated()
        }
    }

    fun adjustRelated(choosing: Boolean) {
        if (busy) return
        val old = related ?: return
        if (choosing && old.seed == null || !choosing && old.items.isEmpty()) return
        related = old.copy(choosing = choosing, message = "")
    }

    fun editRelated(tags: List<String>) {
        val form = related ?: return
        val seed = form.seed ?: return
        if (busy || !form.choosing || form.items.isNotEmpty()) return
        val edited = seed.copy(tags = InterestRules.selected(seed.copy(tags = tags)))
        related = form.copy(seed = edited, message = "")
    }

    fun startRelated(source: String) {
        val form = related ?: return
        val seed = form.seed ?: return
        if (busy || !form.choosing || !ready || configuring) return
        if (source != "全部" && (source != seed.source || !form.specific)) return
        if (form.hasResultsFor(source)) {
            adjustRelated(false)
            return
        }
        val s = state
        val selectedModel = session()
        val scope = if (form.fromImports || s.tab != 0) s.profile.copy(query = "") else s.profile
        if (Related.query(seed).isEmpty()) {
            related = form.copy(message = "没有可用的主题，换一条作品试试。")
            return
        }
        if (s.real && (!hasKey || used >= s.limit)) {
            refreshUsage()
            related = form.copy(message = if (!hasKey) "请先到 AI 设置填写当前服务的密钥。" else "今天的 AI 次数已用完。")
            return
        }
        val ticket = ++generation
        busy = true
        related = form.copy(message = "")
        running = viewModelScope.launch {
            fun current() = generation == ticket && state.slot == s.slot && related != null
            try {
                val list = withContext(Dispatchers.Default) {
                    if (s.real) {
                        val candidates = AiText.search(requireNotNull(selectedModel), Related.query(seed), "",
                            source, emptyList(), null, charge(s.limit)).filter { source == "全部" || it.source == source }
                        Related.select(seed, source, scope, candidates, demo = false)
                    }
                    else Related.select(seed, source, scope, Demo.items, demo = true)
                }
                if (!current()) return@launch
                if (list.isEmpty()) {
                    val place = if (s.real) "这次" else "演示选集里"
                    related = form.copy(message = "${place}没找到不同的同类作品。可以换个范围，或返回原列表。")
                } else {
                    if (s.profile.relatedReturn != null) update(state.profile.copy(relatedReturn = null))
                    related = form.copy(source = source, items = list, choosing = false, anchor = Anchor(), message = "")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (current()) related = form.copy(message = when (e) {
                    is IOException -> e.message.orEmpty().take(95).ifBlank { "网络暂不可用，请稍后重试。" }
                    is IllegalStateException -> "暂时无法记录次数，请检查 AI 用量。"
                    else -> "本次未完成，可以返回原列表。"
                })
            } finally {
                if (current()) { busy = false; running = null }
                if (s.real) refreshUsage()
            }
        }
    }

    fun relatedAnchor(anchor: Anchor) {
        val current = related ?: return
        if (!current.choosing) related = current.copy(anchor = anchor)
    }
    var visibleCard: Work? = null
    private var chatCard: Work? = null
    var startSearch by mutableStateOf(false)
        private set
    var initialDraft by mutableStateOf("")
        private set
    internal var conflict by mutableStateOf<Relaxation?>(null)
        private set
    var appending by mutableStateOf(false)
        private set

    fun beginChat(search: Boolean = false, draft: String = "") {
        touched()
        feedAdvance.cancel()
        startSearch = search
        initialDraft = draft.take(120)
        conflict = null
        chatCard = if (state.tab == 0) visibleCard else null
        chat = true
    }

    fun extendSearch(text: String) {
        beginChat(true, text)
        if (!state.real && text.isNotBlank()) ask(text, true)
    }

    fun restoreList() {
        touched()
        cancel()
        update(state.profile.resumeList())
        scrollToken++
    }

    fun relax() {
        val choice = conflict ?: return
        if (busy) return
        if (choice.choices.isEmpty()) {
            ask(choice.query, search = true, ignoreOnce = true)
            return
        }
        // The previous response already contains eligible works. Reuse it without a second network turn.
        val next = state.profile.forQuestion(choice.requested, true)
        val list = Browse.matches(next, choice.choices, state.auto, choice.query, state.real, choice.requested)
        if (list.isEmpty()) {
            conflict = null
            notifyUser("这些候选已被排除，请换个方向")
            return
        }
        val p = Browse.display(next, list, choice.query, false, state.real,
            exhausted = !state.real && list.size <= Browse.BATCH, freshTask = true)
        update(p.copy(messages = (p.messages + Line("这次已放宽筛选，结果在发现页。", false, state.gull, local = true)).takeLast(60)))
        conflict = null
        chat = false
        scrollToken++
        tab(0)
    }
    var scrollToken by mutableIntStateOf(0)
        private set
    var pending by mutableStateOf<List<Work>?>(null)
        private set
    var configuring by mutableStateOf(false)
        private set
    private var generation = 0
    private var running: Job? = null
    private val notices = Channel<String>(Channel.BUFFERED)
    val notifications = notices.receiveAsFlow()
    fun notifyUser(msg: String) { notices.trySend(msg) }
    private val vaults = AiProvider.entries.associateWith { KeyVault(app, it) }
    private val budget = Allowance(app)
    private val db = IslandDb.get(app).snapshots()
    private val writer = SnapshotWriter(viewModelScope, db::applyChanges) {
        notifyUser("本次更改未保存，请检查设备空间")
    }
    var started by mutableStateOf(false)
        private set
    internal var tutorial by mutableStateOf<Tutorial?>(null)
        private set
    private var cleanInstall = false
    private var interacted = false
    private var usageRefresh = 0

    init { load() }

    fun load() {
        if (ready) return
        storageError = false
        viewModelScope.launch {
            try {
                val (restored, fresh) = withContext(Dispatchers.IO) {
                    val rows = db.all()
                    val decoded = LocalFormat.decode(rows)
                    writer.existing(rows)
                    val fresh = rows.isEmpty() && runCatching {
                        val app = getApplication<Application>()
                        @Suppress("DEPRECATION")
                        val info = app.packageManager.getPackageInfo(app.packageName, 0)
                        Tutorial.cleanInstall(rows.isEmpty(), info.firstInstallTime, info.lastUpdateTime)
                    }.getOrDefault(false)
                    decoded to fresh
                }
                cleanInstall = fresh
                val recovered = withContext(Dispatchers.IO) {
                    vaults.mapNotNull { (provider, vault) ->
                        vault.load()?.takeIf { it.isNotBlank() }?.let { provider to it }
                    }
                }
                for ((provider, secret) in recovered) {
                    keys[provider] = secret
                    savedKeys[provider] = true
                }
                // A new explicit system share takes priority over a stale external visit.
                if (imports.ui != null && restored.profile.relatedReturn != null) {
                    state = restored.update(restored.profile.copy(relatedReturn = null))
                    writer.offer(state)
                } else state = restored
                restored.profile.relatedReturn?.takeIf { imports.ui == null }?.let { r ->
                    if (r.fromImports) { imports.start(); imports.act(InterestAction.Tab(2)) }
                    related = Related.resume(r)
                }
                refreshUsage()
                ready = true
                change(state.pruneHistory())
                knowledge.schedule()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { storageError = true }
        }
    }

    private fun charge(limit: Int) = budget.charge(limit) { viewModelScope.launch { refreshUsage() } }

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
        val occupied = interacted || related != null || imports.ui != null
        tutorial = Tutorial.offer(state, cleanInstall, hasKey, restoring, occupied)
        if (tutorial != null) {
            touched()
            return
        }
        val today = LocalDate.now().toString()
        if (restoring || occupied || !AutomaticRequests.dailyAllowed(state, today, hasKey)) return
        update(state.profile.copy(lastAuto = today))
        request("", true, daily = true)
    }

    fun replayTutorial() {
        if (!ready || busy || configuring || chat || access || imports.ui != null || related != null) return
        touched()
        feedAdvance.cancel()
        tutorial = Tutorial(firstRun = false)
    }

    internal fun advanceTutorial(next: Tutorial?) {
        val current = tutorial ?: return
        if (next == null) change(current.completed(state))
        tutorial = next
    }

    fun arrivingFromOutside() {
        touched()
        tutorial = null
    }

    fun change(next: IslandState) {
        if (!ready || configuring || next == state) return
        val before = state
        state = next
        writer.offer(next)
        if (before.slot != next.slot) {
            libraryTab = 0
            folderWork = null
            knowledge.reset()
        }
        if (before.slot != next.slot || next.library !== before.library || next.bookmarks !== before.bookmarks)
            knowledge.schedule()
    }
    fun update(p: Profile) = change(state.update(p))
    fun touched() { interacted = true }
    fun tab(i: Int) {
        touched()
        if (i != state.tab) {
            if (appending) cancel()
            change(state.copy(tab = i))
        }
    }
    fun jumpWithinList(tab: Int, destination: Anchor) {
        if (state.tab != tab || tab !in 0..1 || !ready || configuring) return
        touched()
        feedAdvance.cancel()
        val p = state.profile
        val anchor = destination.copy(opened = "")
        update(if (tab == 1) p.copy(saved = anchor) else p.copy(home = anchor))
        scrollToken++
    }
    fun switch() {
        cancel()
        change(state.copy(auto = !state.auto).seeded())
        notifyUser(if (state.auto) "已切换到自动学习" else "已切换到自己掌舵")
    }
    fun swapPet() = change(state.copy(gull = !state.gull))
    fun cancel() {
        conflict = null
        appending = false
        feedAdvance.cancel()
        generation++
        running?.cancel()
        running = null
        busy = false
        pending = null
    }
    fun setAccess(provider: AiProvider, model: String, raw: String, keep: Boolean, limit: Int,
                  automatic: Boolean, live: Boolean, clear: Boolean) {
        if (configuring || captions.busy) return
        val newKey = if (clear) "" else raw.trim().ifBlank { keys[provider].orEmpty() }
        val name = model.trim().ifBlank { provider.defaultModel }
        if (live && !clear && newKey.isBlank()) { notifyUser("请填写${provider.label}的密钥"); return }
        if (newKey.isNotEmpty() && (newKey.length !in 8..512 || newKey.any { it.code !in 33..126 })) {
            notifyUser("请检查密钥格式"); return
        }
        if (live && (!provider.validModel(name) || privateInput(name) || name.contains(newKey))) {
            notifyUser("请检查模型名，密钥只能填在密钥栏"); return
        }
        if (live && keys.any { (p, value) -> p != provider && newKey == value }) {
            notifyUser("请为不同服务分别填写对应的密钥"); return
        }
        val before = if (clear || (live && raw.isNotBlank() && newKey != keys[provider]))
            state.revokeKnowledge(provider) else state
        val vault = vaults.getValue(provider)
        cancel()
        knowledge.reset()
        configuring = true
        viewModelScope.launch {
            try {
                if (clear) {
                    keys.remove(provider)
                    savedKeys.remove(provider)
                }
                if (clear && provider != before.provider) {
                    state = before
                    writer.offer(before)
                    withContext(Dispatchers.IO) { vault.clear() }
                    access = false
                    notifyUser("已清除${provider.label}的密钥")
                    return@launch
                }
                val selected = if (live && !clear) before.copy(provider = provider,
                    models = before.models + (provider.name to name)) else before
                val outcome = AccessSettings.apply(selected, limit, live && newKey.isNotBlank(), automatic, clear,
                    writer::flush, { state = it }) {
                    if (clear || live) {
                        withContext(Dispatchers.IO) {
                            if (keep && newKey.isNotBlank()) vault.save(newKey) else vault.clear()
                        }
                        if (live && !clear) {
                            keys[provider] = newKey
                            savedKeys[provider] = keep
                        }
                    }
                }
                if (outcome != AccessSettings.Outcome.SAVED) {
                    notifyUser(when (outcome) {
                        AccessSettings.Outcome.UNCHANGED -> "设置未保存，请检查本机空间后重试"
                        AccessSettings.Outcome.CREDENTIAL_CLEARED -> "密钥已清除，其他设置未保存，请检查本机空间"
                        else -> "服务未启用，已暂停自动推荐，请检查本机空间"
                    })
                    return@launch
                }
                if (before.slot != state.slot) libraryTab = 0
                access = false
                notifyUser(when {
                    clear -> "已清除密钥，回到本地演示"
                    state.real -> "已启用${provider.label} · $name"
                    else -> "已切换到本地演示"
                })
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                notifyUser(if (clear) "已停用密钥，本机存储清除失败，请重试" else "凭证未保存，请重试")
            } finally { configuring = false; knowledge.schedule() }
        }
    }

    fun chooseFilter(source: String, format: String, topic: String, reset: Boolean = false) {
        val current = state.profile
        if (!reset && current.source == source && current.format == format && current.topic == topic) return
        if (!reset) SearchLimits.conflict(source, format, current.query, avoid = current.avoid)?.let {
            notifyUser("$it，请调整筛选")
            return
        }
        cancel()
        val p = state.profile.copy(source = source, format = format, topic = topic, exhausted = false,
            home = Anchor(), autoClaimed = false, homeSearch = null)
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

    fun markShown(slot: String, ids: Set<String>) {
        if (ids.isEmpty() || state.slot != slot || state.tab != 0 || !state.real) return
        val p = state.profile
        if (!p.shown.containsAll(ids)) update(p.copy(shown = p.shown + ids))
    }

    suspend fun prepareOpen(w: Work, anchor: Anchor): Boolean {
        touched()
        cancel()
        val s = state
        val destination = anchor.copy(opened = w.id)
        val origin = related
        if (origin == null && s.tab == 1 && libraryTab != 0) return writer.flush(s)
        if (origin != null) {
            if (origin.choosing || origin.items.none { it.id == w.id }) return false
            related = origin.copy(anchor = destination)
        }
        change(s.beforeOpen(w, anchor, origin?.checkpoint(destination)))
        return writer.flush(state) && (if (origin != null) related?.items == origin.items else related == null)
    }

    fun hide(w: Work, style: Boolean) {
        val s = state
        val p = s.profile
        update(p.feedback(w, style, s.auto && w.demo != s.real))
        notifyUser(if (style) "后续会减少这种讲法，当前作品保留" else "已隐藏，可在偏好里恢复")
    }

    fun remember(text: String) {
        if (privateInput(text)) {
            notifyUser("这段话可能含有密钥，请先删去")
            return
        }
        val p = state.profile
        update(p.copy(memories = (p.memories + text).distinct().takeLast(30)))
        notifyUser("已记在当前档案")
    }

    fun ask(text: String, search: Boolean, ignoreOnce: Boolean = false): Boolean {
        if (busy || !ready || configuring || text.isBlank()) return false
        if (search) SearchLimits.draft(state.profile, text, ignoreOnce)?.let {
            notifyUser("$it，请调整后再发")
            return false
        }
        if (privateInput(text)) {
            notifyUser("这段话可能含有密钥，请删去后重试")
            return false
        }
        touched()
        if (!search && CardExplanation.recognizes(text) && (!state.real || !hasKey || used >= state.limit)) {
            val p = state.profile
            val reply = CardExplanation.reply(chatCard, state)
            val exchange = listOf(Line(text.trim(), true, local = true), Line(reply, false, state.gull, local = true))
            update(p.copy(messages = (p.messages + exchange).takeLast(60)))
            return true
        }
        if (state.real && !hasKey) { access = true;return false }
        if (state.real && used >= state.limit) { refreshUsage(); return false }
        request(text.trim(), search, fromChat = true, ignoreOnce = ignoreOnce)
        return true
    }

    fun loadMore(trigger: FeedAdvance.Trigger) {
        val automatic = trigger != FeedAdvance.Trigger.MANUAL
        val s = state
        val p = s.profile
        if (captions.visible || tutorial != null || related != null || imports.ui != null || s.tab != 0 || busy ||
            !Browse.mayExtend(p) || pending != null || chat || access || p.homeSearch != null) return
        SearchLimits.conflict(p.source, p.format, p.query, avoid = p.avoid)?.let {
            if (!automatic) notifyUser("$it，已停止续看")
            return
        }
        if (s.real) {
            Browse.cached(p)?.let {
                update(it)
                notifyUser("已接上本地新作品 · 没用 AI 次数")
                return
            }
            // A gesture with no reliable terminal direction can never fall through to a paid request.
            if (trigger == FeedAdvance.Trigger.LOCAL_ONLY) return
            if (automatic) {
                if (p.autoClaimed || !s.automatic || !hasKey || used >= s.limit || configuring) return
                update(p.copy(autoClaimed = true))
            }
        }
        request(p.query, true, append = true, prefetch = automatic && s.real)
    }

    fun refresh() {
        if (!busy) { touched();request(state.profile.query, true) }
    }

    fun acceptPending() {
        pending?.let { results ->
            val p = state.profile
            update(Browse.display(p, results, "", append = false, live = true, exhausted = false))
            scrollToken++
        }
        pending = null
    }

    private fun request(text: String, search: Boolean, append: Boolean = false, daily: Boolean = false,
                        fromChat: Boolean = false, ignoreOnce: Boolean = false, prefetch: Boolean = false) {
        if (busy || !ready || configuring) return
        val s = state
        val retry = conflict?.takeIf { fromChat && ignoreOnce && it.query == text }
        val requested = when {
            !search -> null
            retry != null -> retry.requested
            fromChat -> RequestedSource.forTurn(s.profile.messages, text)
            else -> RequestedSource.read(text)
        }
        val p = if (search && fromChat) s.profile.forQuestion(requested, ignoreOnce) else s.profile
        if (search) SearchLimits.conflict(p.source, p.format, text, requested, p.avoid)?.let {
            if (!daily && !prefetch) notifyUser("$it，请调整筛选或查找要求")
            return
        }
        if (s.real && !hasKey) { if (!daily) access = true;return }
        if (s.real && used >= s.limit) { notifyUser("今天的 AI 次数已用完，可查看缓存或调整上限");return }
        val ticket = ++generation
        val history = if (fromChat) Dialogue.history(p, text, search) else emptyList()
        val effective = if (search) Dialogue.refined(text, history) else text
        val selectedModel = session()
        val activeCard = chatCard
        val match = DemoMatch(text)
        val topic = match.positiveTopic
        if (fromChat) update(Dialogue.begin(s.profile, text))
        busy = true
        appending = append
        conflict = null
        pending = null
        running = viewModelScope.launch {
            fun current() = generation == ticket && state.slot == s.slot
            fun addReply(reply: String, success: Boolean = false) {
                var next = Dialogue.end(state.profile, text, reply, s.gull, search, accepted = success && s.real)
                if (success && topic != null) next = next.note(s.auto, Signal(topic, "对话", 1))
                update(next)
            }
            val charge = charge(s.limit)
            try {
                if ((daily || prefetch) && !AutomaticRequests.committed(s, writer::flush) {
                        current() && state.tab == 0 && state.automatic && hasKey && !chat && !access &&
                            imports.ui == null && related == null && tutorial == null && !captions.visible && (!daily || !interacted)
                    }) return@launch
                if (!search) {
                    val msg = if (!s.real) {
                        delay(220)
                        if (s.gull) "海风正好，想出航去看看什么？切到「找作品」，我可以从演示选集里挑几条。"
                        else "我在灯塔下听着呢。现在是本地演示，可以试试找摄影、编程或生活作品。"
                    } else withContext(Dispatchers.IO) {
                        PartnerAI.reply(requireNotNull(selectedModel), s, activeCard, text, history, charge)
                    }
                    if (current()) addReply(msg, success = true)
                    return@launch
                }
                val candidates = if (s.real) withContext(Dispatchers.IO) {
                    val continuing = if (append) p.feed.takeLast(Browse.BATCH).map { it.title } else null
                    AiText.search(requireNotNull(selectedModel), text, p.preference(s.auto), requested ?: p.source,
                        history, continuing, charge)
                } else { delay(180); Demo.items }
                if (!current()) return@launch
                val now = if (fromChat) state.profile.forQuestion(requested, ignoreOnce) else state.profile
                val previousIds = now.feed.mapTo(hashSetOf()) { it.id }
                val all = Browse.matches(now, candidates, s.auto, effective, s.real, requested)
                val sorted = all.filter(now::accepts)
                val fresh = if (append) sorted.filterNot { it.id in previousIds || it.id in now.seen }
                    else sorted.sortedBy { when { it.id in now.seen -> 2; !fromChat && it.id in previousIds -> 1; else -> 0 } }
                val batch = fresh.take(6)
                if (batch.isEmpty()) {
                    if (append) update(now.copy(exhausted = true))
                    if (fromChat && !ignoreOnce && now.relaxable(requested) && (all.isNotEmpty() || s.real)) {
                        conflict = Relaxation(effective, all, requested)
                    }
                    val tip = when {
                        append -> "暂时没有新作品了"
                        conflict != null -> "「${now.filters()}」范围内没有符合的作品。可以只为这次查找放宽筛选。"
                        s.real -> "没有符合条件的作品，试试换个说法"
                        else -> "演示选集里暂无匹配，试试摄影、编程或生活"
                    }
                    if (fromChat) addReply(tip) else notifyUser(tip)
                    return@launch
                }
                if (daily && (interacted || state.tab != 0 || chat)) {
                    pending = batch
                    return@launch
                }
                update(Browse.display(now, batch, effective, append, s.real, !s.real && fresh.size <= Browse.BATCH,
                    freshTask = fromChat))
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
                if (fromChat && search && !ignoreOnce && p.relaxable(requested) &&
                    e is NoSources) conflict = Relaxation(effective, emptyList(), requested)
                if (fromChat) addReply(message) else notifyUser(message)
            } finally {
                if (current()) { busy = false; appending = false; running = null }
                if (s.real) refreshUsage()
            }
        }
    }
}
