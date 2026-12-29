package app.island.plus

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun InterestScreen(ui: InterestUi, onAction: (InterestAction) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var managing by rememberSaveable(ui.previewing) { mutableStateOf(false) }
    val back = {
        focus.clearFocus()
        if (managing) managing = false
        else onAction(if (ui.busy) InterestAction.Cancel else InterestAction.Back)
    }
    BackHandler(onBack = back)
    Surface(Modifier.fillMaxSize().semantics { paneTitle = "导入兴趣" }, color = colors.background) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 680.dp).fillMaxWidth().heightIn(min = 58.dp)
                .padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, if (ui.busy) "取消读取" else "返回")
                }
                val title = if (managing) "管理旧批次" else if (ui.previewing) "预览兴趣" else "导入兴趣"
                Text(title, Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (ui.busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    TextButton(onClick = back) { Text("取消") }
                } else if (ui.previewing && !managing) {
                    Hint("共 ${ui.preview.size} 条")
                }
            }
            Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                if (!ui.previewing) {
                    Row(Modifier.fillMaxWidth().selectableGroup().background(colors.surface, RoundedCornerShape(24.dp))
                        .padding(4.dp)) {
                        listOf("粘贴文本", "GitHub", "已导入").forEachIndexed { index, label ->
                            val selected = ui.tab == index
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(21.dp))
                                .background(if (selected) colors.secondaryContainer else colors.surface)
                                .selectable(selected, enabled = !ui.busy, role = Role.Tab) {
                                    if (!selected) {
                                        focus.clearFocus()
                                        onAction(InterestAction.Tab(index))
                                    }
                                }.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                                Text(label, color = if (selected) colors.primary else colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (ui.notice.isNotBlank() && !managing) {
                    Text(ui.notice, Modifier.fillMaxWidth().padding(top = 8.dp)
                        .heightIn(max = 92.dp).verticalScroll(rememberScrollState())
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .background(colors.secondaryContainer, RoundedCornerShape(14.dp)).padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSecondaryContainer)
                }
                key(ui.tab, ui.previewing, managing) {
                    when {
                        managing -> ImportedBatches(ui) { action ->
                            if (action is InterestAction.Undo) {
                                onAction(action)
                                managing = false
                            }
                        }
                        ui.previewing -> InterestPreview(ui, onAction) { managing = true }
                        ui.tab == 2 -> ImportedBatches(ui, onAction)
                        else -> ImportEntry(ui, onAction)
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun InterestCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), content = content)
    }
}

@Composable
private fun ImportEntry(ui: InterestUi, onAction: (InterestAction) -> Unit) {
    val stars = ui.tab == 1
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val input = if (stars) ui.username else ui.text
    var warning by remember(input) { mutableStateOf("") }
    fun change(value: String) {
        warning = when {
            stars && value.length > 80 -> "只需输入用户名，不要填写密码或令牌。"
            !stars && value.length > 32768 -> "内容太长，请分几次粘贴。"
            else -> ""
        }
        if (warning.isEmpty()) onAction(if (stars) InterestAction.Username(value) else InterestAction.Text(value))
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        InterestCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(if (stars) Icons.Rounded.Star else Icons.Rounded.ContentPaste,
                    null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(if (stars) "GitHub 公开 Star" else "作品、作者或题材", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (!stars) TextButton(enabled = !ui.busy, onClick = {
                    // The clipboard is only accessed by this explicit gesture.
                    val clip = runCatching {
                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.primaryClip?.getItemAt(0)?.text?.take(32769)?.toString()
                    }.getOrNull().orEmpty().trim()
                    if (clip.isBlank()) warning = "剪贴板里没有可粘贴的文字。"
                    else change(if (input.isBlank()) clip else input.trimEnd() + "\n" + clip)
                }) { Text(if (input.isBlank()) "粘贴" else "追加粘贴") }
            }
            Hint(if (stars) "只向 GitHub 查询这个用户名的公开收藏，无需登录。"
                else "每行一个标题、链接或 BV 号，也可以写「作者名 | 题材」。")
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = input, enabled = !ui.busy, modifier = Modifier.fillMaxWidth(),
                onValueChange = ::change,
                label = { Text(if (stars) "GitHub 用户名" else "导入内容") },
                placeholder = { Text(if (stars) "不含 @ 或个人主页链接" else "例如，夜间街拍的构图练习") },
                singleLine = stars, minLines = if (stars) 1 else 4, maxLines = if (stars) 1 else 7,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(keyboardType = if (stars) KeyboardType.Ascii else KeyboardType.Text)
            )
            if (warning.isNotEmpty()) Hint(warning)
            Spacer(Modifier.height(16.dp))
            Button(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !ui.busy && input.isNotBlank(),
                onClick = { focus.clearFocus(); onAction(InterestAction.Preview) }) {
                Text(when {
                    ui.busy -> "正在读取…"
                    stars -> "读取公开 Star"
                    else -> "预览兴趣"
                })
            }
            Spacer(Modifier.height(4.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.island_mark), null, Modifier.size(42.dp))
            Spacer(Modifier.width(12.dp))
            Hint(if (stars) "在本机提取兴趣词，确认前可修改。导入不消耗 AI 次数。"
                else "也可在 B 站点「分享」选孤岛。确认前可改词，导入不消耗 AI 次数。")
        }
    }
}

