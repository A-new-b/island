package app.island.plus

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.roundToInt
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import java.time.LocalDate

private const val COVER_RATIO = 2.04f
private val platforms = listOf("全部", "B站", "小红书", "微信公众号", "YouTube", "GitHub", "博客")
private val formats = listOf("全部", "视频", "图文", "项目")

@Composable
internal fun rememberCardScroll(anchor: Anchor, keys: List<String>, wide: Boolean): LazyListState = key(wide) {
    // A saved LazyListState from the other layout can override a corrected initial index.
    val start = anchor.inLayout(keys, wide)
    rememberLazyListState(start.index, start.offset)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Discover(vm: IslandViewModel, talk: () -> Unit, open: (Work, Anchor) -> Unit, alternatives: (Work, Anchor) -> Unit) {
    val s = vm.state
    val p = s.profile
    val saved = s.tab == 1
    var filter by remember { mutableStateOf(false) }
    val term = if (saved) p.savedSearch else p.homeSearch
    val keyword = term.orEmpty()
    val searching = term != null
    fun search(next: String?) {
        vm.touched()
        vm.update(vm.state.profile.withSearch(saved, next))
    }
    var selected by remember { mutableStateOf<Work?>(null) }
    var why by remember { mutableStateOf<Work?>(null) }
    val list = remember(p.feed, p.hidden, p.source, p.topic, p.format, s.bookmarks, keyword) {
        val raw = if (saved) s.bookmarks else p.feed.filter { it.id !in p.hidden && p.accepts(it) }
        if (keyword.isBlank()) raw else raw.filter { (it.title + it.source + it.topic + it.reason).contains(keyword.trim(),true) }
    }
    val anchor = if (saved) p.saved else p.home
    val keys = remember(list) { listOf("@head") + list.map { it.id } }
    val wide = LocalWideCards.current
    val scroll = rememberCardScroll(anchor, keys, wide)
    val latestKeys by rememberUpdatedState(keys)
    // Freeze the most visible card when chat opens, even if the keyboard resizes the list.
    LaunchedEffect(scroll, list) {
        snapshotFlow {
            val info = scroll.layoutInfo
            val primary = info.visibleItemsInfo.filter { it.index in 1..list.size }.maxByOrNull {
                minOf(it.offset + it.size, info.viewportEndOffset) - maxOf(it.offset, info.viewportStartOffset)
            }
            primary?.let { list.getOrNull(it.index - 1) }
        }.collect { vm.visibleCard = it }
    }
    DisposableEffect(Unit) { onDispose { vm.visibleCard = null } }
    val readable = !saved && s.real && !vm.chat && !vm.access && vm.imports.ui == null &&
        vm.related == null && vm.tutorial == null && !vm.captions.visible
    LaunchedEffect(scroll, keys, readable) {
        if (!readable) return@LaunchedEffect
        snapshotFlow {
            val info = scroll.layoutInfo
            info.visibleItemsInfo.filter { item ->
                item.index in 1..list.size &&
                    minOf(item.offset + item.size, info.viewportEndOffset) - maxOf(item.offset, info.viewportStartOffset) >=
                    minOf(item.size, info.viewportSize.height) / 3
            }.mapNotNull { it.key as? String }.toSet()
        }.collect { vm.markShown(s.slot, it) }
    }
    fun position(): Anchor {
        val i = scroll.firstVisibleItemIndex.coerceIn(latestKeys.indices)
        return Anchor(latestKeys[i], i, scroll.firstVisibleItemScrollOffset, wide = wide)
    }
    // Changing the data set or returning to a restored position must not itself fetch anything.
    LaunchedEffect(scroll) {
        // Rotation or a larger font can move the tapped card outside the restored viewport.
        val target = keys.indexOf(anchor.opened)
        if (target > 0) {
            val visible = snapshotFlow { scroll.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
            if (visible.none { it.key == anchor.opened }) scroll.scrollToItem(target)
        }
        var moved = false
        snapshotFlow { Triple(scroll.isScrollInProgress, scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset) }
            .distinctUntilChanged().collect { (moving, _, _) ->
                if (moving) { moved = true;vm.touched() }
                if (!moving && moved) {
                    moved = false
                    vm.anchor(s.slot, s.tab, position())
                }
            }
    }
    val eligible = !vm.captions.visible && vm.tutorial == null && !saved && !searching && !vm.chat && !vm.access && vm.imports.ui == null && vm.related == null && !filter && !vm.busy &&
        Browse.mayExtend(p) && vm.pending == null && (!s.real || p.reserve.isNotEmpty() || s.automatic && !p.autoClaimed)
    val tail = list.lastOrNull()?.takeIf { eligible }?.let {
        FeedAdvance.Tail(s.slot, p.batch, it.id, p.source, p.format, p.topic, p.query)
    }
    LaunchedEffect(scroll, tail, keys, s.gull) {
        val policy = vm.feedAdvance
        fun sample(): FeedAdvance.Sample? {
            val t = tail ?: return null
            val info = scroll.layoutInfo
            if (info.totalItemsCount != list.size + 2) return null
            val last = info.visibleItemsInfo.lastOrNull { it.index in 1..list.size }?.index ?: 0
            return FeedAdvance.Sample(t, list.size, scroll.firstVisibleItemIndex,
                scroll.firstVisibleItemScrollOffset, last)
        }
        var active: DragInteraction.Start? = null
        var settling: Job? = null
        try {
            scroll.interactionSource.interactions.collect { event ->
                when (event) {
                    is DragInteraction.Start -> {
                        settling?.cancel()
                        active = event
                        vm.touched()
                        policy.begin(sample())
                    }
                    is DragInteraction.Cancel -> if (active === event.start) {
                        active = null
                        policy.cancel()
                    }
                    is DragInteraction.Stop -> if (active === event.start) {
                        active = null
                        // Include the fling only when it belongs to this specific touch.
                        settling = launch {
                            withFrameNanos { }
                            snapshotFlow { scroll.isScrollInProgress }.first { !it }
                            policy.finish(sample(), scroll.lastScrolledForward, scroll.lastScrolledBackward,
                                scroll.canScrollForward)?.let(vm::loadMore)
                        }
                    }
                    else -> Unit
                }
            }
        } finally {
            settling?.cancel()
            policy.cancel()
        }
    }
    val color = MaterialTheme.colorScheme
    val filtering = p.source != "全部" || p.topic != "全部" || p.format != "全部"
    val active = remember(p.query, p.source, p.format, p.topic) {
        val source = p.source.takeUnless { it == RequestedSource.read(p.query) }
        listOfNotNull(source, p.format, p.topic).filterNot { it == "全部" }.joinToString(" · ")
    }
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(isRefreshing = vm.busy && !vm.appending && !saved && !vm.chat,
            onRefresh = { if (!saved && !searching) vm.refresh() }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), state = scroll,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 82.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item(key = "@head") {
                    Column {
                        if (!saved) {
                            Hero(s) { vm.beginChat(search = true, draft = keyword) }
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(if (s.auto) "自动学习" else "自己掌舵", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                    color = color.primary, modifier = Modifier.clip(CircleShape)
                                        .background(color.secondaryContainer).clickable { vm.switch() }.padding(horizontal = 12.dp, vertical = 8.dp))
                                Spacer(Modifier.width(6.dp))
                                Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                    .clickable(onClickLabel = "AI 设置与用量") { vm.touched(); vm.access = true }
                                    .heightIn(min = 48.dp).padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    if (s.real) {
                                        Text(if (vm.hasKey) "今日 ${vm.used}/${s.limit} ›" else "补填密钥 ›",
                                            fontSize = 12.sp, color = color.primary, fontWeight = FontWeight.SemiBold)
                                    } else if (LocalCompact.current) {
                                        Column {
                                            Text("演示选集", fontSize = 12.sp, lineHeight = 16.sp, color = color.onSurfaceVariant)
                                            Text("设置 AI ›", fontSize = 12.sp, lineHeight = 16.sp, color = color.primary,
                                                fontWeight = FontWeight.SemiBold)
                                        }
                                    } else {
                                        Text("演示选集", fontSize = 12.sp, color = color.onSurfaceVariant,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                        Text(" · 设置 AI", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color.primary)
                                    }
                                }
                                IconButton(onClick = { search(if (searching) null else "") }) {
                                    Icon(Icons.Outlined.Search, "搜索当前列表", Modifier.size(22.dp))
                                }
                                TextButton(onClick = { filter = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                                    if (!LocalCompact.current) Icon(Icons.Outlined.FilterList, null, Modifier.size(19.dp))
                                    Text(if (LocalCompact.current) "筛选" else " 筛选")
                                }
                            }
                            if (p.previous != null) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(listOf("本次查找", p.query, active).filter(String::isNotBlank).joinToString(" · "), Modifier.weight(1f),
                                        maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                                    TextButton(onClick = vm::restoreList) { Text("回到原列表") }
                                }
                            } else if (filtering || p.query.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(listOf(p.query, active).filter(String::isNotBlank).joinToString(" · "),
                                        modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                                    TextButton(onClick = {
                                        vm.update(p.copy(query = ""))
                                        vm.chooseFilter("全部", "全部", "全部", reset = true)
                                    }) { Text("清除") }
                                }
                            }
                            if (vm.pending != null) TextButton(onClick = vm::acceptPending) { Text("新作品已准备好，点此查看") }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("我的收藏", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                                    Text("两个档案共用 · ${s.bookmarks.size} 条", color = color.onSurfaceVariant, fontSize = 13.sp)
                                }
                                TextButton(onClick = { vm.importInterests() }) { Text("导入兴趣") }
                                IconButton(onClick = { search(if (searching) null else "") }) { Icon(Icons.Outlined.Search, "搜索收藏") }
                            }
                        }
                        if (searching) OutlinedTextField(keyword, { search(it) }, Modifier.fillMaxWidth(),
                            label = { Text(if (saved) "只搜收藏" else "只搜当前列表") },
                            placeholder = { Text("标题、来源或理由") }, singleLine = true,
                            trailingIcon = { IconButton(onClick = { search(null) }) { Icon(Icons.Outlined.Close,"关闭搜索") } })
                        if (!saved && searching && keyword.isNotBlank()) {
                            TextButton(onClick = { vm.extendSearch(keyword.trim()) }, enabled = !vm.busy) {
                                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                                Text(if (s.real) "  去找作品 · 确认后联网" else "  在全部演示作品中找")
                            }
                        }
                    }
                }
                items(list, key = { it.id }) { w ->
                    val isSaved = s.bookmarks.any { it.id == w.id }
                    WorkCard(w, isSaved, s.gull, { open(w,position()) }, { why = w },
                        { vm.change(vm.state.toggleBookmark(w));vm.notifyUser(if (isSaved) "已取消收藏" else "已收藏，长按书签可选择文件夹") },
                        { selected = w }, { vm.beginRelated(Related.seed(w), fromImports = false) }, { vm.pickFolder(w) })
                }
                item(key = "@end") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        when {
                            vm.busy && !saved -> TextButton(onClick = vm::cancel) { Text("正在寻找作品…  取消") }
                            saved && list.isEmpty() -> Text(if (keyword.isBlank()) "在发现页点书签，就能把作品留在这里" else "没有匹配的收藏")
                            searching && list.isEmpty() -> Text("当前列表没有匹配的作品")
                            saved || searching -> Text("共 ${list.size} 条", color = color.onSurfaceVariant, fontSize = 13.sp)
                            list.isEmpty() -> {
                                Text(if (!s.real || filtering) "没有符合条件的作品" else "准备好出发了吗？")
                                Button(onClick = vm::refresh) { Text(if (s.real) "按偏好找作品" else "换一批") }
                                if (filtering) TextButton(onClick = { vm.chooseFilter("全部","全部","全部") }) { Text("清除筛选") }
                            }
                            !Browse.mayExtend(p) -> {
                                Text(if (s.real) "暂时没有新内容" else "已看完本次演示选集", color = color.onSurfaceVariant)
                                TextButton(onClick = if (s.real) vm::refresh else ({ vm.access = true })) {
                                    Text(if (s.real) "重新寻找" else "配置百炼，发现更多作品")
                                }
                            }
                            else -> TextButton(onClick = { vm.loadMore(FeedAdvance.Trigger.MANUAL) }) {
                                Text(when {
                                    !s.real -> "继续看选集"
                                    Browse.cached(p) != null -> "继续看本地作品"
                                    else -> "再找一批 · 用 1 次"
                                })
                            }
                        }
                        if (!saved) Text("卡片使用主题配图，内容以原站为准", fontSize = 11.sp, color = color.onSurfaceVariant)
                    }
                }
            }
        }
        if (!s.quiet && !wide) CompanionButton(s.gull, vm.busy, scroll, talk)
    }
    if (filter) {
        val topics = (listOf("全部","摄影","编程","生活","自然","手作","AI") + (if (s.real) p.feed else Demo.items)
            .map { it.topic } + p.topic).distinct()
        var source by remember { mutableStateOf(p.source) }
        var format by remember { mutableStateOf(p.format) }
        var topic by remember { mutableStateOf(p.topic) }
        val issue = remember(source, format, p.query, p.avoid) {
            SearchLimits.conflict(source, format, p.query, avoid = p.avoid)
        }
        AlertDialog(onDismissRequest = { filter = false }, title = { Text("筛选作品") }, containerColor = color.surface,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Options("来源", platforms, source) { source = it }
                    Options("形式", formats, format) { format = it }
                    Options("话题", topics, topic) { topic = it }
                    if (issue == null) Text("同时用于列表和下次找作品。筛选本身不消耗 AI 次数。", style = MaterialTheme.typography.bodySmall)
                    else Text("$issue。请修改条件或结束本次查找。", color = color.error, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(enabled = issue == null,
                onClick = { filter = false;vm.chooseFilter(source, format, topic) }) { Text("应用") } },
            dismissButton = { TextButton(onClick = { filter=false;vm.chooseFilter("全部","全部","全部") }) { Text("重置") } })
    }
    selected?.let { w ->
        ModalBottomSheet(onDismissRequest = { selected = null }, containerColor = color.surface) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(w.title, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { selected = null; alternatives(w,position()) }) { Text("换种方式打开 · 预览、复制或分享") }
                if (!saved) {
                    TextButton(onClick = { selected = null;vm.hide(w, false) }) { Text("隐藏这一条") }
                    TextButton(onClick = { selected = null;vm.hide(w, true) }) { Text("少看「${w.style}」，保留「${w.topic}」") }
                    TextButton(onClick = { selected = null;vm.tab(2) }) { Text("调整偏好") }
                }
                TextButton(onClick = { selected = null }) { Text("取消") }
            }
        }
    }
    why?.let { w ->
        AlertDialog(onDismissRequest = { why = null }, containerColor = color.surface, title = { Text(if (saved) "作品信息" else "为什么推荐") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(w.title,fontWeight = FontWeight.SemiBold)
                if (w.reason.isNotBlank()) Text(w.reason)
                if (!saved) CardExplanation.overlap(w, s)?.let { Text(it, color = color.primary) }
                if (s.auto && !saved) p.weights()[w.topic]?.let { Text("本档案的「${w.topic}」兴趣权重为 $it，可在偏好中纠正。") }
                Text(if (w.demo) "本地演示 · 人工选集 · 主题配图" else "百炼联网检索 · 按来源摘要整理 · 主题配图", color = color.primary)
                Text(w.url, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            } },
            confirmButton = { TextButton(onClick = { why = null;open(w,position()) }) { Text("打开原作") } },
            dismissButton = { TextButton(onClick = { why = null;alternatives(w,position()) }) { Text("其他打开方式") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Options(title: String, choices: List<String>, active: String, choose: (String) -> Unit) {
    Text(title, fontWeight = FontWeight.SemiBold)
    FlowRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { x -> FilterChip(active == x, { choose(x) }, label = { Text(x) }) }
    }
}

@Composable private fun Hero(s: IslandState, talk: () -> Unit) {
    val today = LocalDate.now()
    val ink = MaterialTheme.colorScheme.onSurface
    val wide = LocalWideCards.current
    Box(Modifier.fillMaxWidth().heightIn(min = if (wide) 64.dp else 152.dp).clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.secondaryContainer).clickable(onClick = talk)) {
        AsyncImage("file:///android_asset/isle.webp", null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            alignment = BiasAlignment(0.63f,0f))
        val mist = if (s.gull) Color(0xFFE7F5FF) else Color(0xFFEAF3EB)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to mist, 0.36f to mist.copy(alpha = .90f), 0.76f to mist.copy(alpha = 0f))))
        val label = "${today.monthValue}月${today.dayOfMonth}日  ·  星期${"一二三四五六日"[today.dayOfWeek.value - 1]}"
        val inset = Modifier.align(Alignment.CenterStart).padding(horizontal = 19.dp, vertical = 10.dp)
        if (wide) {
            Row(inset, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Text("今日推荐", color = ink, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, fontSize = 21.sp)
                FindAction()
            }
        } else {
            Column(inset) {
                Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                Text("今日推荐", color = ink, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, fontSize = 29.sp,
                    letterSpacing = 1.2.sp, modifier = Modifier.padding(vertical = 5.dp))
                FindAction()
            }
        }
    }
}

