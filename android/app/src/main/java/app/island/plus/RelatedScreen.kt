package app.island.plus

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first

@Composable
internal fun RelatedScreen(vm: IslandViewModel, ui: RelatedUi, open: (Work, Anchor) -> Unit,
                           alternatives: (Work, Anchor) -> Unit) {
    val s = vm.state
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = vm::backFromRelated)
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 680.dp).fillMaxWidth().heightIn(min = 60.dp)
                .padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::backFromRelated) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, ui.backAction(vm.busy).description)
                }
                Text(if (ui.choosing) "找相似" else "相似作品", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (!ui.choosing && ui.seed != null) TextButton(onClick = { vm.adjustRelated(true) }) { Text("调整范围") }
            }
            Box(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                if (ui.choosing && ui.seed != null) {
                    RelatedScope(vm, ui, ui.seed)
                } else {
                    val keys = remember(ui.items) { listOf("@lead") + ui.items.map { it.id } }
                    val wide = LocalWideCards.current
                    val scroll = rememberCardScroll(ui.anchor, keys, wide)
                    fun position(): Anchor {
                        val i = scroll.firstVisibleItemIndex.coerceIn(keys.indices)
                        return Anchor(keys[i], i, scroll.firstVisibleItemScrollOffset, wide = wide)
                    }
                    LaunchedEffect(scroll) {
                        val target = keys.indexOf(ui.anchor.opened)
                        if (target > 0) {
                            val visible = snapshotFlow { scroll.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
                            if (visible.none { it.key == ui.anchor.opened }) scroll.scrollToItem(target)
                        }
                        var moved = false
                        snapshotFlow { scroll.isScrollInProgress }.collect { moving ->
                            if (moving) moved = true
                            else if (moved) {
                                moved = false
                                vm.relatedAnchor(position())
                            }
                        }
                    }
                    var why by remember { mutableStateOf<Work?>(null) }
                    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        item(key = "@lead") {
                            val source = if (s.real) "百炼检索" else "本地演示"
                            Text("${ui.label} · $source · ${ui.items.size} 条",
                                color = colors.primary, style = MaterialTheme.typography.bodyMedium)
                        }
                        items(ui.items, key = { it.id }) { w ->
                            val marked = s.bookmarks.any { it.id == w.id }
                            WorkCard(w, marked, s.gull, { open(w, position()) }, { why = w },
                                { vm.change(vm.state.toggleBookmark(w))
                                  vm.notifyUser(if (marked) "已取消收藏" else "已收藏") },
                                { alternatives(w, position()) }, folders = { vm.pickFolder(w) })
                        }
                        item { TextButton(onClick = vm::closeRelated, modifier = Modifier.fillMaxWidth()) {
                            Text(if (ui.fromImports) "回到导入记录" else "回到原列表")
                        } }
                    }
                    why?.let { w ->
                        AlertDialog(onDismissRequest = { why = null }, title = { Text("为什么相似") },
                            text = { Column(Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(w.title, fontWeight = FontWeight.Bold)
                                Text(w.reason)
                                Text(w.url, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            } }, confirmButton = { TextButton(onClick = { why = null; open(w, position()) }) { Text("打开原作") } },
                            dismissButton = { TextButton(onClick = { why = null }) { Text("关闭") } })
                    }
                }
            }
        }
    }
}

@Composable
private fun RelatedScope(vm: IslandViewModel, ui: RelatedUi, seed: InterestSeed) {
    val s = vm.state
    var source by rememberSaveable(seed.id) { mutableStateOf(ui.source) }
    val colors = MaterialTheme.colorScheme
    val cached = ui.hasResultsFor(source)
    val summary = remember(seed) { Related.query(seed) }
    val terms = remember(seed) { Related.focus(seed) }
    var editing by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    if (editing) TagEditor(seed.copy(tags = terms), { editing = false }, required = true) {
        editing = false
        vm.editRelated(it)
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(if (s.gull) R.drawable.pet_gull else R.drawable.pet_cat),
                null, Modifier.size(52.dp).clip(CircleShape))
            Spacer(Modifier.width(12.dp))
            Text(if (s.gull) "换个方向，找找同样有用的作品。" else "我会沿着这条线索，找同主题或同用途的作品。",
                style = MaterialTheme.typography.bodyLarge)
        }
        Surface(color = colors.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(seed.source, color = colors.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (seed.title.isNotBlank()) Text(seed.title, style = MaterialTheme.typography.titleMedium,
                    maxLines = 4, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(terms.joinToString(" · ").ifBlank { "请补充主题或用途" }, Modifier.weight(1f), color = colors.primary)
                    if (ui.items.isEmpty()) TextButton(enabled = !vm.busy, onClick = { editing = true }) {
                        Text(if (terms.isEmpty()) "补充" else "改主题")
                    }
                }
                if (s.real && summary.isNotBlank()) {
                    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (expanded) "收起发送内容" else "查看将发给百炼的内容")
                    }
                    if (expanded) Text(summary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text(if (ui.specific) "这次去哪里找？" else "跨平台查找同类作品", fontWeight = FontWeight.SemiBold)
        if (ui.specific) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(source == "全部", { source = "全部" }, label = { Text("跨平台") }, enabled = !vm.busy)
            FilterChip(source != "全部", { source = seed.source },
                label = { Text("只看${seed.source}") }, enabled = !vm.busy)
        }
        Text(when {
            cached -> "直接查看已有结果，不再消耗次数。"
            s.real -> "只用这一条的主题、标题和必要简介。不会附上原链接、聊天或其他收藏。今日还可用 ${(s.limit - vm.used).coerceAtLeast(0)} 次。"
            else -> "只查本地演示选集，不消耗 AI 次数。结果会单独打开，原列表保持不变。"
        }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (!cached && ui.message.isNotBlank()) Text(ui.message, color = colors.primary, style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { if (vm.busy) vm.cancel() else vm.startRelated(source) }, enabled = summary.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
            if (vm.busy) {
                CircularProgressIndicator(Modifier.size(19.dp), color = colors.onPrimary, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
            } else {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(when {
                vm.busy -> "正在查找 · 取消"
                summary.isEmpty() -> "补充主题后再查找"
                cached -> "查看原有结果"
                s.real -> "开始查找 · 用 1 次"
                else -> "在演示选集里找"
            })
        }
    }
}
