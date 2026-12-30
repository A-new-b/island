package app.island.plus

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt

/** One user-initiated trip. No tracking of the foreground app, media playback or page contents. */
class IslandOverlayService : Service() {
    companion object {
        private const val EXTRA_GULL = "gull"
        private const val EXTRA_TRIP = "trip"
        private const val STOP = "app.island.plus.STOP_OVERLAY"
        private const val CHANNEL = "island_return"
        private const val NOTICE = 7101
        private const val MAX_TRIP_MS = 2 * 60 * 60 * 1000L

        // Activity and service share the app's main thread. A failed VIEW can cancel the trip
        // before onStartCommand. Always promote a queued FGS before immediately retiring it.
        private var serial = 0L
        private var pending = 0L
        private var requested = 0L
        private val handoff = Handler(Looper.getMainLooper())
        private var pendingFavorite: OverlayFavorite? = null
        private val expire = Runnable { pendingFavorite = null }

        internal fun begin(context: Context, gull: Boolean, favorite: OverlayFavorite? = null) {
            if (!Settings.canDrawOverlays(context)) return
            val token = ++serial
            val command = Intent(context, IslandOverlayService::class.java)
                .putExtra(EXTRA_TRIP, token).putExtra(EXTRA_GULL, gull)
            if (context.startForegroundService(command) != null) {
                requested = token
                pending = token
                // Only the trip number crosses Binder. A lost start must not retain the owner.
                handoff.removeCallbacks(expire)
                pendingFavorite = favorite
                if (favorite != null) handoff.postDelayed(expire, 10_000)
            }
        }

        fun end(context: Context) {
            requested = 0L
            handoff.removeCallbacks(expire)
            pendingFavorite = null
            if (pending == 0L) {
                val stop = Intent(context, IslandOverlayService::class.java)
                context.stopService(stop)
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var window: FrameLayout? = null
    private var windows: WindowManager? = null
    private var watching = false
    private var rightEdge = true
    private var heightFraction = .42f
    private var gull = false
    private var activeTrip = 0L
    private var favorite: OverlayFavorite? = null
    private var star: TextView? = null
    private val permissionChange = AppOpsManager.OnOpChangedListener { _, _ ->
        main.post { if (watching && !Settings.canDrawOverlays(this)) stopSelf() }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val trip = intent.getLongExtra(EXTRA_TRIP, -1L)
        val binding = if (pending == trip) {
            pending = 0L
            handoff.removeCallbacks(expire)
            pendingFavorite.also { pendingFavorite = null }
        } else null
        gull = intent.getBooleanExtra(EXTRA_GULL, false)
        try {
            val notice = notification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTICE, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTICE, notice)
            }
            if (trip != requested || !Settings.canDrawOverlays(this)) {
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
            if (!watching) {
                (getSystemService(APP_OPS_SERVICE) as AppOpsManager).startWatchingMode(
                    AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionChange)
                watching = true
            }
            main.removeCallbacksAndMessages(null)
            main.postDelayed({ stopSelf() }, MAX_TRIP_MS)
            activeTrip = trip
            favorite = binding
            attach()
        } catch (_: RuntimeException) {
            // Users may revoke access between the check and addView; OEMs can reject the FGS too.
            unavailable()
        }
        return START_NOT_STICKY
    }

    private fun returnIntent() = Intent(this, MainActivity::class.java)
        .setAction(Outbound.ACTION_RETURN)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun notification(): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, "外出时返回孤岛", NotificationManager.IMPORTANCE_LOW))
        val back = PendingIntent.getActivity(this, 1, returnIntent(), PendingIntent.FLAG_IMMUTABLE)
        val close = PendingIntent.getService(this, 2,
            Intent(this, IslandOverlayService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_island_return)
            .setContentTitle(if (gull) "远航海鸥 · 点此回岛" else "守塔猫 · 点此回岛")
            .setContentText("回到刚才的卡片，也可关闭本次悬浮窗")
            .setContentIntent(back)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(null, "关闭悬浮窗", close).build())
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    private fun backToIsland() {
        // Keep the button until MainActivity has really resumed. Some OEMs silently block this launch.
        try {
            startActivity(returnIntent())
            main.postDelayed({
                if (window != null) hint("若未能回岛，请切换最近任务或检查后台弹出权限")
            }, 2200)
        } catch (_: RuntimeException) {
            hint("请通过最近任务回岛，或检查后台弹出权限")
        }
    }