@Composable private fun FindAction() {
    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary)
        .padding(horizontal = 13.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp), tint = Color.White)
        Text("  找作品", fontSize = 14.sp, color = Color.White)
    }
}

@Composable private fun WorkArt(w: Work, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.background(colors.secondaryContainer)) {
        val photo = if (w.reason.isEmpty() && w.demo) Demo.items.find { it.id == w.id }?.photo ?: w.photo else w.photo
        AsyncImage("file:///android_asset/${photo}.jpg",null, Modifier.matchParentSize(),contentScale = ContentScale.Crop)
        Row(Modifier.align(Alignment.BottomStart).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha = .60f))
            .padding(horizontal = 10.dp, vertical = 4.dp),verticalAlignment = Alignment.CenterVertically) {
            Icon(if (w.kind == "视频") Icons.Outlined.PlayArrow else Icons.AutoMirrored.Outlined.Article, null, Modifier.size(15.dp), tint = Color.White)
            Text(" ${w.kind}",fontSize = 12.sp, color = Color.White)
        }
    }
}

@Composable private fun WorkSummary(w: Work, sourceColor: Color, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(w.source,color = sourceColor, fontSize = 13.sp,fontWeight=FontWeight.SemiBold)
            if (w.topic.isNotEmpty()) Text("  ·  ${w.topic}", color = colors.onSurfaceVariant, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text(if (w.demo) "选集" else "AI 探索", color = colors.onSurfaceVariant, fontSize = 11.sp)
        }
        Text(w.title,Modifier.padding(top=7.dp),fontSize=18.sp,lineHeight=26.sp,fontWeight=FontWeight.Bold,maxLines=3,overflow=TextOverflow.Ellipsis)
        if (w.reason.isNotBlank()) Text(w.reason,Modifier.padding(top=5.dp),fontSize=14.sp,lineHeight=22.sp,
            maxLines=3,overflow=TextOverflow.Ellipsis,color=colors.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun WorkCard(w: Work, marked: Boolean, gull: Boolean, open: () -> Unit, reason: () -> Unit,
                                 save: () -> Unit, more: () -> Unit, similar: (() -> Unit)? = null,
                                 folders: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (gull) 16.dp else 20.dp)
    val sourceColor = when (w.source) {
        "B站" -> Color(0xFFCE416B)
        "小红书", "YouTube" -> Color(0xFFC63E38)
        "微信公众号" -> Color(0xFF16763F)
        else -> colors.primary
    }
    Surface(Modifier.fillMaxWidth(), shape = shape, color = colors.surface, shadowElevation = 1.dp, border = BorderStroke(0.65.dp, colors.outlineVariant)) {
        Column {
            if (LocalWideCards.current) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clickable(onClick = open)) {
                    WorkArt(w, Modifier.fillMaxWidth(.33f).fillMaxHeight())
                    WorkSummary(w, sourceColor, Modifier.weight(1f).heightIn(min = 112.dp))
                }
            } else {
                Column(Modifier.fillMaxWidth().clickable(onClick = open)) {
                    WorkArt(w, Modifier.fillMaxWidth().aspectRatio(COVER_RATIO))
                    WorkSummary(w, sourceColor)
                }
            }
            Row(Modifier.fillMaxWidth().padding(start=8.dp,end=6.dp,top=3.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick=reason) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                    Text(if(w.reason.isBlank()) "  作品信息" else "  推荐理由",fontSize=13.sp)
                }
                if (similar != null) TextButton(onClick = similar, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("找相似", fontSize = 13.sp, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(48.dp).clip(CircleShape).combinedClickable(
                    onClick = save, onLongClick = folders, onLongClickLabel = "选择收藏夹"
                ), contentAlignment = Alignment.Center) {
                    Icon(if (marked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                        if (marked) "取消收藏" else "收藏这条", tint = if (marked) colors.primary else colors.onSurfaceVariant)
                }
                IconButton(onClick=more) { Icon(Icons.Outlined.MoreHoriz,"更多操作", tint=colors.onSurfaceVariant) }
            }
        }
    }
}

