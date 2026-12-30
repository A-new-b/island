package app.island.mobile;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.IBinder;
import android.provider.Settings;
import android.view.*;
import android.widget.ImageButton;

public class ReturnService extends Service {
    private WindowManager wm;
    private ImageButton bubble;
    private final String channel = "island-return";

    private Intent home() {
        return new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                      | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent command, int flags, int id) {
        if ("dismiss".equals(command.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(channel, "悬浮返回",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent show = PendingIntent.getActivity(this, 0, home(), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent close = PendingIntent.getService(this, 1,
                new Intent(this, ReturnService.class).setAction("dismiss"), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_menu_revert)
            .setContentTitle("返回孤岛")
            .setContentText("点悬浮球返回 · 拖动移位 · 长按关闭")
            .setContentIntent(show)
            .addAction(new Notification.Action.Builder(null, "收起悬浮球", close).build())
            .setOngoing(true).build();
        startForeground(31, notification);
        if (!Settings.canDrawOverlays(this)) stopSelf();
        else if (bubble == null) attachButton();
        return START_NOT_STICKY;
    }

    private void attachButton() {
        wm = getSystemService(WindowManager.class);
        int size = Math.round(getResources().getDisplayMetrics().density * 54);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = getResources().getDisplayMetrics().widthPixels - size - size/4;
        p.y = getResources().getDisplayMetrics().heightPixels / 3;
        bubble = new ImageButton(this);
        GradientDrawable frame = new GradientDrawable();
        frame.setShape(GradientDrawable.OVAL);
        frame.setColor(Color.WHITE);
        bubble.setBackground(frame);
        bubble.setPadding(size/18, size/18, size/18, size/18);
        bubble.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        bubble.setImageResource(getApplicationInfo().icon);
        bubble.setContentDescription("返回孤岛，长按关闭");
        bubble.setOnClickListener(v -> startActivity(home()));
        bubble.setOnLongClickListener(v -> { stopSelf(); return true; });
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        bubble.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int x, y;
            boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        x = p.x; y = p.y;
                        dragging = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - downX);
                        int dy = Math.round(e.getRawY() - downY);
                        if (dragging || Math.hypot(dx, dy) > slop) {
                            dragging = true;
                            v.cancelLongPress();
                            v.setPressed(false);
                            android.util.DisplayMetrics m = getResources().getDisplayMetrics();
                            p.x = Math.max(0, Math.min(m.widthPixels - size, x+dx));
                            p.y = Math.max(0, Math.min(m.heightPixels - size, y+dy));
                            wm.updateViewLayout(v, p);
                            return true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        return dragging;
                }
                return false;
            }
        });
        try {
            wm.addView(bubble, p);
        } catch (WindowManager.BadTokenException | SecurityException denied) {
            stopSelf();
        }
    }

    @Override public void onDestroy() {
        if (bubble != null && bubble.isAttachedToWindow()) wm.removeViewImmediate(bubble);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
