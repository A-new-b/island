package app.island.plus

import android.content.res.Configuration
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
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
    onCancel: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val compact = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val list = rememberLazyListState()
    val name = if (gull) "远航海鸥" else "守塔猫"
    val other = if (gull) "守塔猫" else "远航海鸥"
    var search by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var clearing by remember { mutableStateOf(false) }
    var toRemember by remember { mutableStateOf<String?>(null) }
    val limit = if (search) 600 else 1200
    val exhausted = !demo && remaining <= 0
    val local = !search && CardExplanation.recognizes(draft)
    val allowed = !busy && (!exhausted || local) && draft.isNotBlank() && draft.length <= limit
    val send: () -> Unit = {
        if (allowed && draft.isNotBlank()) {
            val message = draft.trim()
            if (onSend(message, search)) {
                draft = ""
                focus.clearFocus()
            }
        }
    }

    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize().semantics { paneTitle = "伙伴对话" }, color = colors.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = if (compact) 0.dp else 6.dp),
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
                                exhausted -> "百炼 · 今日次数已用完"
                                else -> "百炼计费 · 今日剩 $remaining 次"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = { clearing = true }, enabled = messages.isNotEmpty() && !busy) {
                    Icon(Icons.Rounded.DeleteOutline, "清空当前档案对话")
                }
            }
            HorizontalDivider(color = colors.outlineVariant)

            if (messages.isEmpty() && !busy) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 32.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    PartnerPicture(gull, Modifier.size(112.dp))
                    Spacer(Modifier.height(18.dp))
                    Text(
                        if (gull) "想去哪里看看？" else "今天，慢慢聊。",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when {
                            search -> "说说想看的内容，也可以告诉我想避开什么。找到后，我们回发现页一起看。"
                            gull -> "我是远航海鸥。给我一个感兴趣的话题，我们一起想想还能从哪个角度看。"
                            else -> "我是守塔猫。哪怕只有一点模糊的念头，也可以和我说说。"
                        },
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                // Keep the most recent turn visible when the keyboard changes the viewport.
                val height by remember(list) { derivedStateOf { list.layoutInfo.viewportSize.height } }
                LaunchedEffect(messages.size, messages.lastOrNull(), busy, height) {
                    val last = if (busy) messages.size else messages.lastIndex
                    if (last >= 0 && height > 0) list.scrollToItem(last)
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = list,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(messages) { line ->
                        ConversationBubble(line, !busy) { toRemember = line.text }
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
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            Surface(color = colors.surface, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 1.dp else 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.selectableGroup().background(colors.background, CircleShape).padding(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("闲聊", "找作品").forEachIndexed { i, label ->
                                val selected = search == (i == 1)
                                Box(
                                    Modifier.clip(CircleShape)
                                        .background(if (selected) colors.secondaryContainer else colors.background)
                                        .selectable(selected, enabled = !busy, role = Role.Tab) { search = i == 1 }
                                        .heightIn(min = if (compact) 32.dp else 44.dp).padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label, style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) colors.primary else colors.onSurfaceVariant,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                        Text(
                            when {
                                local -> "解释当前卡片 · 不扣次"
                                demo -> if (search) "仅查本地选集" else "使用示例回复"
                                exhausted -> "可在设置调整上限"
                                search -> "用 1 次 · 检索另计费"
                                else -> "用 1 次 · 不联网检索"
                            },
                            Modifier.weight(1f).padding(start = 10.dp),
                            textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                    if (draft.isEmpty() && !busy && (!exhausted || !search) && !compact) {
                        val prompts = when {
                            exhausted -> listOf("为什么推荐这条？")
                            demo && search -> listOf("摄影", "编程", "AI", "手冲咖啡", "生活", "手作", "自然")
                            search -> listOf("夜间街拍，不要导购", "手冲咖啡水温实测", "独立开发者的复盘")
                            else -> listOf("为什么推荐这条？", "帮我理清想看的方向", "换个角度聊聊摄影")
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            prompts.forEach { prompt ->
                                SuggestionChip(onClick = { draft = prompt }, label = { Text(prompt) }, shape = CircleShape)
                            }
                        }
                    } else if (!compact) {
                        Spacer(Modifier.height(8.dp))
                    }
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = if (search) "输入想找的作品" else "输入聊天内容"
                        },
                        placeholder = { Text(if (search) "这次想看什么？" else "和$name 说说…") },
                        shape = RoundedCornerShape(22.dp), maxLines = if (compact) 1 else 4,
                        isError = draft.length > limit,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        trailingIcon = {
                            if (busy) {
                                FilledIconButton(onClick = onCancel) { Icon(Icons.Rounded.Stop, "停止本次请求") }
                            } else {
                                FilledIconButton(onClick = send, enabled = allowed) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, if (search) "发送并找作品" else "发送消息")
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
            text = { Text(sentence, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { toRemember = null; onRemember(sentence) }) { Text("确认记住") } },
            dismissButton = { TextButton(onClick = { toRemember = null }) { Text("取消") } }
        )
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