@Composable internal fun CompanionButton(gull: Boolean, busy: Boolean, scroll: LazyListState, onClick: () -> Unit) {
    val bob = remember { Animatable(0f) }
    LaunchedEffect(busy, gull) {
        bob.animateTo(if (busy) -9f else -4f, tween(240))
        bob.animateTo(0f, tween(240))
    }
    var left by rememberSaveable { mutableFloatStateOf(1f) }
    var top by rememberSaveable { mutableFloatStateOf(.61f) }
    var dragging by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp)) {
        val dx = (constraints.maxWidth - with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.roundToPx() }).coerceAtLeast(1)
        val dy = (constraints.maxHeight - with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.roundToPx() }).coerceAtLeast(1)
        val unit = androidx.compose.ui.platform.LocalDensity.current
        val gap = with(unit) { 8.dp.roundToPx() }
        val size = with(unit) { 52.dp.roundToPx() }
        val listPadding = with(unit) { 32.dp.roundToPx() }
        val badge = with(unit) { 54.dp.roundToPx() }
        var safe by remember(dy) { mutableIntStateOf((top * dy).roundToInt()) }
        LaunchedEffect(scroll, dy, dx, dragging, top, left) {
            if (dragging) return@LaunchedEffect
            snapshotFlow {
                if (scroll.isScrollInProgress) null else {
                    val layout = scroll.layoutInfo
                    layout.visibleItemsInfo.map { item ->
                        val start = item.offset + layout.beforeContentPadding - gap
                        val end = start + item.size
                        val full = item.key == "@head" || item.key == "@end"
                        val cover = if (full) 0 else ((layout.viewportSize.width - listPadding) / COVER_RATIO).roundToInt()
                        val room = if (left < .5f) (cover - badge).coerceAtLeast(0) else cover
                        (start + room - gap)..(end + gap)
                    }
                }
            }.collect { rows ->
                if (rows != null) safe = PartnerPlacement.unobstructed((dy * top).roundToInt(), dy, size, rows)
            }
        }
        if (safe < 0 && !dragging) return@BoxWithConstraints
        Image(painterResource(if(gull) R.drawable.pet_gull else R.drawable.pet_cat),
            if(gull) "与远航海鸥聊天" else "与守塔猫聊天",
            Modifier.offset { IntOffset((dx * left).roundToInt(), if (dragging) (dy * top).roundToInt() else safe) }
                .size(52.dp).graphicsLayer {
                    translationY = bob.value
                    alpha = if (scroll.isScrollInProgress && !dragging) .3f else 1f
                }.shadow(5.dp,CircleShape)
                .clip(CircleShape).background(Color.White).pointerInput(dx, dy) {
                    detectDragGestures(onDragStart = { top = safe.toFloat() / dy; dragging = true },
                        onDragCancel = { dragging = false }, onDragEnd = {
                            safe = (top * dy).roundToInt()
                            left = if (left < .5f) 0f else 1f
                            dragging = false
                        }) { change, distance ->
                        change.consume()
                        left = (left + distance.x / dx).coerceIn(0f, 1f)
                        top = (top + distance.y / dy).coerceIn(0f, 1f)
                    }
                }.clickable(onClick = onClick).padding(2.dp))
    }
}
