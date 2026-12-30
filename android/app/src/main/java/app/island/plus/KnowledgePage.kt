package app.island.plus

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class KnowledgePrompt { ON, NOW, REMOVE, RESTORE }

@Composable
internal fun KnowledgePage(vm: IslandViewModel, open: (Work) -> Unit) {
    val state = vm.state
    val shelf = state.shelf
    val k = vm.knowledge
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    val pending = remember(shelf, state.bookmarks, state.real) { KnowledgePolicy.pending(state) }
    val groups = remember(shelf.entries) {
        shelf.entries.flatMap { it.topics }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
    }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    val topic = selection?.takeIf { name -> groups.any { it.first == name } }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    val chosenTag = tag?.takeIf { name -> shelf.entries.any { name in it.tags } }
    val visible = remember(shelf.entries, topic, chosenTag) {
        shelf.entries.filter { (topic == null || topic in it.topics) && (chosenTag == null || chosenTag in it.tags) }
    }
    var dialog by remember { mutableStateOf<KnowledgePrompt?>(null) }
    var batch by remember { mutableStateOf(emptyList<Work>()) }
    var removals by remember { mutableStateOf(emptySet<String>()) }
    val enabled = state.real && shelf.autoProvider == state.aiIdentity
    val identity = state.provider.label + " · " + vm.modelFor(state.provider)
    val ready = !k.busy && !vm.configuring && !vm.busy
    fun begin() {
        batch = pending.take(10)
        when {
            !state.real -> k.organize(batch)
            !vm.hasKey -> vm.access = true
            else -> dialog = KnowledgePrompt.NOW
        }
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("intro") {
            Surface(shape = RoundedCornerShape(20.dp), color = colors.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("${state.profileTitle} · ${shelf.entries.size} 条资料", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("从本档历史和共用收藏里发现主题。历史到期，已整理的资料仍会保留。", style = small)
                    if (state.real) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("每满 5 条自动整理", fontWeight = FontWeight.SemiBold)
                                Text("$identity · 每批 1 次", style = small)
                            }
                            Switch(enabled, onCheckedChange = { checked ->
                                if (!checked) k.toggleAuto(false)
                                else if (!vm.hasKey) vm.access = true
                                else dialog = KnowledgePrompt.ON
                            }, enabled = ready || enabled)
                        }
                        if (enabled && shelf.attempted.isNotEmpty() && !k.busy)
                            Text("上一批未完成，已暂停自动整理。请手动重试。", style = small)
                    } else Text("本地练习用示例标签。开启真实模型后，可在真实档案自动归类。", style = small)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (k.busy) OutlinedButton(onClick = k::stop) { Text("停止") }
                        else Button(onClick = ::begin, enabled = ready && pending.isNotEmpty()) {
                            Text(if (pending.isEmpty()) "暂无待整理" else "整理 ${minOf(10, pending.size)} 条")
                        }
                        Spacer(Modifier.width(10.dp))
                        if (pending.size > 10) Text("共 ${pending.size} 条待整理", style = small)
                        else if (!state.real || !vm.hasKey) TextButton(onClick = { vm.access = true }) { Text("AI 设置") }
                    }
                }
            }
        }
        item("question") {
            Column {
                OutlinedTextField(k.query, k::draft,
                    Modifier.fillMaxWidth(), minLines = 1, maxLines = 4, enabled = !k.busy,
                    label = { Text("问问这份收藏") }, placeholder = { Text("之前看过的雨夜街拍，哪条讲了用光？") },
                    shape = RoundedCornerShape(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (state.real) "发送问题和最多 8 条候选资料 · 1 次" else "仅在本机查找示例资料",
                        style = small, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = { k.ask(k.query) }, enabled = ready && k.query.isNotBlank() &&
                        shelf.entries.isNotEmpty()) { Text(if (state.real) "问 AI" else "试着查找") }
                }
                if (k.status.isNotBlank()) Text(k.status, color = colors.primary, style = MaterialTheme.typography.bodyMedium)
                k.response?.let { answer ->
                    Surface(shape = RoundedCornerShape(16.dp), color = colors.secondaryContainer) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            SelectionContainer { Text(answer.text) }
                            answer.sources.forEachIndexed { i, w ->
                                TextButton(onClick = { open(w) }, contentPadding = PaddingValues(0.dp)) {
                                    Text("依据 ${i+1} · ${w.title}", Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
        if (groups.isNotEmpty()) item("groups") {
            Column {
                Text("主题文件夹 · ${groups.size}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(topic == null && chosenTag == null, { selection = null; tag = null }, { Text("全部") })
                    groups.forEach { (name, count) ->
                        FilterChip(topic == name, { selection = if (topic == name) null else name; tag = null },
                            { Text("$name · $count") })
                    }
                }
                if (chosenTag != null) InputChip(true, { tag = null }, { Text("标签 · $chosenTag  ×") })
            }
        }
        items(visible, key = { "entry:" + it.work.id }) { entry ->
            val w = entry.work
            Surface(shape = RoundedCornerShape(18.dp), color = colors.surface) {
                Column(Modifier.fillMaxWidth().padding(15.dp)) {
                    Text(w.source + "  /  " + entry.topics.joinToString(" · "), style = small, color = colors.primary)
                    Column(Modifier.fillMaxWidth().clickable { open(w) }.padding(vertical = 7.dp)) {
                        Text(w.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        if (entry.summary.isNotBlank()) Text(entry.summary, color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (name in entry.tags) AssistChip(onClick = { selection = null; tag = name }, label = { Text(name) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { open(w) }) { Text("回看原作") }
                        TextButton(onClick = { vm.pickFolder(w) }) { Text("手动收藏") }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { removals = setOf(w.id); dialog = KnowledgePrompt.REMOVE }, enabled = ready) {
                            Icon(Icons.Outlined.DeleteOutline, "从 AI 收藏夹移除")
                        }
                    }
                }
            }
        }
        item("actions") {
            Column {
                if (shelf.entries.isEmpty()) {
                    Text("先在发现页打开或收藏一条作品，再回来点「整理」。", color = colors.onSurfaceVariant)
                } else TextButton(enabled = ready, onClick = {
                    removals = shelf.entries.mapTo(hashSetOf()) { it.work.id }
                    dialog = KnowledgePrompt.REMOVE
                }) { Text("清空本档 AI 收藏夹", color = colors.error) }
                if (shelf.excluded.isNotEmpty()) TextButton(enabled = ready, onClick = { dialog = KnowledgePrompt.RESTORE }) {
                    Text("允许已移出的作品重新归档")
                }
            }
        }
    }

    dialog?.let { prompt ->
        val title = when (prompt) {
            KnowledgePrompt.ON -> "为「${state.profileTitle}」开启自动整理？"
            KnowledgePrompt.NOW -> "用 AI 整理这 ${batch.size} 条？"
            KnowledgePrompt.REMOVE -> "移出 ${removals.size} 条资料？"
            KnowledgePrompt.RESTORE -> "允许重新整理？"
        }
        AlertDialog(onDismissRequest = { dialog = null }, title = { Text(title) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (prompt) {
                    KnowledgePrompt.REMOVE -> Text("只移除 AI 里的资料。历史与手动收藏仍保留。这些作品不会自动重新加入。")
                    KnowledgePrompt.RESTORE -> Text("仍在历史或手动收藏中的作品会重新进入待整理列表。已开启自动整理时，满 5 条会发起请求。")
                    else -> {
                        Text("由 $identity 处理。发送本档打开的作品和共用收藏的标题、来源、必要简介及已有主题，不发送原链接、账号或字幕全文。")
                        Text(if (prompt == KnowledgePrompt.ON) "含现有记录。应用在前台时，每满 5 条整理一批，每批使用 1 次。可随时关闭。"
                            else "本次只发一批，使用 1 次。")
                        Text("与推荐共用每日上限，今天已用 ${vm.used} / ${state.limit} 次。服务商可能另行计费。")
                        if (prompt == KnowledgePrompt.NOW) batch.forEach { Text("· ${it.title}", style = small) }
                    }
                }
            }
        }, confirmButton = {
            TextButton(onClick = {
                dialog = null
                when (prompt) {
                    KnowledgePrompt.ON -> k.toggleAuto(true)
                    KnowledgePrompt.NOW -> k.organize(batch)
                    KnowledgePrompt.REMOVE -> k.forget(removals)
                    KnowledgePrompt.RESTORE -> k.restore()
                }
            }) { Text(if (prompt == KnowledgePrompt.REMOVE) "确认移出" else "确认") }
        }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("取消") } })
    }
}
