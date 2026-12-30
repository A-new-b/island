package app.island.plus

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Single-process handoff. Neither the projection grant nor the API key enters a service intent. */
internal class LiveCaptionService : Service() {
    private class Ticket(
        val id: Long, val resultCode: Int, val data: Intent, val uid: Int,
        val key: String, val target: String, val charge: RequestCharge,
        val ready: () -> Unit, val end: (String, List<CaptionCue>) -> Unit,
        val favorite: OverlayFavorite?
    )

    companion object {
        private const val CHANNEL = "island_live_captions"
        private const val STOP = "app.island.plus.STOP_CAPTIONS"
        private const val DONE = "实时字幕已停止"
        private const val LIMIT = 600_000L
        private val main = Handler(Looper.getMainLooper())
        private var serial = 0L
        private var pending: Ticket? = null
        private var active: WeakReference<LiveCaptionService>? = null
        private val expiry = Runnable { discard("实时字幕启动超时，请重新授权") }

        private fun discard(reason: String) {
            main.removeCallbacks(expiry)
            val ticket = pending ?: return
            pending = null
            ticket.end(reason, emptyList())
        }

        @MainThread
        fun start(
            activity: Activity, resultCode: Int, data: Intent, uid: Int, key: String,
            target: String, charge: RequestCharge, onReady: () -> Unit,
            onEnd: (String, List<CaptionCue>) -> Unit, favorite: OverlayFavorite? = null
        ) {
            if (Build.VERSION.SDK_INT < 29) return onEnd("实时字幕需要 Android 10 或以上版本", emptyList())
            if (pending != null || active?.get() != null) return onEnd("实时字幕已经开启", emptyList())
            if (resultCode != Activity.RESULT_OK || activity.isFinishing || activity.isDestroyed) {
                return onEnd("未获得本次播放音频授权", emptyList())
            }
            val id = ++serial
            pending = Ticket(id, resultCode, data, uid, key, target, charge, onReady, onEnd, favorite)
            main.postDelayed(expiry, 10_000)
            try {
                val request = Intent(activity, LiveCaptionService::class.java).putExtra("ticket", id)
                if (activity.startForegroundService(request) == null) discard("未能启动实时字幕")
            } catch (_: RuntimeException) {
                discard("请从孤岛前台重新授权并启动字幕")
            }
        }

        @MainThread
        @Suppress("UNUSED_PARAMETER")
        fun stop(context: Context) {
            active?.get()?.finish(DONE) ?: discard(DONE)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ready: (() -> Unit)? = null
    private var favorite: OverlayFavorite? = null
    private var end: ((String, List<CaptionCue>) -> Unit)? = null
    private var projection: MediaProjection? = null
    private var began = 0L
    private val firstSeen = mutableMapOf<String, Long>()
    private val cues = mutableMapOf<String, CaptionCue>()
    private val bar = CaptionBar(this, { finish(DONE) }, {
        // Only the user's explicit return button can bring the activity forward here.
        try {
            startActivity(back())
        } catch (_: RuntimeException) {
            Toast.makeText(this, "请通过最近任务回岛", Toast.LENGTH_LONG).show()
        } finally {
            finish(DONE)
        }
    })
    private val revoked = object : MediaProjection.Callback() {
        override fun onStop() = finish("系统已停止播放音频授权")
    }
    private val lock = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = finish("已息屏，实时字幕已停止")
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || intent == null || Build.VERSION.SDK_INT < 29) {
            if (end != null) finish(DONE) else stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (end != null) return START_NOT_STICKY
        val ticket = pending?.takeIf { it.id == intent.getLongExtra("ticket", -1L) }
        if (ticket != null) {
            pending = null
            main.removeCallbacks(expiry)
            active = WeakReference(this)
            end = ticket.end
        }
        try {
            // Even a cancelled, queued foreground-service start must be acknowledged.
            startForeground(7102, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            if (ticket == null) stopSelfResult(startId) else begin(ticket)
        } catch (_: RuntimeException) {
            if (ticket == null) stopSelfResult(startId) else finish("无法开启实时字幕，请检查悬浮窗和音频授权")
        }
        return START_NOT_STICKY
    }

    private fun permitted() = Settings.canDrawOverlays(this) &&
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
        !(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    @RequiresApi(29)
    private fun begin(ticket: Ticket) {
        check(permitted())
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val grant = checkNotNull(manager.getMediaProjection(ticket.resultCode, ticket.data))
        projection = grant
        grant.registerCallback(revoked, main)
        ContextCompat.registerReceiver(this, lock, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        began = SystemClock.elapsedRealtime()
        ready = ticket.ready
        favorite = ticket.favorite
        bar.attach(favorite)
        scope.launch {
            delay(LIMIT)
            finish("本次实时字幕已满 10 分钟")
        }
        scope.launch {
            while (true) {
                delay(1000)
                if (!runCatching { permitted() }.getOrDefault(false)) {
                    finish("设备已锁定或权限已关闭，实时字幕已停止")
                    break
                }
            }
        }
        stream(grant, ticket.uid, ticket.key, ticket.target, ticket.charge)
    }

    @RequiresApi(29)
    private fun stream(grant: MediaProjection, uid: Int, key: String, target: String, charge: RequestCharge) {
        scope.launch {
            val raw = Channel<ByteArray>(1, onUndeliveredElement = { it.fill(0) })
            val audio = Channel<ByteArray>(150, onUndeliveredElement = { it.fill(0) })
            try {
                coroutineScope {
                    launch(Dispatchers.IO) {
                        // Silence before playback is handled by capture, not a network timeout.
                        audio.send(raw.receive())
                        launch { for (frame in raw) audio.send(frame) }
                        LiveTranslate().stream(key, target, charge, audio) { line ->
                            scope.launch { if (end != null) accept(line) }
                        }
                    }
                    PlaybackAudio.capture(this@LiveCaptionService, grant, uid, raw) {
                        check(permitted())
                        // Release the launch callback immediately. Failed launches call stop synchronously.
                        val launchWork = checkNotNull(ready)
                        ready = null
                        launchWork()
                        if (end != null) bar.opened()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val text = e.message.orEmpty()
                val reason = text.takeIf { it.length <= 100 && it.any { c -> c in '一'..'龥' } &&
                    !PrivateText.suspect(it, key) && '\n' !in it && "://" !in it }
                finish(reason ?: "实时字幕已中断，请检查播放声音、权限和网络")
            } finally {
                raw.cancel()
                audio.cancel()
            }
        }
    }

    private fun accept(line: LiveLine) {
        val now = SystemClock.elapsedRealtime() - began
        val first = firstSeen.getOrPut(line.id) { now }
        bar.show(line.original, line.translation)
        if (!line.final) return
        firstSeen.remove(line.id)
        if (line.original.isBlank() && line.translation.isBlank()) return
        // The source app's seek position is unavailable. Times are relative to this session.
        cues[line.id] = CaptionCue(first, maxOf(now, first + 1),
            line.original.take(CaptionFile.MAX_CUE_CHARS), line.translation.take(CaptionFile.MAX_CUE_CHARS * 2))
        if (cues.size >= CaptionFile.MAX_CUES) finish("已达到本次字幕条数上限")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (end != null) runCatching { bar.attach(favorite) }.onFailure { finish("悬浮字幕栏不可用") }
    }

    private fun finish(reason: String) {
        val callback = end ?: return
        end = null
        ready = null
        favorite = null
        active = null
        scope.cancel()
        runCatching { unregisterReceiver(lock) }
        projection?.let {
            runCatching { it.unregisterCallback(revoked) }
            runCatching { it.stop() }
        }
        projection = null
        bar.detach()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        val result = cues.values.sortedBy { it.startMs }
        cues.clear()
        firstSeen.clear()
        callback(reason, result)
    }

    override fun onDestroy() {
        finish(DONE)
        super.onDestroy()
    }

    private fun back() = Intent(this, MainActivity::class.java).setAction(Outbound.ACTION_RETURN)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun notification(): Notification {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL, "实时字幕", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 4, Intent(this, LiveCaptionService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_island_return)
            .setContentTitle("孤岛 · 实时字幕")
            .setContentText("正在接收所选应用的播放音频，点此回岛")
            .setContentIntent(PendingIntent.getActivity(this, 3, back(), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "停止字幕", stop).build())
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }.build()
    }
}

private class CaptionBar(
    private val service: Service, private val close: () -> Unit, private val back: () -> Unit
) {
    private var frame: LinearLayout? = null
    private var windows: WindowManager? = null
    private var star: TextView? = null
    private var workOpened = false
    private lateinit var original: TextView
    private lateinit var translation: TextView
    private var size = 18f
    private var x = .5f
    private var y = .84f

    fun show(source: String, target: String) {
        original.text = source
        translation.text = target.ifBlank { "翻译中…" }
    }

    fun opened() {
        workOpened = true
        star?.visibility = View.VISIBLE
    }

    fun detach() {
        star?.setOnClickListener(null)
        star = null
        frame?.let { runCatching { windows?.removeViewImmediate(it) } }
        frame = null
        windows = null
    }

    @Suppress("DEPRECATION")
    @SuppressLint("ClickableViewAccessibility")
    fun attach(favorite: OverlayFavorite?) {
        val source = frame?.let { original.text } ?: "请在原应用播放视频"
        val target = frame?.let { translation.text } ?: "等待播放音频…"
        detach()
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val context = if (Build.VERSION.SDK_INT >= 30) {
            val screen = (service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplay(Display.DEFAULT_DISPLAY) ?: error("No display")
            service.createDisplayContext(screen).createWindowContext(type, null)
        } else service
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        fun dp(n: Int) = (context.resources.displayMetrics.density * n).roundToInt()
        val params = WindowManager.LayoutParams(0, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.getAbsoluteGravity(Gravity.START, View.LAYOUT_DIRECTION_LTR)
            title = "孤岛实时字幕"
        }
        val bounds = if (Build.VERSION.SDK_INT >= 30) {
            params.setFitInsetsTypes(0)
            val metrics = wm.currentWindowMetrics
            val pad = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            Rect(pad.left, pad.top, metrics.bounds.width() - pad.right, metrics.bounds.height() - pad.bottom)
        } else {
            val screen = Point()
            wm.defaultDisplay.getSize(screen)
            Rect(0, 0, screen.x, screen.y)
        }
        params.width = minOf(dp(480), bounds.width() * 9 / 10)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xEB102A31.toInt())
            }
        }
        val controls = LinearLayout(context)
        root.addView(controls)
        fun label(text: CharSequence, color: Int) = TextView(context).apply {
            this.text = text
            setTextColor(color)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        original = label(source, Color.WHITE)
        translation = label(target, 0xFF9DF2DA.toInt())
        // Place the star beside the captions so all five toolbar hit targets stay unchanged.
        val textArea = if (favorite == null) root else {
            val body = LinearLayout(context)
            val captions = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            body.addView(captions, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val button = favorite.star(context) { workOpened && frame === root }
            button.visibility = if (workOpened) View.VISIBLE else View.INVISIBLE
            star = button
            body.addView(button, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                gravity = Gravity.CENTER_VERTICAL
            })
            root.addView(body)
            captions
        }
        textArea.addView(original)
        textArea.addView(translation)
        fun position() {
            root.measure(View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            params.x = bounds.left + (x * (bounds.width() - params.width)).roundToInt()
            params.y = bounds.top + (y * (bounds.height() - root.measuredHeight).coerceAtLeast(0)).roundToInt()
            if (frame === root) runCatching { wm.updateViewLayout(root, params) }.onFailure { close() }
        }
        fun resize(delta: Float) {
            size = (size + delta).coerceIn(14f, 26f)
            original.textSize = size - 2f
            translation.textSize = size
            val lines = if (bounds.height() > dp(250)) 2 else 1
            original.setLines(lines)
            translation.setLines(lines)
            position()
        }
        fun control(title: String, description: String, action: (() -> Unit)? = null) {
            val item = label(title, 0xFFB4E9EF.toInt()).apply {
                contentDescription = description
                textSize = 14f
                if (action != null) setOnClickListener { action() }
            }
            controls.addView(item, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        control("⠿ 拖动", "拖动字幕栏")
        control("A−", "减小字幕字号") { resize(-2f) }
        control("A+", "增大字幕字号") { resize(2f) }
        control("回岛", "停止字幕并回岛", back)
        control("关闭", "停止实时字幕", close)
        var downX = 0f
        var downY = 0f
        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX - params.x
                    downY = event.rawY - params.y
                }
                MotionEvent.ACTION_MOVE -> {
                    x = ((event.rawX - downX - bounds.left) / maxOf(1, bounds.width() - params.width)).coerceIn(0f, 1f)
                    y = ((event.rawY - downY - bounds.top) / maxOf(1, bounds.height() - root.height)).coerceIn(0f, 1f)
                    position()
                }
            }
            true
        }
        resize(0f)
        wm.addView(root, params)
        frame = root
        windows = wm
    }
}
