package app.island.plus

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
internal fun CaptionPlayer(c: CaptionController) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val uri = c.media
    val player = remember(context, uri) { uri?.let { MediaPlayer() } }
    var prepared by remember(player) { mutableStateOf(false) }
    var failed by remember(player) { mutableStateOf(false) }
    var aspect by remember(player) { mutableFloatStateOf(0f) }
    var length by remember(player) { mutableLongStateOf(0L) }
    var visible by remember { mutableStateOf(false) }
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var scrub by remember(player, c.seekToken) { mutableStateOf<Long?>(null) }
    val duration = length.takeIf { it > 0 } ?: c.duration.coerceAtLeast(0)
    fun pause() {
        c.playing = false
        if (prepared) runCatching { if (player?.isPlaying == true) player.pause() }
    }
    fun failedPlayback() {
        failed = true
        prepared = false
        c.playing = false
        c.message = "无法播放，请重新选择手机上的普通视频或音频"
    }

    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumed = true
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                resumed = false
                pause()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            pause()
        }
    }
    DisposableEffect(player) {
        if (player != null && uri != null) {
            player.setOnErrorListener { _, _, _ -> failedPlayback(); true }
            player.setOnVideoSizeChangedListener { _, w, h -> if (h > 0) aspect = w.toFloat() / h }
            player.setOnPreparedListener { mp ->
                length = mp.duration.toLong().coerceAtLeast(0)
                if (mp.videoHeight > 0) aspect = mp.videoWidth.toFloat() / mp.videoHeight
                prepared = true
            }
            player.setOnCompletionListener {
                c.playing = false
                c.position = length.takeIf { it > 0 } ?: c.duration
            }
            runCatching {
                require(uri.scheme == "content")
                context.contentResolver.openAssetFileDescriptor(uri, "r")!!.use { player.setDataSource(it) }
                player.prepareAsync()
            }.onFailure { failedPlayback() }
        }
        onDispose { player?.release() }
    }

    val running = c.playing && visible && resumed && scrub == null && !failed
    val token = c.seekToken
    LaunchedEffect(player, prepared, token) {
        if (prepared && player != null) runCatching {
            player.seekTo(c.position.coerceIn(0L, duration), MediaPlayer.SEEK_CLOSEST)
        }.onFailure { failedPlayback() }
    }
    LaunchedEffect(player, prepared, running, token, duration) {
        if (player != null) {
            if (!prepared) return@LaunchedEffect
            try {
                if (!running) { if (player.isPlaying) player.pause(); return@LaunchedEffect }
                player.start()
                while (c.playing && token == c.seekToken) {
                    delay(90)
                    if (c.playing && token == c.seekToken)
                        c.position = player.currentPosition.toLong().coerceAtLeast(0)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: IllegalStateException) { failedPlayback() }
        } else if (running) {
            val zero = SystemClock.elapsedRealtime() - c.position
            while (c.playing && token == c.seekToken) {
                val time = (SystemClock.elapsedRealtime() - zero).coerceIn(0, duration)
                c.position = time
                if (time >= duration) { c.playing = false; break }
                delay(80)
            }
        }
    }

    val position = (scrub ?: c.position).coerceIn(0, duration)
    val caption = CaptionFile.active(c.cues, position - c.offsetMs)?.let { CaptionFile.displayText(it, c.display) }
    var font by rememberSaveable { mutableIntStateOf(18) }
    val wide = LocalWideCards.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF092936))) {
        Box(Modifier.fillMaxWidth().height(if (wide) 160.dp else 210.dp)
            .onGloballyPositioned {
                val showing = !it.boundsInWindow().isEmpty
                if (!showing && visible) pause()
                visible = showing
            }) {
            if (player != null && prepared && aspect > 0f) {
                key(player) { VideoSurface(player, Modifier.align(Alignment.Center).aspectRatio(aspect)) }
            } else {
                CaptionBackdrop()
                Text(when {
                    failed -> "播放失败"
                    player == null -> "字幕预览"
                    !prepared -> "正在读取…"
                    else -> "音频播放"
                }, Modifier.padding(14.dp), color = Color.White, fontSize = 13.sp)
            }
            DraggableCaption(caption.orEmpty(), font)
            Row(Modifier.align(Alignment.TopEnd).padding(5.dp)
                .background(Color.Black.copy(alpha = .48f), RoundedCornerShape(12.dp))) {
                for (step in listOf(-2, 2)) {
                    IconButton({ font = (font + step).coerceIn(12, 28) }, Modifier.size(40.dp)
                        .semantics { contentDescription = if (step < 0) "缩小字幕" else "放大字幕" }) {
                        Text(if (step < 0) "小" else "大", color = Color.White, fontSize = if (step < 0) 14.sp else 19.sp)
                    }
                }
            }
        }
        val enabled = duration > 0 && (player == null || prepared) && !failed
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                if (c.playing) pause() else {
                    if (position >= duration) c.seek(0)
                    c.playing = true
                }
            }, enabled = enabled) {
                Icon(if (c.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (c.playing) "暂停" else "播放", tint = if (enabled) Color.White else Color.Gray)
            }
            Text(playerTime(position), color = Color.White, fontSize = 12.sp, maxLines = 1)
            Slider(if (duration > 0) position.toFloat() / duration else 0f,
                { scrub = (it * duration.toDouble()).roundToLong() },
                Modifier.weight(1f).padding(horizontal = 6.dp).semantics { contentDescription = "播放进度" },
                enabled = enabled, onValueChangeFinished = { scrub?.let(c::seek); scrub = null },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(0xFF6EE0CE),
                    inactiveTrackColor = Color(0xFF416573)))
            Text(playerTime(duration), color = Color.White, fontSize = 12.sp, maxLines = 1)
        }
    }
}