@Composable
private fun InterestPreview(ui: InterestUi, onAction: (InterestAction) -> Unit, manage: () -> Unit) {
    val plan = remember(ui.batches, ui.preview, ui.excluded) { Imports.plan(ui) }
    val groups = remember(ui.preview) { TopicSelection.groups(ui.preview) }
    val count = plan.next.size
    var editing by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (ui.preview.isEmpty() && !ui.busy) item {
                TextButton(onClick = { onAction(InterestAction.Back) }, modifier = Modifier.fillMaxWidth()) {
                    Text("返回重新导入")
                }
            }
            if ((ui.preview.size > 1 || ui.excluded.isNotEmpty()) && groups.isNotEmpty()) {
                item(key = "@topics") { BatchSummary(ui, groups, onAction) }
            }
            itemsIndexed(ui.preview, key = { _, seed -> seed.id }) { index, seed ->
                val visible = TopicSelection.visible(seed, ui.excluded)
                SeedCard(visible, index, onAction, enabled = !ui.busy,
                    deselected = seed.tags.isNotEmpty() && visible.tags.isEmpty(), edit = { editing = seed.id })
            }
            if (ui.hasMore) item {
                OutlinedButton(onClick = { onAction(InterestAction.More) }, enabled = !ui.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("读取更多公开 Star") }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(10.dp))
        Hint(buildString {
            append("仅写入真实「自动学习」档。")
            if (plan.duplicates > 0) append("已导入 ${plan.duplicates} 条。")
            if (plan.missing > 0) append("跳过 ${plan.missing} 条没有选中词的内容。")
            if (plan.later.isNotEmpty()) append("余 ${plan.later.size} 条留在预览。")
            if (plan.room < 100) append("还可保存 ${plan.room} 条。")
            if (ui.paused) append("学习已暂停，恢复后仍需确认。")
        })
        Button(onClick = {
            if (plan.room == 0) manage()
            else onAction(if (ui.paused) InterestAction.Resume else InterestAction.Confirm)
        }, enabled = (count > 0 || ui.paused || plan.room == 0) && !ui.busy,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 48.dp)) {
            Text(when {
                plan.room == 0 -> "管理旧批次 · 保留当前预览"
                ui.paused -> "恢复真实自动学习"
                count == 0 && plan.duplicates > 0 -> "相同兴趣已导入"
                plan.later.isNotEmpty() -> "确认前 $count 条"
                count == 0 && ui.excluded.isNotEmpty() -> "请先选词或补充兴趣词"
                count == 0 -> "请先补充兴趣词"
                else -> "确认导入 $count 条"
            })
        }
    }
    editing?.let { id ->
        ui.preview.find { it.id == id }?.let { seed ->
            TagEditor(seed, { editing = null }, excluded = ui.excluded) { tags ->
                editing = null
                onAction(InterestAction.Tags(id, tags))
            }
        }
    }
}

