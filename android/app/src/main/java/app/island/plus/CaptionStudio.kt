package app.island.plus

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch

private val targets = mapOf("中文" to "zh", "英语" to "en", "日语" to "ja", "韩语" to "ko",
    "法语" to "fr", "德语" to "de", "西班牙语" to "es", "俄语" to "ru")
private class LocalDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private fun videoClient(activity: Activity, c: CaptionController): Intent? {
    val row = c.work?.first
    val url = row?.url ?: if (c.channel == "B站") "https://www.bilibili.com/" else "https://www.youtube.com/"
    val intent = Outbound.nativeIntent(activity, url.toUri()) ?: return null
    val pkg = intent.`package` ?: return null
    if (pkg != if (c.channel == "B站") "tv.danmaku.bili" else "com.google.android.youtube") return null
    return if (row != null) intent else activity.packageManager.getLaunchIntentForPackage(pkg)?.setPackage(pkg)
}

@Composable
private fun rememberLiveStart(activity: MainActivity, vm: IslandViewModel): () -> Unit {
    val c = vm.captions
    val scope = rememberCoroutineScope()
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { grant ->
        val data = grant.data
        val intent = videoClient(activity, c)
        val uid = runCatching { intent?.resolveActivityInfo(activity.packageManager, 0)?.applicationInfo?.uid }.getOrNull()
        val token = vm.captionKey()
        if (grant.resultCode != Activity.RESULT_OK || data == null || intent == null || token == null ||
            uid == null || !c.visible || c.busy) {
            c.message = "没有取得本次授权或应用不可用，未开始采集。"
        } else {
            c.live = true
            c.message = "正在启动实时字幕…"
            LiveCaptionService.start(activity, grant.resultCode, data, uid, token, targets.getValue(c.target),
                vm.captionCharge(), onReady = {
                    if (!c.visible || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) c.stop()
                    else {
                        c.away = true
                        val opened = runCatching { activity.startActivity(intent) }.isSuccess
                        c.work?.first?.let { vm.visit(it, opened, chooser = false) }
                        if (!opened) c.stop()
                    }
                }, onEnd = c::finishLive, favorite = c.work?.first?.let(vm::overlayFavorite))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) c.message = "未授权播放音频，仍可导入本地字幕。"
        else runCatching {
            projection.launch(activity.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        }.onFailure { c.message = "系统无法开启本次音频共享" }
    }
    return {
        when {
            Build.VERSION.SDK_INT < 29 -> c.message = "实时字幕需要 Android 10 或更高版本。"
            videoClient(activity, c) == null -> c.message = "未找到可验证的${c.channel}客户端。可用原播放器字幕或导入本地文件。"
            !Settings.canDrawOverlays(activity) -> {
                c.message = "需要允许孤岛显示悬浮窗。授权后请重新点「实时翻译」。"
                Outbound.requestPermission(activity)
            }
            else -> scope.launch {
                val row = c.work
                if (row != null && !vm.prepareOpen(row.first, row.second)) {
                    c.message = "未能保存当前浏览位置，请稍后重试。"
                } else if (c.visible && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    runCatching { permission.launch(Manifest.permission.RECORD_AUDIO) }
                        .onFailure { c.message = "请在系统设置中检查录音权限。" }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
internal fun CaptionStudio(activity: MainActivity, vm: IslandViewModel) {
    val c = vm.captions
    val video = rememberLauncherForActivityResult(LocalDocument()) { it?.let { uri -> c.choose(uri, true) } }
    val subtitle = rememberLauncherForActivityResult(LocalDocument()) { it?.let { uri -> c.choose(uri, false) } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let(c::export)
    }
    val startLive = rememberLiveStart(activity, vm)
    var confirmClear by remember { mutableStateOf(false) }
    var languages by remember { mutableStateOf(false) }
    fun close() {
        if (c.busy) { c.message = "请先点「停止」结束本次处理"; return }
        c.playing = false
        c.request = null
        c.work = null
        c.visible = false
    }
    val ready = !c.busy
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val hasRows = c.cues.isNotEmpty()
    val hasContent = hasRows || c.media != null
    LaunchedEffect(c.media, hasRows) {
        if (hasContent) scroll.scrollToItem(0)
    }
    val colors = MaterialTheme.colorScheme
    val styles = MaterialTheme.typography
    fun picker(block: () -> Unit) {
        c.playing = false
        runCatching(block).onFailure { c.message = "未找到系统文件选择器，请检查文件管理应用。" }
    }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = ::close) { Text("返回") }
                    Text("字幕工坊", Modifier.weight(1f), style = styles.titleLarge, fontWeight = FontWeight.Bold)
                    if (c.busy) TextButton(onClick = c::stop) { Text("停止") }
                    else if (hasContent) TextButton(onClick = { confirmClear = true }) { Text("清空") }
                    TextButton(enabled = ready, onClick = { c.playing = false; vm.access = true }) { Text("AI 设置") }
                }
                if (c.message.isNotBlank()) Surface(color = colors.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(c.message, Modifier.padding(horizontal = 16.dp, vertical = 9.dp), style = styles.bodySmall)
                }
                LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize(), state = scroll, contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (hasContent) item("player") { CaptionPlayer(c) }
                    if (hasRows) item("style") {
                        ToolCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                                listOf("双语", "译文", "原文").forEachIndexed { i, label ->
                                    FilterChip(c.display.ordinal == i, { c.display = CaptionDisplay.entries[i] }, { Text(label) })
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { c.offsetMs -= 500 }, enabled = ready && c.offsetMs > -60000) { Text("早半秒") }
                                TextButton(onClick = { c.offsetMs = 0 }, enabled = ready) { Text("偏移 ${c.offsetMs / 1000.0} 秒") }
                                TextButton(onClick = { c.offsetMs += 500 }, enabled = ready && c.offsetMs < 60000) { Text("晚半秒") }
                            }
                            Text("按住画面上的字幕拖动。未译的句子保留原文。", style = styles.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    item("translate") {
                        ToolCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (hasContent) "字幕助手" else "听懂外语视频", fontWeight = FontWeight.Bold, style = styles.titleMedium)
                                    Text(if (vm.session() != null) "${vm.state.provider.label} · ${vm.used} / ${vm.state.limit}" else "本机操作免费，联网前会询问",
                                        style = styles.bodySmall, color = colors.onSurfaceVariant)
                                }
                                Box {
                                    OutlinedButton(onClick = { languages = true }, enabled = ready) { Text("译为${c.target} ▾") }
                                    DropdownMenu(languages, { languages = false }) {
                                        targets.keys.forEach { lang ->
                                            DropdownMenuItem(text = { Text(lang) }, onClick = { c.target = lang; languages = false })
                                        }
                                    }
                                }
                            }
                            if (hasRows) {
                                Text("${c.cues.size} 条字幕" + if (c.translatedTo.isBlank()) "" else " · 现有译文为${c.translatedTo}",
                                    color = colors.primary, style = styles.labelLarge)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { c.ask(CaptionAction.TRANSLATE, vm) }, enabled = ready, modifier = Modifier.weight(1f)) { Text("翻译字幕") }
                                    OutlinedButton(onClick = { c.ask(CaptionAction.SUMMARY, vm) }, enabled = ready, modifier = Modifier.weight(1f)) { Text("视频总结") }
                                }
                                if (c.summary.isNotBlank()) SelectionContainer { Text(c.summary, style = styles.bodyMedium) }
                            }
                            if (!hasContent) {
                                Text("打开本地视频后，提取文字轨或识别语音。也可以只读一份字幕。", style = styles.bodyMedium)
                                Button(c::sample, modifier = Modifier.fillMaxWidth(), enabled = ready) { Text("双语练习 · 免密钥") }
                            }
                        }
                    }
                    if (c.work != null) item("pinned") { LiveCard(c, vm) }
                    item("local") {
                        ToolCard {
                            Text("本地文件", fontWeight = FontWeight.Bold, style = styles.titleMedium)
                            Text("先选视频，再加 SRT / VTT（最多 2 MB）。更换文件前请先导出，退出进程会清空本页。", style = styles.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = { picker { video.launch(arrayOf("video/*", "audio/*")) } },
                                    enabled = ready, modifier = Modifier.weight(1f)) { Text("选视频") }
                                OutlinedButton(onClick = { picker { subtitle.launch(arrayOf("*/*")) } },
                                    enabled = ready, modifier = Modifier.weight(1f)) { Text("添加字幕") }
                            }
                            c.info?.let { info ->
                                info.subtitleLanguages.forEachIndexed { i, name ->
                                    Button(onClick = { c.extract(i) }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
                                        Text("提取字幕 · ${i+1}  $name")
                                    }
                                }
                                if (info.hasAudio) OutlinedButton(onClick = { c.ask(CaptionAction.SPEECH, vm) },
                                    enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("从这里识别语音") }
                            }
                            if (hasRows) {
                                Text("按所选语言导出，SRT 包含时间偏移。", style = styles.bodySmall)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                    for (srt in listOf(true, false)) TextButton(enabled = ready, onClick = {
                                        c.exportSrt = srt
                                        picker { save.launch(if (srt) "孤岛字幕.srt" else "孤岛正文.txt") }
                                    }) { Text(if (srt) "导出 SRT" else "导出正文") }
                                }
                            }
                        }
                    }
                    if (c.work == null) item("live") { LiveCard(c, vm) }
                    if (hasRows) {
                        item("title") { Text("点一句，跳到这里", style = styles.titleMedium, fontWeight = FontWeight.Bold) }
                        items(c.cues) { line ->
                            val now by remember(c.cues, line) { derivedStateOf {
                                c.position - c.offsetMs in line.startMs until line.endMs
                            } }
                            Surface(shape = RoundedCornerShape(12.dp), color = if (now) colors.primaryContainer else colors.surface,
                                modifier = Modifier.fillMaxWidth().clickable(enabled = ready) {
                                    c.seek(line.startMs + c.offsetMs)
                                    scope.launch { scroll.scrollToItem(0) }
                                }) {
                                Column(Modifier.padding(12.dp)) {
                                    Text("${line.startMs/60000} 分 ${line.startMs/1000%60} 秒", color = colors.primary, style = styles.labelSmall)
                                    Text(CaptionFile.displayText(line, c.display))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    c.request?.let { r ->
        val service = if (r.action == CaptionAction.SPEECH || r.action == CaptionAction.LIVE)
            "百炼语音" else vm.state.provider.label
        AlertDialog(onDismissRequest = { c.request = null }, title = { Text("用${service}处理这一次？") },
            text = { Text(r.note + "\n\n占用最多 ${r.calls} 次 AI 额度，服务商可能另行计费。次数不等于费用上限。请只处理有权使用的内容。", Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = {
                c.request = null
                if (r.action == CaptionAction.LIVE) startLive() else c.execute(r, vm)
            }) { Text("允许本次") } },
            dismissButton = { TextButton(onClick = { c.request = null }) { Text("取消") } })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("清空本页内容？") },
        text = { Text("未导出的字幕和摘要将丢失。原文件不变。") },
        confirmButton = { TextButton(onClick = { c.clear(); confirmClear = false }) { Text("清空本页") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } })
}

@Composable
private fun LiveCard(c: CaptionController, vm: IslandViewModel) {
    ToolCard {
        Text("看原应用 · 实时字幕", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        val work = c.work
        if (work == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (channel in listOf("B站", "YouTube")) FilterChip(c.channel == channel,
                onClick = { c.channel = channel }, label = { Text(channel) }, enabled = !c.busy)
        } else Text(work.first.title, maxLines = 2)
        Text("需要 Android 10 以上和原应用允许共享播放声音。可拖动双语栏，回岛停止。时间从本次开启算起。", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { c.ask(CaptionAction.LIVE, vm) }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) {
            Text("打开${c.channel} · 实时翻译")
        }
    }
}