private fun playerTime(ms: Long): String {
    fun pair(n: Long) = n.toString().padStart(2, '0')
    val hours = if (ms >= 3_600_000) (ms / 3_600_000).toString() + ":" else ""
    return hours + pair(ms / 60_000 % 60) + ":" + pair(ms / 1_000 % 60)
}

@Composable
private fun VideoSurface(player: MediaPlayer, modifier: Modifier) {
    AndroidView(modifier = modifier, factory = { context ->
        TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                    val surface = Surface(texture)
                    try { player.setSurface(surface) } finally { surface.release() }
                }
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    runCatching { player.setSurface(null) }
                    return true
                }
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
            }
        }
    })
}

@Composable
private fun DraggableCaption(text: String, font: Int) {
    var x by rememberSaveable { mutableFloatStateOf(.5f) }
    var y by rememberSaveable { mutableFloatStateOf(.92f) }
    var frame by remember { mutableStateOf(IntSize.Zero) }
    var label by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().padding(8.dp).onSizeChanged { frame = it }) {
        if (text.isNotBlank()) {
            Text(text, color = Color.White, fontSize = font.sp, lineHeight = (font + 5).sp,
                maxLines = 4, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.offset {
                    IntOffset(((frame.width - label.width).coerceAtLeast(0) * x).roundToInt(),
                        ((frame.height - label.height).coerceAtLeast(0) * y).roundToInt())
                }.onSizeChanged { label = it }.pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val dx = frame.width - label.width
                        val dy = frame.height - label.height
                        if (dx > 0) x = (x + drag.x / dx).coerceIn(0f, 1f)
                        if (dy > 0) y = (y + drag.y / dy).coerceIn(0f, 1f)
                    }
                }.background(Color.Black.copy(alpha = .73f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}

@Composable
private fun CaptionBackdrop() {
    Canvas(Modifier.fillMaxSize().background(Brush.verticalGradient(
        listOf(Color(0xFF164866), Color(0xFF609DAB), Color(0xFFF6D3A2))))) {
        val w = size.width
        val h = size.height
        drawCircle(Color(0xFFFFE6AC), h * .13f, Offset(w * .64f, h * .42f))
        drawRect(Color(0xFF216C7E), topLeft = Offset(0f, h * .55f))
        for (i in 0..7) {
            val y = h * (.58f + i * .034f)
            val center = w * (.64f + if (i % 2 == 0) .015f else -.015f)
            val half = h * (.105f - i * .01f)
            drawLine(Color(0x88FFE0A2), Offset(center - half, y), Offset(center + half, y), 1.7.dp.toPx())
        }
        drawOval(Color(0xFF123E50), Offset(-w * .22f, h * .49f), androidx.compose.ui.geometry.Size(w * .64f, h * .31f))
        drawOval(Color(0xFF102F42), Offset(-w * .05f, h * .54f), androidx.compose.ui.geometry.Size(w * .36f, h * .12f))
    }
}