    private fun hint(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun unavailable() {
        hint("悬浮窗不可用，可通过最近任务回岛")
        stopSelf()
    }

    private fun overlayContext(): Context {
        if (Build.VERSION.SDK_INT < 30) return this
        val display = (getSystemService(DISPLAY_SERVICE) as DisplayManager)
            .getDisplay(Display.DEFAULT_DISPLAY) ?: error("Display unavailable")
        return createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }

    private fun circle(fill: Int, border: Int, stroke: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        setStroke(stroke, border)
    }

    @Suppress("DEPRECATION")
    private fun attach() {
        detach()
        val context = overlayContext()
        val wm = context.getSystemService(WINDOW_SERVICE) as WindowManager
        val density = context.resources.displayMetrics.density
        fun dp(n: Int) = (density * n).roundToInt()
        val frame = FrameLayout(context)
        val button = favorite?.star(context) { window === frame && activeTrip == requested }
        star = button
        // Keep the original 68 × 80 dp pet and close targets together at the screen edge.
        val partner = if (button == null) frame else FrameLayout(context)
        val pet = ImageView(context).apply {
            setImageResource(if (gull) R.drawable.pet_gull else R.drawable.pet_cat)
            contentDescription = if (gull) "远航海鸥，点击回到孤岛" else "守塔猫，点击回到孤岛"
            background = circle(if (gull) 0xFFEEF7FF.toInt() else 0xFFFFF9E8.toInt(), Color.WHITE, dp(2))
            elevation = dp(3).toFloat()
            setOnClickListener { backToIsland() }
        }
        val close = TextView(context).apply {
            text = "×"
            textSize = 18f
            includeFontPadding = false
            gravity = Gravity.CENTER
            contentDescription = "关闭本次悬浮窗"
            setTextColor(Color.WHITE)
            background = circle(0xEB213F43.toInt(), Color.WHITE, dp(1))
            elevation = dp(4).toFloat()
            setOnClickListener { stopSelf() }
        }
        partner.addView(pet, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        partner.addView(close, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END))
        partner.post {
            // Expand the small cross into the otherwise empty area around it.
            val target = Rect()
            close.getHitRect(target)
            target.inset(-dp(9), -dp(5))
            partner.touchDelegate = TouchDelegate(target, close)
        }

        fun edge(right: Boolean) = Gravity.getAbsoluteGravity(
            if (right) Gravity.END else Gravity.START, View.LAYOUT_DIRECTION_LTR)
        fun align() {
            if (button == null) return
            partner.layoutParams = FrameLayout.LayoutParams(dp(68), dp(80), edge(rightEdge))
            button.layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), edge(!rightEdge) or Gravity.BOTTOM)
                .apply { bottomMargin = dp(6) }
        }
        if (button != null) {
            button.background = circle(0xEB213F43.toInt(), Color.WHITE, dp(1))
            frame.addView(partner)
            frame.addView(button)
            align()
        }
        val width = dp(68) + if (button == null) 0 else dp(46)
        val params = WindowManager.LayoutParams(width, dp(80),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply {
            // WindowManager positions use physical coordinates, just like rawX and rawY below.
            gravity = Gravity.TOP or Gravity.getAbsoluteGravity(Gravity.START, android.view.View.LAYOUT_DIRECTION_LTR)
            title = "孤岛返回伙伴"
        }
        val safe = if (Build.VERSION.SDK_INT >= 30) {
            // Use screen coordinates; clamp against stable bars even while the player is immersive.
            params.setFitInsetsTypes(0)
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            val metrics = wm.currentWindowMetrics
            val inset = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            Rect(inset.left, inset.top, metrics.bounds.width() - inset.right, metrics.bounds.height() - inset.bottom)
        } else {
            val size = Point()
            wm.defaultDisplay.getSize(size)
            Rect(0, dp(24), size.x, size.y - dp(24))
        }
        val minX = safe.left
        val maxX = (safe.right - params.width).coerceAtLeast(minX)
        val minY = safe.top + dp(4)
        val maxY = (safe.bottom - params.height - dp(4)).coerceAtLeast(minY)
        params.x = if (rightEdge) maxX else minX
        params.y = minY + ((maxY - minY) * heightFraction).roundToInt()

        fun move(x: Int, y: Int) {
            if (frame !== window) return
            params.x = x.coerceIn(minX, maxX)
            params.y = y.coerceIn(minY, maxY)
            try {
                wm.updateViewLayout(frame, params)
            } catch (_: RuntimeException) {
                stopSelf()
            }
        }

        val threshold = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var originX = 0
        var originY = 0
        var dragging = false
        // The unmodified framework ImageView has a real click listener. ACTION_UP calls performClick below.
        @Suppress("ClickableViewAccessibility")
        pet.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    originX = params.x
                    originY = params.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startX).roundToInt()
                    val dy = (event.rawY - startY).roundToInt()
                    if (abs(dx) > threshold || abs(dy) > threshold) dragging = true
                    if (dragging) move(originX + dx, originY + dy)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        rightEdge = params.x >= (maxX + minX) / 2
                        align()
                        heightFraction = (params.y - minY).toFloat() / (maxY - minY).coerceAtLeast(1)
                        move(if (rightEdge) maxX else minX, params.y)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        view.performClick()
                    }
                }
            }
            true
        }
        wm.addView(frame, params)
        windows = wm
        window = frame
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (window != null) {
            try { attach() } catch (_: RuntimeException) { unavailable() }
        }
    }

    private fun detach() {
        star?.setOnClickListener(null)
        star = null
        val old = window ?: return
        window = null
        try { windows?.removeViewImmediate(old) } catch (_: IllegalArgumentException) { /* Already detached. */ }
        windows = null
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        favorite = null
        detach()
        if (watching) {
            watching = false
            (getSystemService(APP_OPS_SERVICE) as AppOpsManager).stopWatchingMode(permissionChange)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
