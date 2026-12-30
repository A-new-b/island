package app.island.plus

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first

@Composable
internal fun LibraryScreen(vm: IslandViewModel, open: (Work, Anchor) -> Unit, alternatives: (Work, Anchor) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tab = vm.libraryTab
    val pages = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().selectableGroup()
            .background(colors.surfaceVariant.copy(alpha = .62f), RoundedCornerShape(16.dp)).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            listOf("收藏夹", "历史", "AI 收藏夹").forEachIndexed { i, label ->
                val active = tab == i
                Box(Modifier.weight(if (i == 2) 1.32f else 1f).clip(RoundedCornerShape(12.dp))
                    .background(if (active) colors.surface else Color.Transparent)
                    .selectable(active, role = Role.Tab) { vm.libraryTab = i }
                    .heightIn(min = 44.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                    Text(label, fontSize = 14.sp, textAlign = TextAlign.Center,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            pages.SaveableStateProvider(vm.state.slot + "-" + tab) {
                when (tab) {
                    1 -> HistoryPage(vm) { open(it, vm.state.profile.saved) }
                    2 -> KnowledgePage(vm) { open(it, vm.state.profile.saved) }
                    else -> BookmarkPage(vm, open, alternatives)
                }
            }
        }
    }
}

private fun Work.matchesLibrary(term: String): Boolean = term.isEmpty() ||
    title.contains(term, true) || source.contains(term, true) || kind.contains(term, true) ||
    topic.contains(term, true) || style.contains(term, true) || reason.contains(term, true) || url.contains(term, true)

@Composable
private fun LibrarySearch(query: String, label: String, change: (String?) -> Unit) {
    OutlinedTextField(query, { change(it.take(120)) }, Modifier.fillMaxWidth().padding(vertical = 6.dp),
        label = { Text(label) }, placeholder = { Text("标题、作者或来源") },
        shape = RoundedCornerShape(16.dp), singleLine = true,
        trailingIcon = { IconButton(onClick = { change(null) }) { Icon(Icons.Outlined.Close, "关闭搜索") } })
}

@Composable
private fun BookmarkPage(vm: IslandViewModel, open: (Work, Anchor) -> Unit, alternatives: (Work, Anchor) -> Unit) {
    val s = vm.state
    val folders = s.library.folders
    val profile = s.profile
    val colors = MaterialTheme.colorScheme
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    val current = folder?.takeIf { it in folders }
    val query = profile.savedSearch
    val list = remember(s.bookmarks, folders, current, query) {
        val ids = current?.let(folders::get)
        val term = query.orEmpty().trim()
        s.bookmarks.filter { (ids == null || it.id in ids) && it.matchesLibrary(term) }
    }
    val keys = remember(list) { listOf("@head") + list.map { it.id } }
    val latestKeys by rememberUpdatedState(keys)
    val wide = LocalWideCards.current
    val scroll = key(vm.scrollToken) { rememberCardScroll(profile.saved, keys, wide) }
    fun position(): Anchor {
        val i = scroll.firstVisibleItemIndex.coerceIn(latestKeys.indices)
        return Anchor(latestKeys[i], i, scroll.firstVisibleItemScrollOffset, wide = wide)
    }
    fun select(name: String?) {
        folder = name
        vm.anchor(s.slot, 1, Anchor())
        scroll.requestScrollToItem(0)
    }
    fun search(term: String?) {
        vm.update(vm.state.profile.withSearch(true, term))
        scroll.requestScrollToItem(0)
    }
    LaunchedEffect(scroll) {
        val target = keys.indexOf(profile.saved.opened)
        if (target > 0) {
            val visible = snapshotFlow { scroll.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
            if (visible.none { it.key == profile.saved.opened }) scroll.scrollToItem(target)
        }
        var moving = false
        snapshotFlow { scroll.isScrollInProgress }.collect {
            if (it) moving = true
            else if (moving) {
                moving = false
                vm.anchor(s.slot, 1, position())
            }
        }
    }
    LaunchedEffect(scroll, list) {
        snapshotFlow {
            val layout = scroll.layoutInfo
            val primary = layout.visibleItemsInfo.filter { it.index in 1..list.size }.maxByOrNull {
                minOf(it.offset + it.size, layout.viewportEndOffset) - maxOf(it.offset, layout.viewportStartOffset)
            }
            primary?.let { list.getOrNull(it.index - 1) }
        }.collect { vm.visibleCard = it }
    }
    DisposableEffect(Unit) { onDispose { vm.visibleCard = null } }
    var selected by remember { mutableStateOf<Work?>(null) }
    var details by remember { mutableStateOf<Work?>(null) }
    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 82.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "@head") {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("我的收藏", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("两个档案共用 · " + s.bookmarks.size + " 条",
                            color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                    TextButton(onClick = { vm.importInterests() }) { Text("导入兴趣") }
                    IconButton(onClick = { search(if (query == null) "" else null) }) {
                        Icon(Icons.Outlined.Search, "搜索收藏")
                    }
                }
                FolderBar(vm, current, ::select)
                if (query != null) LibrarySearch(query, "只搜收藏", ::search)
                if (s.bookmarks.isNotEmpty()) Text(
                    if (current != null || !query.isNullOrBlank()) "找到 " + list.size + " 条 · 长按书签可放入多个收藏夹"
                    else "长按书签，可把同一作品放入多个收藏夹",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        items(list, key = { it.id }) { w ->
            WorkCard(w, true, s.gull, { open(w, position()) }, { details = w },
                { vm.toggleSavedWork(w) }, { selected = w },
                { vm.beginRelated(Related.seed(w), fromImports = false) },
                folders = { vm.pickFolder(w) })
        }
        if (list.isEmpty()) item(key = "@end") {
            LibraryEmpty(when {
                !query.isNullOrBlank() -> "没有匹配的收藏，换个关键词试试"
                current != null -> "这里还没有作品。在「全部收藏」里长按书签，选择这个收藏夹。"
                else -> "在发现页点书签收藏作品，长按书签选择收藏夹。"
            })
        }
    }
    if (!s.quiet && !wide) CompanionButton(s.gull, vm.busy, scroll) { vm.beginChat() }
    selected?.let { w ->
        AlertDialog(onDismissRequest = { selected = null }, containerColor = colors.surface,
            title = { Text(w.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = { selected = null; vm.pickFolder(w) }) { Text("选择收藏夹") }
                    TextButton(onClick = { selected = null; alternatives(w, position()) }) {
                        Text("换种方式打开 · 预览、复制或分享")
                    }
                }
            }, confirmButton = { TextButton(onClick = { selected = null }) { Text("取消") } })
    }
    details?.let { w ->
        AlertDialog(onDismissRequest = { details = null }, containerColor = colors.surface, title = { Text("作品信息") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(w.title, fontWeight = FontWeight.Bold)
                    Text(w.source + " · " + w.kind, color = colors.primary)
                    if (w.reason.isNotBlank()) Text(w.reason)
                    val labels = folders.filterValues { w.id in it }.keys
                    if (labels.isNotEmpty()) Text("已放入 " + labels.joinToString("、"))
                    Text(w.url, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }, confirmButton = { TextButton(onClick = { details = null; open(w, position()) }) { Text("打开原作") } },
            dismissButton = { TextButton(onClick = { details = null; alternatives(w, position()) }) { Text("其他方式") } })
    }
}

private fun IslandViewModel.toggleSavedWork(work: Work) {
    val saved = state.bookmarks.any { it.id == work.id }
    change(state.toggleBookmark(work))
    notifyUser(if (saved) "已取消收藏" else "已收藏到两个档案共用的收藏夹")
}

@Composable
private fun LibraryEmpty(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp),
        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun FolderBar(vm: IslandViewModel, current: String?, select: (String?) -> Unit) {
    val s = vm.state
    val folders = s.library.folders
    val names = folders.keys.toList()
    val row = rememberLazyListState()
    var menu by remember { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(current) {
        val target = if (current == null) 0 else names.indexOf(current) + 1
        val layout = snapshotFlow { row.layoutInfo }.first { it.totalItemsCount > target }
        if (layout.visibleItemsInfo.none { it.index == target && it.offset >= layout.viewportStartOffset &&
                it.offset + it.size <= layout.viewportEndOffset }) row.scrollToItem(target)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), state = row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(selected = current == null, onClick = { select(null) }, label = { Text("全部收藏") })
            }
            items(names, key = { it }) { name ->
                FilterChip(selected = name == current, onClick = { select(name) },
                    leadingIcon = { Icon(Icons.Outlined.Folder, null, Modifier.size(17.dp)) },
                    label = {
                        Text(name + " · " + folders[name].orEmpty().size, Modifier.widthIn(max = 146.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    })
            }
        }
        IconButton(onClick = { creating = true }) { Icon(Icons.Outlined.CreateNewFolder, "新建收藏夹") }
        if (current != null) Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "管理收藏夹") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("重命名") },
                    onClick = { menu = false; renaming = true })
                DropdownMenuItem(text = { Text("删除收藏夹", color = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; deleting = true })
            }
        }
    }
    if (creating || renaming && current != null) {
        val from = if (creating) null else current
        fun close() { creating = false; renaming = false }
        FolderNameDialog(names, from, ::close) { name ->
            val latest = vm.state
            vm.change(if (from == null) latest.createFolder(name) else latest.renameFolder(from, name))
            if (name in vm.state.library.folders) select(name)
            close()
        }
    }
    if (deleting && current != null) {
        AlertDialog(onDismissRequest = { deleting = false }, title = { Text("删除收藏夹？") },
            text = { Text("将删除「$current」。其中的作品仍在全部收藏和其他收藏夹中。") },
            confirmButton = { TextButton(onClick = {
                vm.change(vm.state.deleteFolder(current))
                select(null)
                deleting = false
            }) { Text("删除收藏夹", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } })
    }
}

@Composable
private fun HistoryPage(vm: IslandViewModel, open: (Work) -> Unit) {
    val s = vm.state
    val shelf = s.shelf
    val colors = MaterialTheme.colorScheme
    val profile = if (s.auto) "自动学习" else "自己掌舵"
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberLazyListState()
    val rows = remember(shelf.history, query) {
        val term = query.orEmpty().trim()
        if (term.isEmpty()) shelf.history else shelf.history.filter { it.work.matchesLibrary(term) }
    }
    val marked = remember(s.bookmarks) { s.bookmarks.mapTo(hashSetOf()) { it.id } }
    val time = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    fun search(term: String?) {
        query = term
        scroll.requestScrollToItem(0)
    }
    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "@head") {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("历史 · $profile", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    IconButton(onClick = { search(if (query == null) "" else null) }) {
                        Icon(Icons.Outlined.Search, "搜索历史")
                    }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Outlined.Tune, "历史设置") }
                }
                Text("切换档案会看到各自的历史，手动收藏夹由两个档案共用。",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { settings = true }, contentPadding = PaddingValues(horizontal = 2.dp)) {
                        Text(if (shelf.paused) "已暂停记录" else "保留 " + shelf.days + " 天")
                        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                    }
                    Text(" · " + rows.size + " 条", Modifier.weight(1f), fontSize = 13.sp, color = colors.onSurfaceVariant)
                    if (shelf.history.isNotEmpty()) TextButton(onClick = { clearing = true }) { Text("清空历史") }
                }
                Text("到期只清理时间线，收藏和推荐偏好不变。", style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
                query?.let { LibrarySearch(it, "搜索当前档案历史", ::search) }
            }
        }
        items(rows, key = { it.work.id }) { visit ->
            val w = visit.work
            val saved = w.id in marked
            Surface(Modifier.fillMaxWidth(), color = colors.surface, shape = RoundedCornerShape(18.dp),
                border = BorderStroke(.7.dp, colors.outlineVariant)) {
                Column(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "重新打开原作") { open(w) }
                        .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(w.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, "打开原作", Modifier.size(18.dp), tint = colors.primary)
                        }
                        Text(time.format(Instant.ofEpochMilli(visit.at)) + " · 打开 " + visit.count + " 次",
                            Modifier.padding(top = 6.dp), color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(w.source + " · " + w.kind, Modifier.weight(1f), color = colors.primary,
                            style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { vm.toggleSavedWork(w) }) {
                            Icon(if (saved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                                if (saved) "取消收藏" else "收藏这条",
                                tint = if (saved) colors.primary else colors.onSurfaceVariant)
                        }
                        IconButton(onClick = { vm.pickFolder(w) }) {
                            Icon(Icons.Outlined.Folder, "选择收藏夹", tint = colors.onSurfaceVariant)
                        }
                        IconButton(onClick = { vm.change(vm.state.removeVisit(w.id)) }) {
                            Icon(Icons.Outlined.DeleteOutline, "删除这条历史", tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (rows.isEmpty()) item {
            LibraryEmpty(when {
                !query.isNullOrBlank() -> "没有匹配的历史，换个关键词试试"
                shelf.paused -> "已暂停记录，可以在历史设置中恢复。"
                else -> "从岛内打开原作后，可以在这里找到它。"
            })
        }
    }
    if (settings) HistorySettings(vm) { settings = false }
    if (clearing) AlertDialog(onDismissRequest = { clearing = false }, title = { Text("清空本档历史？") },
        text = { Text("将清空「$profile」的全部 " + shelf.history.size +
            " 条历史，包括搜索未显示的记录。无法恢复，其他档案和收藏不受影响。") },
        confirmButton = {
            TextButton(onClick = { vm.change(vm.state.clearHistory()); clearing = false }) {
                Text("确认清空", color = colors.error)
            }
        }, dismissButton = { TextButton(onClick = { clearing = false }) { Text("取消") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistorySettings(vm: IslandViewModel, close: () -> Unit) {
    val shelf = vm.state.shelf
    var input by rememberSaveable { mutableStateOf(shelf.days.toString()) }
    var paused by rememberSaveable { mutableStateOf(shelf.paused) }
    var removalCount by rememberSaveable { mutableIntStateOf(0) }
    val days = input.toIntOrNull()?.takeIf { it in 1..3650 }
    fun save(confirm: Boolean) {
        val latest = vm.state
        val updated = latest.setHistoryDays(days ?: return)
        val removed = latest.shelf.history.size - updated.shelf.history.size
        if (!confirm && removed > 0) {
            removalCount = removed
            return
        }
        vm.change(updated.withShelf(updated.shelf.copy(paused = paused)))
        close()
    }
    if (removalCount > 0) {
        AlertDialog(onDismissRequest = { removalCount = 0 },
            title = { Text("更改保留时间？") },
            text = { Text("保存后会立即从时间线移除 $removalCount 条过期记录，无法恢复。") },
            confirmButton = { TextButton(onClick = { save(true) }) { Text("确认更改") } },
            dismissButton = { TextButton(onClick = { removalCount = 0 }) { Text("返回设置") } })
        return
    }
    AlertDialog(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("历史设置") }, text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("暂停记录", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Switch(checked = paused, onCheckedChange = { paused = it })
                }
                Text("暂停后不再添加新记录，已有记录仍按期清理。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text("保留时间", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 30, 90, 180).forEach { option ->
                        FilterChip(selected = option == days, onClick = { input = option.toString() },
                            label = { Text("$option 天") })
                    }
                }
                OutlinedTextField(input, { input = it.trim() }, Modifier.fillMaxWidth(),
                    label = { Text("自定义天数") }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = days == null, supportingText = { Text("请输入 1 到 3650 之间的整数") })
                Text("只清理当前档案的历史时间线，不会删除手动收藏、AI 收藏或学习记录。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { Button(onClick = { save(false) }, enabled = days != null && !vm.configuring) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
