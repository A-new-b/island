package app.island.plus

import android.os.Bundle
import android.os.Build
import android.app.NotificationManager
import androidx.activity.result.contract.ActivityResultContracts
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch

internal val LocalCompact = staticCompositionLocalOf { false }
internal val LocalWideCards = staticCompositionLocalOf { false }

class MainActivity : ComponentActivity() {
    private val vm by viewModels<IslandViewModel>()
    private var allowed by mutableStateOf(false)
    private var notifications by mutableStateOf(false)
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifications = granted
        if (!granted) vm.notifyUser("通知未开启，仍可使用悬浮窗或最近任务回岛")
    }

    private fun enableReturnNotification() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            runCatching {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }.onFailure { vm.notifyUser("可在系统设置中查看孤岛的通知权限") }
        }
    }
    private fun acceptShare(incoming: Intent) {
        if (incoming.action != Intent.ACTION_SEND || incoming.type?.substringBefore(';') != "text/plain") return
        // Read only explicit share text. No streams, URIs, clipboard scan, automatic Star fetch or AI.
        val text = runCatching {
            incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(32769)?.toString()
        }.getOrNull().orEmpty()
        setIntent(Intent(Intent.ACTION_MAIN).setClass(this, MainActivity::class.java))
        vm.importInterests(text)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND || intent.action == Outbound.ACTION_RETURN) vm.arrivingFromOutside()
        acceptShare(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        val restoring = savedInstanceState != null || fromHistory ||
            (intent.action != null && intent.action != Intent.ACTION_MAIN)
        if (savedInstanceState == null && !fromHistory) acceptShare(intent)
        setContent {
            val s = vm.state
            val colors = lightColorScheme(
                primary = if (s.gull) Color(0xFF176586) else Color(0xFF12644F),
                onPrimary = Color.White,
                secondary = if (s.gull) Color(0xFF226283) else Color(0xFF326854),
                primaryContainer = if (s.gull) Color(0xFFD8EDF8) else Color(0xFFD9EEE4),
                onPrimaryContainer = if (s.gull) Color(0xFF124662) else Color(0xFF103F34),
                secondaryContainer = if (s.gull) Color(0xFFE2F2FC) else Color(0xFFE4F1E9),
                onSecondaryContainer = if (s.gull) Color(0xFF194C66) else Color(0xFF164D3B),
                background = if (s.gull) Color(0xFFF3F8FB) else Color(0xFFF6F8F4),
                surface = Color.White, onSurface = if (s.gull) Color(0xFF153145) else Color(0xFF152F28),
                surfaceContainerLow = Color(0xFFF4F7F4), surfaceContainer = Color(0xFFF1F5F3),
                surfaceContainerHigh = Color(0xFFEAF1EE), surfaceContainerHighest = Color(0xFFE5EDE9),
                surfaceVariant = Color(0xFFF0F4F2), onSurfaceVariant = Color(0xFF586962),
                outline = Color(0xFF72847D), outlineVariant = Color(0xFFDDE6E1)
            )
            MaterialTheme(colorScheme = colors) {
                Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
                    LaunchedEffect(Unit) {
                        vm.notifications.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_SHORT).show() }
                    }
                    when {
                        vm.storageError -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                            Text("本机记录暂时无法读取，原记录仍保留。")
                            TextButton(onClick = vm::load) { Text("重新读取") }
                        }
                        !vm.ready -> Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        else -> {
                            LaunchedEffect(Unit) { vm.onFirstDisplay(restoring) }
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                                val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
                                    android.content.res.Configuration.ORIENTATION_LANDSCAPE
                                val wide = landscape && maxWidth >= 480.dp && maxHeight <= 520.dp
                                CompositionLocalProvider(LocalCompact provides (maxWidth.value / scale < 330f),
                                    LocalWideCards provides wide) {
                                    if (vm.started) {
                                        val tutorial = vm.tutorial
                                        if (tutorial?.firstRun != true) IslandScreen(vm)
                                        if (tutorial != null) TutorialScreen(tutorial, s.gull, vm::advanceTutorial)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private val clockChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.refreshUsage()
    }
    override fun onStart() {
        super.onStart()
        Outbound.preparePreview(this)
        ContextCompat.registerReceiver(this, clockChanges, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    override fun onResume() {
        super.onResume()
        if (vm.captions.away) vm.captions.stop()
        Outbound.stop(this)
        allowed = Settings.canDrawOverlays(this)
        notifications = getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        vm.refreshUsage()
    }
    override fun onStop() { unregisterReceiver(clockChanges); Outbound.releasePreview(this); super.onStop() }

    @Composable
    private fun IslandScreen(vm: IslandViewModel) {
        val s = vm.state
        val p = s.profile
        val scope = rememberCoroutineScope()
        var alternative by remember(s.slot) { mutableStateOf<Pair<Work, Anchor>?>(null) }
        var opening by remember { mutableStateOf(false) }
        fun open(w: Work, anchor: Anchor, mode: String) {
            if (opening) return
            opening = true
            alternative = null
            scope.launch {
                try {
                    val visiting = mode != "copy" && mode != "share"
                    if (visiting && !vm.prepareOpen(w, anchor)) return@launch
                    if (vm.state.slot != s.slot || vm.state.tab != s.tab) return@launch
                    val foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    val accepted = foreground && Outbound.open(this@MainActivity, w.url, mode, s.overlay && allowed, s.gull)
                    if (visiting) vm.change(vm.state.afterLaunch(w, accepted, chooser = mode == "chooser"))
                    if (foreground && !accepted) {
                        alternative = w to anchor
                        if (mode != "auto") vm.notifyUser("未找到可打开此作品的应用，请换种方式")
                    }
                } finally { opening = false }
            }
        }
        BackHandler(enabled = s.tab != 0 && !vm.chat && !vm.access) { vm.tab(0) }
        BackHandler(enabled = s.tab == 0 && p.previous != null && !vm.chat && !vm.access) { vm.restoreList() }
        fun talk() { vm.beginChat() }
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().height(60.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.island_mark), null, Modifier.size(36.dp))
                    Spacer(Modifier.width(9.dp))
                    Text(listOf("孤岛","收藏","偏好")[s.tab], fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        vm.touched()
                        vm.captions.work = null
                        vm.captions.visible = true
                    }, enabled = !vm.busy && !vm.configuring && !opening, contentPadding = PaddingValues(4.dp)) {
                        Text("字幕", fontSize = 14.sp)
                    }
                    IconButton(onClick = { vm.access = true }) {
                        Icon(Icons.Outlined.Tune, "AI 设置与用量", Modifier.size(22.dp))
                    }
                    FilledTonalButton(onClick = ::talk, contentPadding = PaddingValues(horizontal = 13.dp, vertical = 7.dp)) {
                        if (LocalWideCards.current && !s.quiet) {
                            Image(painterResource(if (s.gull) R.drawable.pet_gull else R.drawable.pet_cat),
                                null, Modifier.size(26.dp))
                        } else Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("聊一聊", fontSize = 13.sp)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                    if (s.tab == 2) key(s.slot) {
                        Preferences(s, vm.used, vm.hasKey, allowed, { vm.cancel();vm.update(it) }, vm::switch,
                            vm::swapPet, { vm.change(s.copy(quiet = !s.quiet)) },
                            { enabled ->
                                vm.change(s.copy(overlay = enabled))
                                if (enabled && !allowed) Outbound.requestPermission(this@MainActivity)
                            }, { vm.access = true }, ::talk, notifications, this@MainActivity::enableReturnNotification,
                            { vm.importInterests() }, vm::replayTutorial)
                    } else key(s.slot, s.tab, vm.scrollToken) {
                        Discover(vm, ::talk, { w, a -> open(w, a, "auto") }, { w, a -> alternative = w to a })
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            Surface {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().height(66.dp)) {
                    val symbols = listOf(Icons.Outlined.Explore, Icons.Outlined.BookmarkBorder, Icons.Outlined.Tune)
                    // A re-tap can be undone while the same list is open. No jump on ordinary tab switches.
                    val anchor = if (s.tab == 1) p.saved else p.home
                    val items = if (s.tab == 1) s.bookmarks else p.feed
                    var back by remember(s.slot, s.tab, items.firstOrNull()?.id, p.query, p.filters(), p.homeSearch, p.savedSearch) {
                        mutableStateOf<Anchor?>(null)
                    }
                    val lower = anchor.index > 0 || anchor.offset > 0 ||
                        (anchor.wide != LocalWideCards.current && anchor.opened.isNotBlank())
                    LaunchedEffect(lower, items, p.hidden) {
                        if (lower || back?.canReturnTo(items, if (s.tab == 0) p.hidden.keys else emptySet()) == false) back = null
                    }
                    listOf("发现","收藏","偏好").forEachIndexed { i, label ->
                        val active = s.tab == i
                        val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        val jump = active && i < 2 && items.isNotEmpty() && (lower || back != null)
                        val action = if (!jump) null else if (lower) "回到顶部" else "回到刚才的位置"
                        val icon = if (!jump) symbols[i] else if (lower) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward
                        Column(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = action) {
                            if (!jump) vm.tab(i) else {
                                val destination = if (lower) Anchor() else back ?: return@clickable
                                back = if (lower) anchor else null
                                vm.jumpWithinList(i, destination)
                            }
                        },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(icon, action, Modifier.size(24.dp), tint = color)
                            Text(label, color = color, fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
        if (vm.chat) key(s.slot) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Conversation(p.messages, s.gull, !s.real, (s.limit - vm.used).coerceAtLeast(0), vm.busy,
                    { vm.cancel(); vm.chat = false }, vm::swapPet, { text, search -> vm.ask(text, search) },
                    vm::remember,
                    { vm.cancel();vm.update(p.copy(messages = emptyList())) }, vm::cancel,
                    startSearch = vm.startSearch, profile = p, initialDraft = vm.initialDraft,
                    onSendUnfiltered = { vm.ask(it, search = true, ignoreOnce = true) },
                    conflict = vm.conflict?.label, onRelax = vm::relax)
            }
        }
        vm.imports.ui?.let { form ->
            val profile = s.learning
            InterestScreen(form.copy(batches = profile.interests, paused = profile.paused, live = s.real), vm.imports::act)
        }
        vm.related?.let { ui ->
            RelatedScreen(vm, ui, { w, a -> open(w, a, "auto") }, { w, a -> alternative = w to a })
        }
        if (vm.captions.visible) CaptionStudio(this, vm)
        if (vm.access) AccessDialog(vm)
        alternative?.let { (work, anchor) ->
            AlertDialog(onDismissRequest = { alternative = null }, containerColor = MaterialTheme.colorScheme.surface,
                title = { Text("换种方式打开") }, text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(work.title, maxLines = 3, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        val hint = remember(work.url) { SearchHint.from(work.url) }
                        if (hint != null) {
                            Text("打不开时，可${hint.copyAction}，再到原平台搜索。",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        val options = buildList {
                            if (work.source in listOf("B站", "YouTube") && !vm.busy && !vm.configuring)
                                add("live" to "实时翻译字幕")
                            if (Outbound.canOpenNative(this@MainActivity, work.url)) add("native" to "用原应用重试")
                            add("preview" to "预览原文")
                            if (hint != null) add("identifier" to hint.copyAction)
                            add("chooser" to "选择其他应用")
                            add("copy" to "复制链接")
                            add("share" to "分享原作")
                        }
                        for ((mode, label) in options) {
                            TextButton(onClick = {
                                if (mode == "live") {
                                    alternative = null
                                    vm.touched()
                                    vm.captions.work = work to anchor
                                    vm.captions.channel = work.source
                                    vm.captions.visible = true
                                } else if (mode == "identifier" && hint != null) {
                                    if (Outbound.copy(this@MainActivity, hint.label, hint.text)) {
                                        alternative = null
                                        vm.notifyUser("已${hint.copyAction}，可去 ${hint.where} 搜索")
                                    } else vm.notifyUser("复制失败，试试其他打开方式")
                                } else open(work, anchor, mode)
                            }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                        }
                    }
                }, confirmButton = { TextButton(onClick = { alternative = null }) { Text("关闭") } })
        }
    }
}

@Composable
private fun AccessDialog(vm: IslandViewModel) {
    val s = vm.state
    var secret by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(vm.remembered) }
    var automatic by remember { mutableStateOf(s.automatic && vm.hasKey) }
    var limit by remember { mutableStateOf(s.limit.toString()) }
    var clear by remember { mutableStateOf(false) }
    val n = limit.toIntOrNull()
    val valid = n != null && n in 1..999
    val busy = vm.configuring
    AlertDialog(onDismissRequest = { if (!busy) vm.access = false }, containerColor = MaterialTheme.colorScheme.surface,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("AI 设置", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("阿里云百炼 · 北京地域 · Qwen Flash", fontWeight = FontWeight.SemiBold)
                Text("找作品会发送本次要求、偏好摘要和相关对话。闲聊会带最近对话，用「新话题」开头可跳过。用「按我的偏好」开头才附带本档近期记忆。模型和搜索均可能计费，演示不调用模型。", fontSize = 13.sp, lineHeight = 19.sp)
                OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text(if (vm.hasKey) "已设置密钥，留空沿用" else "百炼密钥（北京地域）") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(keep, { keep = it }, enabled = !busy)
                    Text("在本机加密保存密钥")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(automatic, { automatic = it }, enabled = !busy)
                    Text("每天首开和上滑时自动推荐", Modifier.padding(start = 10.dp))
                }
                if (automatic) Text("两档每天合计最多自动首开 1 次。向后刷到尾部时先接缓存，必要时最多预取一批。自动请求也计次。",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(limit, { if (it.length <= 3 && it.all(Char::isDigit)) limit = it },
                    Modifier.fillMaxWidth(), label = { Text("每日 AI 请求上限") }, isError = !valid, enabled = !busy,
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text("今天已用 ${vm.used} 次。两份档案共用，次数上限不等于金额上限。", style = MaterialTheme.typography.bodySmall)
                if (vm.hasKey || vm.remembered || s.real) TextButton(onClick = { clear = true }, enabled = !busy) { Text("清除密钥") }
            }
        }, confirmButton = {
            TextButton(enabled = valid && !busy && (vm.hasKey || secret.isNotBlank()),
                onClick = { vm.setAccess(secret, keep, n!!, automatic, live = true, clear = false) }) { Text("启用百炼") }
        }, dismissButton = {
            TextButton(enabled = valid && !busy,
                onClick = { vm.setAccess("", keep, n!!, false, live = false, clear = false) }) { Text("本地演示") }
        })
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("清除本机密钥？") },
        text = { Text("会切回演示模式。你的收藏和原有档案会保留。") },
        confirmButton = { TextButton(onClick = { clear = false; vm.setAccess("", false, s.limit, false, false, true) }) { Text("清除") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } })
}
