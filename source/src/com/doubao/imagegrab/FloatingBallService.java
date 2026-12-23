package com.doubao.imagegrab;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * 悬浮收图前台服务（v1.10.0）：
 *  - 在其他浏览器上方显示可拖动、左右边缘吸附的 52dp 悬浮球，显示收图夹总数徽标（0 不显示数字）；
 *  - 只有用户点击悬浮球才启动可见的 CollectActivity 读取一次剪贴板，本服务不后台轮询剪贴板、不截屏、不读网页；
 *  - 常驻通知提供「打开收图夹」「关闭悬浮窗」两个动作；
 *  - 本 App 任一界面在前台时悬浮球自动隐藏，离开后恢复；
 *  - 关闭悬浮窗 / 用户撤销悬浮窗权限时移除球与通知。
 */
public class FloatingBallService extends Service {

    public static final String ACTION_START = "com.doubao.imagegrab.action.FLOATING_START";
    public static final String ACTION_STOP = "com.doubao.imagegrab.action.FLOATING_STOP";
    private static final String PREFS = "wig_floating";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_X = "x";
    private static final String KEY_Y = "y";
    private static final String CHANNEL_ID = "wig_floating";
    private static final int NOTIFY_ID = 4101;
    private static final int REQ_CONTENT = 9001;
    private static final int REQ_OPEN = 9002;
    private static final int REQ_STOP = 9003;

    private static volatile FloatingBallService instance;
    private static int ownActivityCount = 0;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private TextView ballView;
    private WindowManager.LayoutParams ballLp;
    private boolean viewAdded = false;
    private boolean foregroundReady = false;
    private CollectStore collectStore;
    private SharedPreferences prefs;
    private BroadcastReceiver collectReceiver;
    private long lastOpenAt = 0L;
    private int ballSizePx = 0;
    private int touchSlop = 0;
    private float downRawX, downRawY;
    private int downX, downY;
    private boolean dragging = false;

    public static synchronized void activityStarted(Context ctx) {
        ownActivityCount++;
        FloatingBallService s = instance;
        if (s != null) s.applyOwnVisibility();
    }

    public static synchronized void activityStopped(Context ctx) {
        ownActivityCount = Math.max(0, ownActivityCount - 1);
        FloatingBallService s = instance;
        if (s != null) s.applyOwnVisibility();
    }