@Composable
private fun SeedCard(
    seed: InterestSeed, index: Int, onAction: (InterestAction) -> Unit,
    enabled: Boolean = true, deselected: Boolean = false, edit: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val title = seed.title.ifBlank { "第 ${index + 1} 条分享" }
    InterestCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(seed.source.ifBlank { "手动输入" }, color = colors.primary,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (edit != null) IconButton(enabled = enabled, onClick = { onAction(InterestAction.Remove(seed.id)) }) {
                Icon(Icons.Rounded.Close, "移除 $title", tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        if (seed.summary.isNotBlank() && seed.summary != title) {
            Text(seed.summary, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().background(colors.background, RoundedCornerShape(14.dp))
            .padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(seed.tags.joinToString("、").ifBlank { if (deselected) "已取消，可在批量选词恢复" else "待补兴趣词" },
                Modifier.weight(1f).padding(vertical = 8.dp),
                color = if (seed.tags.isEmpty()) colors.onSurfaceVariant else colors.primary,
                style = MaterialTheme.typography.bodyMedium)
            if (edit != null) {
                TextButton(onClick = edit, enabled = enabled) {
                    Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (seed.tags.isEmpty()) "补充" else "编辑")
                }
            } else if (enabled) TextButton(onClick = { onAction(InterestAction.Similar(seed)) }) { Text("找相似") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagEditor(seed: InterestSeed, close: () -> Unit, required: Boolean = false,
                       excluded: Set<String> = emptySet(),
                       apply: (List<String>) -> Unit) {
    var text by remember(seed.id) { mutableStateOf(seed.tags.joinToString("、")) }
    val terms = text.take(512).split('、', '，', ',', ';', '；', '\n').map(String::trim)
        .filter(String::isNotEmpty).distinctBy { it.lowercase() }
    val safe = InterestRules.selected(seed.copy(tags = terms))
    val error = when {
        required && terms.isEmpty() -> "至少补充一个具体主题或用途。"
        text.length > 512 || terms.size > 6 -> "请精简内容，最多保留 6 个兴趣词。"
        terms.any { it.length > 24 } -> "每个兴趣词最多 24 字。"
        safe.size != terms.size -> "请使用简短的题材或用途，去掉账号、链接和特殊符号。"
        else -> null
    }
    AlertDialog(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (required) "只改这次的主题" else "编辑兴趣词") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (seed.title.isNotBlank()) Text(seed.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("用顿号分隔") }, placeholder = { Text("街头摄影、后期") },
                    minLines = 2, maxLines = 5, isError = error != null,
                    supportingText = { Text(error ?: if (terms.isEmpty()) "留空会跳过这一条。" else "每词最多 24 字　${terms.size} / 6") })
                val skipped = terms.filter { it.lowercase() in excluded }
                if (skipped.isNotEmpty()) Hint("「${skipped.joinToString("、")}」已在批量选词中取消，本次会跳过。")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (term in listOf("摄影", "编程", "AI", "生活", "手作", "阅读")) {
                        val on = term in terms
                        FilterChip(selected = on, enabled = on || terms.size < 6, onClick = {
                            text = (if (on) terms - term else terms + term).joinToString("、")
                        }, label = { Text(term) })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = error == null, onClick = { apply(safe) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

private val batchDate = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日  HH:mm")

@Composable
private fun ImportedBatches(ui: InterestUi, onAction: (InterestAction) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(ui.batches.firstOrNull()?.id) }
    var undo by remember { mutableStateOf<InterestBatch?>(null) }
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (ui.batches.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.island_mark), null, Modifier.size(76.dp))
                Text("还没有导入记录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Hint("导入后可以从一条作品找相似，也能整批撤销。")
                FilledTonalButton(onClick = { onAction(InterestAction.Tab(0)) }) { Text("去粘贴") }
            }
        } else item {
            Hint(if (ui.previewing) "容量已满。撤销一批已导入的记录后，继续确认预览中的内容。"
                else if (ui.live) "真实「自动学习」档 · 找相似前会确认搜索范围"
                else "真实「自动学习」档 · 当前只在演示选集里找相似")
        }
        ui.batches.forEach { batch ->
            val open = expanded == batch.id
            item(key = "batch:${batch.id}") {
                Row(Modifier.fillMaxWidth().background(colors.secondaryContainer, RoundedCornerShape(18.dp))
                    .padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button, onClickLabel = if (open) "收起这批" else "展开这批") {
                            expanded = if (open) null else batch.id
                        }.padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null,
                            Modifier.size(22.dp), tint = colors.primary)
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(batchDate.format(Instant.ofEpochMilli(batch.createdAt).atZone(ZoneId.systemDefault())),
                                color = colors.onSecondaryContainer, fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyMedium)
                            val sample = batch.items.asSequence().flatMap { it.tags }.distinct().take(3).joinToString("、")
                            Text("${batch.items.size} 条 · $sample", style = MaterialTheme.typography.bodySmall,
                                color = colors.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(onClick = { undo = batch }) { Text("整批撤销") }
                }
            }
            if (open) itemsIndexed(batch.items, key = { index, _ -> "saved:${batch.id}:$index" }) { index, seed ->
                SeedCard(seed, index, onAction, enabled = !ui.previewing)
            }
        }
    }
    undo?.let { batch ->
        AlertDialog(onDismissRequest = { undo = null }, containerColor = colors.surface,
            title = { Text("撤销这批导入？") },
            text = { Text("移除这 ${batch.items.size} 条导入记录。其他批次、已有偏好和收藏都会保留。") },
            confirmButton = {
                TextButton(onClick = { undo = null; onAction(InterestAction.Undo(batch.id)) }) {
                    Text("确认撤销", color = colors.error)
                }
            },
            dismissButton = { TextButton(onClick = { undo = null }) { Text("取消") } })
    }
}
