package app.island.plus

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun Conversation(
    messages: List<Line>,
    gull: Boolean,
    demo: Boolean,
    remaining: Int,
    busy: Boolean,
    onClose: () -> Unit,
    onSwitch: () -> Unit,
    onSend: (String, Boolean) -> Boolean,
    onRemember: (String) -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
    startSearch: Boolean = false,
    profile: Profile = Profile(),
    initialDraft: String = "",
    onSendUnfiltered: (String) -> Boolean = { false },
    conflict: String? = null,
    onRelax: () -> Unit = {},
    aiReady: Boolean = false,
    service: String = "百炼",
    onKnowledge: (String) -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val name = if (gull) "远航海鸥" else "守塔猫"
    val other = if (gull) "守塔猫" else "远航海鸥"
    val scope = profile.resumeList().filters()
    var search by rememberSaveable(startSearch, initialDraft) {
        mutableStateOf(startSearch || !conflict.isNullOrBlank())
    }
    var draft by rememberSaveable(startSearch, initialDraft) { mutableStateOf(initialDraft) }
    var ignoreOnce by rememberSaveable(scope, startSearch, initialDraft) { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var toRemember by remember { mutableStateOf<String?>(null) }
    val unfiltered = search && scope.isNotEmpty() && ignoreOnce
    val limit = if (search) 600 else 1200
    val exhausted = !demo && remaining <= 0
    val local = !search && CardExplanation.recognizes(draft) && (demo || !aiReady || exhausted)
    val requested = remember(search, draft, messages) {
        if (search && draft.length <= 600) RequestedSource.forTurn(messages, draft) else null
    }
    val mismatch = remember(profile, search, draft, unfiltered) {
        if (search && draft.isNotBlank() && draft.length <= 600)
            SearchLimits.draft(profile, draft, unfiltered) else null
    }
    val allowed = !busy && mismatch == null && (!exhausted || local) && draft.isNotBlank() && draft.length <= limit
    val send: () -> Unit = {
        val message = draft.trim()
        if (allowed && message.isNotEmpty()) {
            // A rejected attempt (e.g. missing Key) keeps the draft and its scope.
            val accepted = if (unfiltered) onSendUnfiltered(message) else onSend(message, search)
            if (accepted) {
                draft = ""
                ignoreOnce = false
                focus.clearFocus()
            }
        }
    }
    val chooseMode: (Boolean) -> Unit = { next ->
        if (search != next) {
            search = next
            ignoreOnce = false
        }
    }
    val usage = when {
        local -> "本地解释 · 不扣次"
        demo && !search -> "本地示例回复"
        demo -> if (scope.isNotEmpty() && !unfiltered) "按筛选搜演示选集" else "搜整个演示选集"
        exhausted -> "今日次数已用完"
        search -> "用 1 次 · 检索另计费"
        PartnerAI.refersToCard(draft) -> "带当前卡片 · 1 次"
        else -> "用 1 次 · 不联网检索"
    }

    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize().semantics { paneTitle = "伙伴对话" }, color = colors.background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // Base this on the actual space after IME insets, including split screen.
            val compact = maxHeight < 320.dp
            val tight = maxHeight < 480.dp
            Column(Modifier.fillMaxSize()) {
                if (!compact) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = if (tight) 0.dp else 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回孤岛")
                        }
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                                .clickable(enabled = !busy, role = Role.Button, onClickLabel = "切换到$other", onClick = onSwitch)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PartnerPicture(gull, Modifier.size(46.dp))
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Icon(
                                        Icons.Rounded.SwapHoriz, "切换伙伴",
                                        Modifier.padding(start = 6.dp).size(18.dp), tint = colors.primary
                                    )
                                }
                                Text(
                                    when {
                                        demo -> "本地演示 · 不消耗额度"
                                        exhausted -> "$service · 今日次数已用完"
                                        else -> "$service · 今日剩 $remaining 次"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                        TextButton(onClick = { onKnowledge(draft.trim()) }, enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 4.dp)) { Text("问收藏") }
                        IconButton(onClick = { clearing = true }, enabled = messages.isNotEmpty() && !busy) {
                            Icon(Icons.Rounded.DeleteOutline, "清空当前档案对话")
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (messages.isEmpty() && !busy) {
                        WelcomePanel(gull, search, demo, tight, onFind = { chooseMode(true) })
                    } else {
                        RecentMessages(messages, gull, search, busy) { toRemember = it }
                    }
                }

                Surface(color = colors.surface, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                    // Keep the input reachable even in a very short landscape window.
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = true)
                            .padding(horizontal = if (compact) 8.dp else 16.dp, vertical = if (tight) 3.dp else 12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (compact) IconButton(onClick = onClose) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回孤岛")
                            }
                            ChatModes(search, !busy, chooseMode)
                            Text(
                                when {
                                    compact && !demo && !exhausted -> "余 $remaining 次 · $usage"
                                    else -> usage
                                },
                                Modifier.weight(1f).padding(start = 8.dp),
                                textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                        if (search) {
                            SearchScope(scope, unfiltered, busy, conflict, requested, mismatch, onToggle = { ignoreOnce = !ignoreOnce }) {
                                focus.clearFocus()
                                ignoreOnce = false
                                onRelax()
                            }
                        }
                        if (draft.isEmpty() && !busy && (!exhausted || !search) && !tight && (!search || conflict.isNullOrBlank())) {
                            ChatSuggestions(search, demo, exhausted) { draft = it }
                        } else if (!compact) {
                            Spacer(Modifier.height(6.dp))
                        }
                        OutlinedTextField(
                            value = draft, onValueChange = { draft = it },
                            modifier = Modifier.fillMaxWidth().semantics {
                                contentDescription = if (search) "输入想找的作品" else "输入聊天内容"
                            },
                            placeholder = { Text(if (search) "想找什么作品？" else "和$name 闲聊…") },
                            shape = RoundedCornerShape(22.dp), maxLines = if (tight) 1 else 4,
                            isError = draft.length > limit,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                            trailingIcon = {
                                if (busy) {
                                    FilledIconButton(onClick = onCancel) { Icon(Icons.Rounded.Stop, "停止本次请求") }
                                } else {
                                    FilledIconButton(onClick = send, enabled = allowed) {
                                        when {
                                            unfiltered -> Icon(Icons.Rounded.Search, "仅本次忽略筛选并找作品")
                                            search -> Icon(Icons.Rounded.Search, "发送并找作品")
                                            else -> Icon(Icons.AutoMirrored.Rounded.Send, "发送消息")
                                        }
                                    }
                                }
                            }
                        )
                        if (draft.length > limit) {
                            Text("超出 ${draft.length - limit} 字，请精简后再发送。", color = colors.error,
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }
    }
    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("清空本档案的对话？") },
            text = { Text("两位伙伴共享本档案的对话。清空后无法恢复，已记住的偏好会保留。") },
            confirmButton = { TextButton(onClick = { clearing = false; onClear() }) { Text("清空对话") } },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text("取消") } }
        )
    }
    toRemember?.let { sentence ->
        AlertDialog(
            onDismissRequest = { toRemember = null },
            title = { Text("记为本档案的长期偏好？") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(sentence)
                Spacer(Modifier.height(12.dp))
                Text("找作品时会附上本档最近 4 条记忆的摘要。闲聊时，用「按我的偏好」开头才附上记忆。请勿保存隐私信息。",
                    style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { TextButton(onClick = { toRemember = null; onRemember(sentence) }) { Text("确认记住") } },
            dismissButton = { TextButton(onClick = { toRemember = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun ChatModes(search: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.selectableGroup().background(colors.background, CircleShape)) {
        listOf("闲聊", "找作品").forEachIndexed { index, label ->
            val selected = search == (index == 1)
            Box(
                Modifier.clip(CircleShape)
                    .selectable(selected, enabled = enabled, role = Role.Tab) { onChange(index == 1) }
                    .heightIn(min = 48.dp).padding(3.dp)
                    .background(if (selected) colors.primary else colors.background, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label, style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun SearchScope(
    scope: String, ignoreOnce: Boolean, busy: Boolean, conflict: String?,
    requested: String?, mismatch: String?,
    onToggle: () -> Unit, onRelax: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    if (scope.isEmpty()) {
        Text(
            if (mismatch != null) "$mismatch，请调整要求后再发送"
            else if (requested == null) "范围 · 全部来源、形式和主题" else "本次只找 $requested · 返回时恢复原列表",
            Modifier.padding(vertical = 6.dp), color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(
                    when {
                        mismatch != null -> mismatch
                        ignoreOnce && requested != null -> "本次只找 $requested"
                        ignoreOnce -> "仅这次忽略 · $scope"
                        requested != null && !scope.contains(requested) -> "本次只找 $requested · $scope"
                        else -> "当前筛选 · $scope"
                    },
                    color = colors.primary, style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (ignoreOnce || mismatch != null) Text(
                    when {
                        mismatch == null -> "保留明确排除项，原筛选不变"
                        ignoreOnce -> "请调整要求或偏好，尚未发送"
                        else -> "先忽略筛选或修改要求，尚未发送"
                    },
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                )
            }
            TextButton(onClick = onToggle, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (ignoreOnce) "保留筛选" else "忽略一次")
            }
        }
    }
    if (!conflict.isNullOrBlank()) {
        Row(
            Modifier.fillMaxWidth().background(colors.secondaryContainer, RoundedCornerShape(14.dp))
                .padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            key(conflict) {
                Text(
                    conflict,
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }
                        .horizontalScroll(rememberScrollState()),
                    color = colors.onSecondaryContainer, style = MaterialTheme.typography.bodySmall, maxLines = 1
                )
            }
            // The VM owns the previous query. A new, unsent draft is never sent by this button.
            TextButton(
                onClick = onRelax, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).semantics { onClick(label = "对上次查找放宽筛选", action = null) }
            ) {
                Text("仅本次放宽")
            }
        }
    }
}

@Composable
private fun ChatSuggestions(search: Boolean, demo: Boolean, exhausted: Boolean, onPick: (String) -> Unit) {
    val prompts = when {
        exhausted -> listOf("为什么推荐这条？")
        demo && search -> listOf("手冲咖啡", "只找 GitHub", "只找 B 站摄影", "AI", "想看摄影，不看编程", "自然", "手作")
        search -> listOf("只找 B 站街拍实录，不要器材导购", "只找 GitHub 开源阅读器", "咖啡水温实测", "独立开发者的复盘")
        else -> listOf("为什么推荐这条？", "聊聊散步时拍什么", "帮我理理思路")
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        prompts.forEach { prompt ->
            SuggestionChip(
                onClick = { onPick(prompt) }, label = { Text(prompt) }, shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp)
            )
        }
    }
}

@Composable
private fun WelcomePanel(gull: Boolean, search: Boolean, demo: Boolean, tight: Boolean, onFind: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 26.dp, vertical = if (tight) 12.dp else 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (!tight) {
            Box(
                Modifier.size(126.dp).background(colors.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                PartnerPicture(gull, Modifier.size(110.dp))
            }
            Spacer(Modifier.height(18.dp))
        }
        Text(
            when {
                search && gull -> "出发吧，想看点什么？"
                search -> "今天想找什么作品？"
                gull -> "海风正好，聊点什么？"
                else -> "灯亮着，慢慢聊。"
            },
            style = if (tight) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
            color = colors.primary, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            when {
                search && demo -> "试试「手冲咖啡」或「AI」。我会从演示选集里找，把结果放在发现页。"
                search -> "说说想看和想避开的内容。找到后，我们回发现页看原作。"
                gull -> "我是远航海鸥。可以聊聊最近的新鲜事，也能帮你找点新灵感。"
                else -> "我是守塔猫。可以一起聊聊今天想看的内容，也可以问我为什么推荐眼前这张卡。"
            },
            color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
            style = if (tight) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
        )
        if (!search && !tight) {
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onFind, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Search, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("去找作品")
            }
        }
    }
}

@Composable
private fun RecentMessages(
    messages: List<Line>, gull: Boolean, search: Boolean, busy: Boolean, onRemember: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val height by remember(list) { derivedStateOf { list.layoutInfo.viewportSize.height } }
    LaunchedEffect(messages.size, messages.lastOrNull(), busy, height) {
        val last = if (busy) messages.size else messages.lastIndex
        if (last >= 0 && height > 0) list.scrollToItem(last)
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(messages) { line ->
            ConversationBubble(line, !busy) { onRemember(line.text) }
        }
        if (busy) item {
            Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PartnerPicture(gull, Modifier.size(34.dp))
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    if (search) "正在找作品…" else "正在想…",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun ConversationBubble(line: Line, canRemember: Boolean, onRemember: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (line.mine) Arrangement.End else Arrangement.Start
    ) {
        if (!line.mine) {
            PartnerPicture(line.gull, Modifier.size(34.dp), describe = true)
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.fillMaxWidth(.88f), horizontalAlignment = if (line.mine) Alignment.End else Alignment.Start) {
            Surface(
                color = if (line.mine) colors.secondaryContainer else colors.surface,
                shape = RoundedCornerShape(
                    topStart = if (line.mine) 20.dp else 5.dp,
                    topEnd = if (line.mine) 5.dp else 20.dp,
                    bottomStart = 20.dp, bottomEnd = 20.dp
                )
            ) {
                Text(
                    line.text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyLarge, color = colors.onSurface
                )
            }
            if (line.mine) {
                TextButton(onClick = onRemember, enabled = canRemember) {
                    Text("记为长期偏好", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun PartnerPicture(gull: Boolean, modifier: Modifier, describe: Boolean = false) {
    Image(
        painterResource(if (gull) R.drawable.pet_gull else R.drawable.pet_cat),
        contentDescription = if (!describe) null else if (gull) "远航海鸥" else "守塔猫",
        modifier = modifier.clip(CircleShape)
    )
}