    public static boolean isEnabledPref(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabledPref(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static boolean isRunning() {
        FloatingBallService s = instance;
        return s != null && s.foregroundReady && s.viewAdded;
    }

    public static boolean isServiceAlive() {
        FloatingBallService s = instance;
        return s != null && s.foregroundReady;
    }

    /** 由用户操作开启：记录期望状态并以前台服务启动。 */
    public static void start(Context ctx) {
        setEnabledPref(ctx, true);
        try {
            Intent i = new Intent(ctx, FloatingBallService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Throwable ignored) {
        }
    }

    /** 用户明确关闭：取消期望状态并移除球、通知和窗口。 */
    public static void stop(Context ctx) {
        setEnabledPref(ctx, false);
        try {
            ctx.stopService(new Intent(ctx, FloatingBallService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        collectStore = new CollectStore(this);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        Resources res = getResources();
        float density = res.getDisplayMetrics().density;
        ballSizePx = Math.round(52f * density);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        createChannel();
        startForegroundCompat(buildNotification(collectStore.count()));
        foregroundReady = true;
        registerCollectReceiver();
        if (Settings.canDrawOverlays(this)) {
            addBall();
        } else {
            setEnabledPref(this, false);
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            setEnabledPref(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            if (!Settings.canDrawOverlays(this)) {
                setEnabledPref(this, false);
                stopSelf();
                return START_NOT_STICKY;
            }
            if (!viewAdded) addBall();
            applyOwnVisibility();
            updateBadgeAndNotification();
            return START_NOT_STICKY;
        }
        // 非用户操作的异常重建：按本地期望状态与实际权限决定是否继续
        if (!isEnabledPref(this) || !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!viewAdded) addBall();
        applyOwnVisibility();
        updateBadgeAndNotification();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (collectReceiver != null) {
            try {
                unregisterReceiver(collectReceiver);
            } catch (Throwable ignored) {
            }
            collectReceiver = null;
        }
        removeBall();
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
            try {
                stopForeground(true);
            } catch (Throwable ignored2) {
            }
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_ID);
        } catch (Throwable ignored) {
        }
        if (collectStore != null) {
            collectStore.close();
            collectStore = null;
        }
        foregroundReady = false;
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "悬浮收图", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("在其他浏览器上方显示悬浮球，点一下读取一次剪贴板图片地址");
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        nm.createNotificationChannel(ch);
    }

    private void startForegroundCompat(Notification n) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFY_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFY_ID, n);
        }
    }

    private Notification buildNotification(int count) {
        Intent openCollect = new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_OPEN_COLLECT, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, REQ_CONTENT, openCollect, piFlags);
        PendingIntent openPi = PendingIntent.getActivity(this, REQ_OPEN, new Intent(openCollect), piFlags);
        Intent stopIntent = new Intent(this, FloatingBallService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, REQ_STOP, stopIntent, piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("悬浮收图已开启")
                .setContentText("点悬浮球读取剪贴板图片地址 · 收图夹 " + count + "/" + CollectStore.MAX_ITEMS + " 张")
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(0, "打开收图夹", openPi)
                .addAction(0, "关闭悬浮窗", stopPi);
        return b.build();
    }

    private void updateNotification(int count) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFY_ID, buildNotification(count));
        } catch (Throwable ignored) {
        }
    }

    private void registerCollectReceiver() {
        collectReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                updateBadgeAndNotification();
            }
        };
        IntentFilter f = new IntentFilter(CollectStore.ACTION_CHANGED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(collectReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(collectReceiver, f);
            }
        } catch (Throwable ignored) {
            collectReceiver = null;
        }
    }

    private void addBall() {
        if (viewAdded || wm == null) return;
        ballView = new TextView(this);
        ballView.setGravity(Gravity.CENTER);
        ballView.setTextColor(Color.WHITE);
        ballView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        ballView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xEE0A84FF);
        bg.setStroke(Math.max(1, dp(1)), 0xFFFFFFFF);
        ballView.setBackground(bg);
        ballView.setElevation(dp(6));
        ballView.setAlpha(0.96f);
        ballView.setContentDescription("悬浮收图");
        ballView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        downX = ballLp.x;
                        downY = ballLp.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (!dragging && Math.hypot(dx, dy) > touchSlop) dragging = true;
                        if (dragging) {
                            int[] wh = screenSize();
                            int nx = clamp(Math.round(downX + dx), 0, Math.max(0, wh[0] - ballSizePx));
                            int ny = clamp(Math.round(downY + dy), 0, Math.max(0, wh[1] - ballSizePx));
                            moveBallTo(nx, ny);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        boolean wasDrag = dragging;
                        dragging = false;
                        if (!wasDrag && event.getActionMasked() == MotionEvent.ACTION_UP) {
                            onBallClicked();
                        } else if (wasDrag) {
                            snapAndSave();
                        }
                        return true;
                    }
                }
                return false;
            }
        });

        int[] wh = screenSize();
        int margin = dp(4);
        int sx = prefs.getInt(KEY_X, Integer.MIN_VALUE);
        int sy = prefs.getInt(KEY_Y, Integer.MIN_VALUE);
        if (sx == Integer.MIN_VALUE) sx = wh[0] - ballSizePx - margin;
        if (sy == Integer.MIN_VALUE) sy = Math.round(wh[1] * 0.34f);
        sx = clamp(sx, 0, Math.max(0, wh[0] - ballSizePx));
        sy = clamp(sy, 0, Math.max(0, wh[1] - ballSizePx));

        ballLp = new WindowManager.LayoutParams(
                ballSizePx, ballSizePx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        ballLp.gravity = Gravity.TOP | Gravity.START;
        ballLp.x = sx;
        ballLp.y = sy;
        try {
            wm.addView(ballView, ballLp);
            viewAdded = true;
        } catch (Throwable t) {
            viewAdded = false;
            ballView = null;
            setEnabledPref(this, false);
            stopSelf();
            return;
        }
        applyOwnVisibility();
        updateBadgeAndNotification();
    }

    private void removeBall() {
        if (viewAdded && ballView != null && wm != null) {
            try {
                wm.removeView(ballView);
            } catch (Throwable ignored) {
            }
        }
        viewAdded = false;
        ballView = null;
    }

    private void moveBallTo(int x, int y) {
        if (!viewAdded || ballView == null) return;
        ballLp.x = x;
        ballLp.y = y;
        try {
            wm.updateViewLayout(ballView, ballLp);
        } catch (Throwable ignored) {
        }
    }

    private void snapAndSave() {
        if (!viewAdded || ballView == null) return;
        int[] wh = screenSize();
        int margin = dp(4);
        int left = margin;
        int right = Math.max(left, wh[0] - ballSizePx - margin);
        int targetX = (ballLp.x + ballSizePx / 2) < wh[0] / 2 ? left : right;
        int targetY = clamp(ballLp.y, 0, Math.max(0, wh[1] - ballSizePx));
        moveBallTo(targetX, targetY);
        prefs.edit().putInt(KEY_X, targetX).putInt(KEY_Y, targetY).apply();
    }

    private void onBallClicked() {
        long now = System.currentTimeMillis();
        if (now - lastOpenAt < 700L) return;
        lastOpenAt = now;
        try {
            Intent i = new Intent(this, CollectActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    private void applyOwnVisibility() {
        if (ballView == null) return;
        ballView.setVisibility(ownActivityCount > 0 ? View.GONE : View.VISIBLE);
    }

    private void updateBadgeAndNotification() {
        int count = 1;
        try {
            count = collectStore == null ? 0 : collectStore.count();
        } catch (Throwable ignored) {
        }
        if (ballView != null) {
            ballView.setText(count > 0 ? String.valueOf(count) : "");
            ballView.setContentDescription(count > 0 ? "悬浮收图，收图夹共 " + count + " 张" : "悬浮收图");
        }
        updateNotification(count);
    }

    private int[] screenSize() {
        Point p = new Point();
        try {
            if (wm != null && wm.getDefaultDisplay() != null) {
                wm.getDefaultDisplay().getRealSize(p);
            }
        } catch (Throwable ignored) {
        }
        if (p.x <= 0 || p.y <= 0) {
            p.x = getResources().getDisplayMetrics().widthPixels;
            p.y = getResources().getDisplayMetrics().heightPixels;
        }
        return new int[]{p.x, p.y};
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}