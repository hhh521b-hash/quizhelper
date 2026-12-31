package com.study.quizhelper;

import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 前台服务：承载悬浮窗、维持截屏会话。
 * 手动模式：点「识别」截一帧。
 * 自动监控：本地低分辨率取帧做画面差分，一旦画面变化后稳定下来就自动识别一次。
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.study.quizhelper.action.START";
    public static final String ACTION_STOP = "com.study.quizhelper.action.STOP";
    public static final String EXTRA_CODE = "code";
    public static final String EXTRA_DATA = "data";

    private static final int NOTIF_ID = 1001;

    /** 画面变化判定：抽样后灰度差超过 12 的像素占比达到 4.5% 视为翻页/切题 */
    private static final double CHANGE_RATIO = 0.045;
    private static final int PIXEL_DELTA = 12;
    /** 画面停稳多久才认为可以识别（v1.38 基线 350ms，保持） */
    private static final long STABLE_MS = 350;
    /** 轮询间隔：提速 550 → 350ms，更快发现画面变化 */
    private static final long TICK_MS = 350;
    /** 两次识别的最小间隔：650 → 500ms，更快触发识别 */
    private static final long MIN_TRIGGER_GAP_MS = 500;
    /** 60 秒内最多自动识别多少次，超过就歇一会儿 */
    private static final int MAX_TRIGGERS_PER_WINDOW = 24;
    private static final long WINDOW_MS = 60000;
    private static final long PAUSE_MS = 5000;
    /** 兜底识别间隔：5000 → 4000ms，更快补识别 */
    private static final long FALLBACK_INTERVAL_MS = 4000;
    private static final long SEQ_FALLBACK_INTERVAL_MS = 3000;
    /** 隐藏悬浮窗后的抓帧等待（v1.38 基线） */
    private static final long HIDE_PANEL_DELAY_MS = 180;
    /** 成功识别后的冷却时间：800 → 600ms，防抖但更快 */
    private static final long IDENTIFY_COOLDOWN_MS = 600;
    /** 未自定义框选区域时的默认题目区（归一化 0~1），避开底部选项与系统导航 */
    private static final float[] DEFAULT_REGION = {0.03f, 0.06f, 0.97f, 0.62f};

    public static volatile boolean running = false;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final AiClient ai = new AiClient();

    private WindowManager wm;
    private View panel;
    private WindowManager.LayoutParams lp;

    private TextView tvTitle;
    private TextView tvStatus;
    private TextView tvQuestion;
    private TextView tvAnswer;
    private TextView tvNote;
    private LinearLayout optionBar;
    private TextView tvOptA;
    private TextView tvOptB;
    private TextView tvOptC;
    private TextView tvOptD;
    private LinearLayout bodyBox;
    private TextView btnFold;
    private TextView btnClose;
    private TextView btnTypeAuto;
    private TextView btnTypeLock;
    private String lastQuestion = "";
    private SelectionOverlay selection;
    private MediaProjection projection;
    private ScreenCapture capture;
    private Prefs prefs;

    private volatile boolean busy = false;
    private boolean shuttingDown = false;
    private volatile long lastActiveMs = System.currentTimeMillis();
    /** 十分钟没动过就自动断开屏幕共享，避免一直挂在系统状态栏 */
    private static final long IDLE_LIMIT_MS = 10 * 60 * 1000;

    private final Runnable idleRunnable = new Runnable() {
        @Override
        public void run() {
            if (shuttingDown) {
                return;
            }
            if (!busy && !autoOn && System.currentTimeMillis() - lastActiveMs > IDLE_LIMIT_MS) {
                setStatus("十分钟没操作，已自动断开屏幕共享");
                shutdown();
                return;
            }
            main.postDelayed(this, 20000);
        }
    };

    private long lastChangeMs = 0;
    private boolean dirtyFrame = false;
    private long lastTriggerMs = 0;
    private long lastIdentifyMs = 0;
    private long windowStart = 0;
    private int triggerCount = 0;
    private long pauseUntil = 0;
    private int[] prevGray;
    private volatile boolean autoOn = false;  // 自动识别开关，由悬浮窗按钮控制（工作线程也会读）
    private boolean resumeAutoAfterRegion = false;  // 框选前若开着自动识别，选完后自动恢复
    private String lastAutoQuestion = "";  // 自动识别题干指纹去重
    private TextView btnAutoScan;
    private TextView btnSeq;
    private volatile boolean seqMode = false;  // 按题号顺序识别（1→2→3…）
    private int expectedNo = 1;            // 下一道期待的题号
    private int lastFoundNo = 0;           // 最近一次确认过的题号
    private long seqHoldUntil = 0;         // 手动指定起点后的缓和期截止时刻
    private int pendingFoundNo = -1;       // 本次识别读到的题号（确认命中后才提交推进）
    private String seqWaitNote = "";       // 题号未推进时的原因（状态栏显示）
    private int retryAllowance = 0;        // 允许对同一屏重读一次（题干质量不合格时）
    private String retryFp = "";           // 已允许重读过的指纹，避免无限重试
    private int noTextStreak = 0;          // 连续「这一屏没读到题目」次数，第 2 次起停止兜底轮询
    private static final String FP_NONE = "__notext__";  // 无题屏指纹标记，阻止静止空屏反复调 OCR
    private long ocrStartMs = 0;           // 单次 OCR 耗时起点
    private String lastBankQ = "";         // 最近一次命中的题库原题（答错拉黑用）
    private boolean lastFromBank = false;  // 最近答案是否来自题库
    private TextView tvDebug;              // 调试条
    private boolean dbgOn = false;         // 调试条开关（长按标题切换）
    private String dbgLine = "";           // 调试条缓存
    private final Runnable seqHoldRunnable = new Runnable() {
        @Override
        public void run() {
            seqHoldUntil = 0;
            updateSeqButton();
            if (autoOn && !shuttingDown) {
                setStatus("缓冲结束 · 等待第 " + expectedNo + " 题");
                prevGray = null;
                lastTriggerMs = 0;
                scheduleTick(350);
            }
        }
    };
    // 自动模式下面板位置备份
    private int savedX;
    private int savedY;
    private int savedWidth;
    private boolean autoLayoutApplied = false;

    private final Runnable autoRunnable = new Runnable() {
        @Override
        public void run() {
            if (!autoOn || busy || shuttingDown || capture == null) {
                return;
            }
            if (seqMode && System.currentTimeMillis() < seqHoldUntil) {
                scheduleTick(350);
                return;
            }
            grabAndJudge();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        prefs = new Prefs(this);
        seqMode = prefs.getBoolean("seq_mode", true);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        Diag.init(getFilesDir());
        String ver = "unknown";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        Diag.log("boot", "ver=" + ver + " seqMode=" + seqMode);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            shutdown();
            return START_NOT_STICKY;
        }

        // 启动前校验关键配置，缺失时提示用户去配置页，避免运行时模糊报错
        String cfgErr = prefs.validateConfig();
        if (cfgErr != null && cfgErr.length() > 0) {
            setStatus(cfgErr + " · 点右上角齿轮进入配置页");
            showPanel();
            return START_NOT_STICKY;
        }

        startForegroundSafe();

        if (projection == null && intent != null) {
            int code = intent.getIntExtra(EXTRA_CODE, 0);
            Intent data;
            try {
                data = intent.getParcelableExtra(EXTRA_DATA);
            } catch (Throwable t) {
                data = null;
            }
            if (data != null) {
                initProjection(code, data);
            }
        }

        showPanel();
        main.removeCallbacks(idleRunnable);
        main.postDelayed(idleRunnable, 20000);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** 彻底收摊：MediaProjection 会话、虚拟屏、悬浮窗、前台通知一次清干净 */
    private void shutdown() {
        if (shuttingDown) {
            return;
        }
        shuttingDown = true;
        running = false;
        autoOn = false;
        busy = false;
        main.removeCallbacks(autoRunnable);
        main.removeCallbacks(idleRunnable);
        if (selection != null) {
            selection.dismiss();
            selection = null;
        }
        if (capture != null) {
            try {
                capture.release();
            } catch (Throwable ignored) {
            }
            capture = null;
        }
        if (projection != null) {
            try {
                projection.stop();
            } catch (Throwable ignored) {
            }
            projection = null;
        }
        if (panel != null) {
            try {
                wm.removeView(panel);
            } catch (Throwable ignored) {
            }
            panel = null;
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIF_ID);
            }
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        shutdown();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        autoOn = false;
        if (selection != null) {
            selection.dismiss();
            selection = null;
        }
        main.removeCallbacks(autoRunnable);
        if (panel != null) {
            try {
                wm.removeView(panel);
            } catch (Throwable ignored) {
            }
            panel = null;
        }
        if (capture != null) {
            capture.release();
            capture = null;
        }
        if (projection != null) {
            try {
                projection.stop();
            } catch (Throwable ignored) {
            }
            projection = null;
        }
        work.shutdownNow();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 通知

    private void startForegroundSafe() {
        String channel = "qh-run";
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(channel, "题库助手", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), piFlags);
        Intent stopIntent = new Intent(this, OverlayService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(this, 1, stopIntent, piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, channel);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("题库助手运行中")
                .setContentText("点悬浮窗「自动：开」按顺序识别出答案")
                .setOngoing(true)
                .setContentIntent(pi)
                .addAction(R.drawable.ic_launcher, "停止屏幕共享", piStop)
                .setPriority(Notification.PRIORITY_LOW);

        Notification n = b.build();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            try {
                startForeground(NOTIF_ID, n);
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------ 截屏会话

    private void initProjection(int code, Intent data) {
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(code, data);
            if (projection == null) {
                setStatus("截屏授权失败，请回主界面重试");
                return;
            }
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            shutdown();
                        }
                    });
                }
            }, main);

            capture = new ScreenCapture(projection);
            capture.start(this, 1200);
            setStatus("就绪，点「识别」识别屏幕");
        } catch (Throwable t) {
            setStatus("截屏初始化失败：" + t.getMessage());
        }
    }

    // ------------------------------------------------------------ 悬浮窗

    private void showPanel() {
        if (panel != null) {
            panel.setVisibility(View.VISIBLE);
            return;
        }
        try {
            panel = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null);
        } catch (Throwable t) {
            return;
        }

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        if (prefs.contains("ox")) {
            lp.x = prefs.getOverlayX();
            lp.y = prefs.getOverlayY();
        } else {
            // 首次使用默认停靠右下角，避开屏幕上方的题目区域
            DisplayMetrics dm = new DisplayMetrics();
            try {
                wm.getDefaultDisplay().getRealMetrics(dm);
            } catch (Throwable ignored) {
            }
            int sw = dm.widthPixels > 0 ? dm.widthPixels : 1080;
            int sh = dm.heightPixels > 0 ? dm.heightPixels : 1920;
            lp.x = Math.max(dp(8), sw - dp(316));
            lp.y = Math.max(dp(8), sh - dp(420));
        }

        tvTitle = (TextView) panel.findViewById(R.id.tvTitle);
        tvStatus = (TextView) panel.findViewById(R.id.tvStatus);
        tvQuestion = (TextView) panel.findViewById(R.id.tvQuestion);
        tvAnswer = (TextView) panel.findViewById(R.id.tvAnswer);
        tvNote = (TextView) panel.findViewById(R.id.tvNote);
        optionBar = (LinearLayout) panel.findViewById(R.id.optionBar);
        TextView tvVer = (TextView) panel.findViewById(R.id.tvVer);
        if (tvVer != null) {
            try {
                android.content.pm.PackageInfo pi = getPackageManager()
                        .getPackageInfo(getPackageName(), 0);
                tvVer.setText("v" + pi.versionName);
            } catch (Throwable ignored) {
            }
        }
        tvDebug = (TextView) panel.findViewById(R.id.tvDebug);
        if (tvDebug != null) {
            tvDebug.setVisibility(dbgOn ? View.VISIBLE : View.GONE);
            tvDebug.setText(dbgOn ? dbgLine : "");
        }
        tvOptA = (TextView) panel.findViewById(R.id.tvOptA);
        tvOptB = (TextView) panel.findViewById(R.id.tvOptB);
        tvOptC = (TextView) panel.findViewById(R.id.tvOptC);
        tvOptD = (TextView) panel.findViewById(R.id.tvOptD);
        bodyBox = (LinearLayout) panel.findViewById(R.id.bodyBox);
        btnFold = (TextView) panel.findViewById(R.id.btnFold);
        btnClose = (TextView) panel.findViewById(R.id.btnClose);
        btnTypeLock = (TextView) panel.findViewById(R.id.btnTypeLock);
        btnTypeLock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleLockType();
            }
        });

        // 选项仅展示答案高亮，不可点击切换（防误触）
        tvOptA.setOnClickListener(null);
        tvOptB.setOnClickListener(null);
        tvOptC.setOnClickListener(null);
        tvOptD.setOnClickListener(null);

        Button btnScan = panel.findViewById(R.id.btnScan);
        View btnRegion = panel.findViewById(R.id.btnRegion);
        btnAutoScan = (TextView) panel.findViewById(R.id.btnAutoScan);
        btnSeq = (TextView) panel.findViewById(R.id.btnSeq);
        View titleBar = panel.findViewById(R.id.titleBar);
        updateAutoScanButton();
        updateSeqButton();

        // 自动识别开关：控制画面变化自动触发识别
        btnAutoScan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleAutoScan();
            }
        });

        // 题号顺序：点一下输入起始题号，中断后可从任意题号继续
        btnSeq.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSeqDialog();
            }
        });

        // 点击"识别框内"按钮：识别当前屏幕内容
        btnScan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doScan();
            }
        });

        // 框选：手动选一次区域，同时记住为自动识别区域
        btnRegion.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resumeAutoAfterRegion = autoOn;
                if (autoOn) {
                    setAutoOn(false);
                }
                doRegionScan();
            }
        });

        // 答错反馈：拉黑当前题库条目并重检索
        View btnWrong = panel.findViewById(R.id.btnWrong);
        if (btnWrong != null) {
            btnWrong.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    markWrong();
                }
            });
        }

        btnFold.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (bodyBox == null) {
                    return;
                }
                boolean show = bodyBox.getVisibility() != View.VISIBLE;
                bodyBox.setVisibility(show ? View.VISIBLE : View.GONE);
                btnFold.setText(show ? "收起" : "展开");
            }
        });

        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shutdown();
            }
        });

        titleBar.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float downX, downY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = lp.x;
                        startY = lp.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - downX) > 20 || Math.abs(e.getRawY() - downY) > 20) {
                            dragged = true;
                        }
                        lp.x = startX + (int) (e.getRawX() - downX);
                        lp.y = startY + (int) (e.getRawY() - downY);
                        try {
                            wm.updateViewLayout(panel, lp);
                        } catch (Throwable ignored) {
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragged && e.getEventTime() - e.getDownTime() >= 600) {
                            toggleDebug();
                            return true;
                        }
                        if (!autoOn) {
                            prefs.setOverlayPos(lp.x, lp.y);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        try {
            wm.addView(panel, lp);
        } catch (Throwable t) {
            setStatus("悬浮窗添加失败：" + t.getMessage());
        }
        updateTypeButtons();
    }

    /** 点题型按钮循环：自动 → 单选 → 多选 → 判断 → 自动，并立即重算当前题 */
    private void cycleLockType() {
        String cur = prefs.getLockType();
        String next;
        if (cur.isEmpty()) {
            next = Matcher.TYPE_CHOICE;
        } else if (Matcher.TYPE_CHOICE.equals(cur)) {
            next = Matcher.TYPE_MULTI;
        } else if (Matcher.TYPE_MULTI.equals(cur)) {
            next = Matcher.TYPE_JUDGE;
        } else {
            next = "";
        }
        setLockType(next);
    }

    /** 切换题型锁定：立刻用新题型重算当前题，不用来回重新截图 */
    private void setLockType(String type) {
        prefs.setLockType(type);
        updateTypeButtons();
        if (busy) {
            setStatus("识别进行中，稍后按新题型生效");
            return;
        }
        if (lastQuestion.length() >= 2) {
            setStatus("已切换题型，重新匹配中…");
            resolveQuestion(lastQuestion);
        } else {
            String label = type.isEmpty() ? "自动识别" :
                    (Matcher.TYPE_CHOICE.equals(type) ? "单选" :
                    (Matcher.TYPE_MULTI.equals(type) ? "多选" : "判断"));
            setStatus("题型：" + label + "（已锁定）");
            if (btnTypeLock != null) {
                btnTypeLock.setText("题型：" + label);
            }
        }
    }

    private void updateTypeButtons() {
        String t = prefs.getLockType();
        String label = t.isEmpty() ? "自动" :
                (Matcher.TYPE_CHOICE.equals(t) ? "单选" :
                (Matcher.TYPE_MULTI.equals(t) ? "多选" : "判断"));
        if (btnTypeLock != null) {
            btnTypeLock.setText("题型：" + label);
        }
    }

    /** 自动监控时把面板挪到屏幕底部并收窄，尽量不挡住题目 */
    private void enterAutoLayout() {
        if (panel == null || lp == null) {
            return;
        }
        if (!autoLayoutApplied) {
            savedX = lp.x;
            savedY = lp.y;
            savedWidth = lp.width;
            autoLayoutApplied = true;
        }
        DisplayMetrics dm = new DisplayMetrics();
        try {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Throwable ignored) {
        }
        int screenW = dm.widthPixels > 0 ? dm.widthPixels : 1080;
        int screenH = dm.heightPixels > 0 ? dm.heightPixels : 1920;
        int panelW = dp(280);
        lp.width = panelW;
        lp.x = Math.max(dp(8), (screenW - panelW) / 2);
        lp.y = Math.max(dp(8), screenH - dp(150));
        try {
            wm.updateViewLayout(panel, lp);
        } catch (Throwable ignored) {
        }
    }

    private void exitAutoLayout() {
        if (panel == null || lp == null || !autoLayoutApplied) {
            return;
        }
        lp.x = savedX;
        lp.y = savedY;
        lp.width = savedWidth;
        autoLayoutApplied = false;
        try {
            wm.updateViewLayout(panel, lp);
        } catch (Throwable ignored) {
        }
    }

    /** 自动识别开关按钮：点一下开，再点一下关 */
    private void toggleAutoScan() {
        if (capture == null) {
            setStatus("截屏未就绪，请回主界面重新启动");
            return;
        }
        setAutoOn(!autoOn);
    }

    private void setAutoOn(boolean on) {
        autoOn = on;
        if (on) {
            lastChangeMs = 0;
            dirtyFrame = false;
            prevGray = null;
            lastTriggerMs = 0;
            lastIdentifyMs = 0;
            lastAutoQuestion = "";
            pendingFoundNo = -1;
            seqWaitNote = "";
            retryAllowance = 0;
            retryFp = "";
            windowStart = System.currentTimeMillis();
            triggerCount = 0;
            pauseUntil = 0;
            if (seqMode) {
                setStatus("自动识别已开启 · 按题号顺序等待第 " + expectedNo + " 题");
            } else {
                setStatus("自动识别已开启 · 画面换题后自动出答案");
            }
            scheduleTick(400);
        } else {
            main.removeCallbacks(autoRunnable);
            main.removeCallbacks(seqHoldRunnable);
            seqHoldUntil = 0;
            busy = false;
            setStatus("自动识别已关闭 · 可点「框选」或「识别框内」手动识别");
        }
        updateAutoScanButton();
        updateSeqButton();
    }

    private void updateAutoScanButton() {
        if (btnAutoScan == null) return;
        btnAutoScan.setText(autoOn ? "自动：开" : "自动：关");
        btnAutoScan.setBackgroundColor(autoOn ? 0xFFC62828 : 0xFF2E7D32);
    }

    private void updateSeqButton() {
        if (btnSeq == null) return;
        if (!seqMode) {
            btnSeq.setText("题号:关");
            btnSeq.setBackgroundColor(0xFF555555);
        } else if (seqHoldUntil > System.currentTimeMillis()) {
            btnSeq.setText("缓冲中");
            btnSeq.setBackgroundColor(0xFFEF6C00);
        } else {
            btnSeq.setText("题号:" + expectedNo);
            btnSeq.setBackgroundColor(expectedNo <= 1 ? 0xFF1565C0 : 0xFF6A1B9A);
        }
    }

    /** 输入起始题号：顺序中断后可指定从哪题继续，并可选缓冲 5 秒 */
    private void showSeqDialog() {
        final boolean wasAuto = autoOn;
        if (autoOn) {
            setAutoOn(false);
        }
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(6), pad, dp(4));

        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(expectedNo > 0 ? expectedNo : 1));
        et.setHint("起始题号，如 1");
        et.setTextSize(18);
        box.addView(et);

        TextView tip = new TextView(this);
        tip.setText("读到第 N 题就出答案，随后等第 N+1 题。\n只自动跟随相邻题号；读不到或跨多题会暂停，可手动指定起点或缓5秒。");
        tip.setTextSize(12);
        tip.setTextColor(0xFFCCCCCC);
        tip.setPadding(0, dp(8), 0, 0);
        box.addView(tip);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("题号顺序识别");
        builder.setView(box);
        builder.setPositiveButton("立即继续", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                startSeqFrom(parseSeqNo(et), 0);
            }
        });
        builder.setNeutralButton("缓5秒继续", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                startSeqFrom(parseSeqNo(et), 5000);
            }
        });
        builder.setNegativeButton("取消", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                if (wasAuto) {
                    setAutoOn(true);
                }
            }
        });
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface d) {
                if (wasAuto) {
                    setAutoOn(true);
                }
            }
        });
        final AlertDialog dialog = builder.create();
        TextView disableSeq = new TextView(this);
        disableSeq.setText("关闭题号顺序，改用画面变化识别");
        disableSeq.setTextSize(12);
        disableSeq.setTextColor(0xFF8AB4FF);
        disableSeq.setPadding(0, dp(10), 0, 0);
        disableSeq.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                seqMode = false;
                prefs.putBoolean("seq_mode", false);
                updateSeqButton();
                dialog.dismiss();
                if (wasAuto) {
                    setAutoOn(true);
                } else {
                    setStatus("已关闭题号顺序 · 改回画面变化自动识别");
                }
            }
        });
        box.addView(disableSeq);
        try {
            dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        } catch (Throwable ignored) {
        }
        try {
            dialog.show();
        } catch (Throwable t) {
            setStatus("题号设置打不开：" + t.getMessage());
            if (wasAuto) {
                setAutoOn(true);
            }
        }
    }

    private int parseSeqNo(EditText et) {
        try {
            int n = Integer.parseInt(et.getText().toString().trim());
            return Math.max(1, Math.min(999, n));
        } catch (Throwable t) {
            return expectedNo > 0 ? expectedNo : 1;
        }
    }

    private void startSeqFrom(int no, long bufferMs) {
        seqMode = true;
        prefs.putBoolean("seq_mode", true);
        expectedNo = no;
        lastFoundNo = Math.max(0, no - 1);
        pendingFoundNo = -1;
        seqWaitNote = "从第 " + no + " 题开始，等第 " + no + " 题";
        retryAllowance = 0;
        retryFp = "";
        main.removeCallbacks(seqHoldRunnable);
        seqHoldUntil = System.currentTimeMillis() + bufferMs;
        setAutoOn(true);
        if (bufferMs > 0) {
            setStatus("缓冲 " + (bufferMs / 1000) + " 秒，随后从第 " + no + " 题开始识别");
            main.postDelayed(seqHoldRunnable, bufferMs);
            scheduleTick(350);
        } else {
            setStatus("从第 " + no + " 题开始按顺序识别 · 等第 " + no + " 题");
        }
        updateSeqButton();
    }

    /** 自动识别区域：优先用用户「框选」记住的区域，否则用默认题目区 */
    private float[] getAutoRegion() {
        try {
            String s = prefs.getString("auto_region", "");
            if (s != null && s.length() > 0) {
                String[] p = s.split(",");
                if (p.length == 4) {
                    float l = Float.parseFloat(p[0]);
                    float t = Float.parseFloat(p[1]);
                    float r = Float.parseFloat(p[2]);
                    float b = Float.parseFloat(p[3]);
                    if (l >= 0 && t >= 0 && r <= 1 && b <= 1 && r - l > 0.08 && b - t > 0.08) {
                        return new float[]{l, t, r, b};
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return DEFAULT_REGION;
    }

    /** 返回面板在屏幕上的矩形（像素坐标 [x, y, w, h]）；面板不可见时全 0，调用方按 0 宽度视为不涂白 */
    private int[] panelMaskOnScreen() {
        int[] out = new int[]{0, 0, 0, 0};
        try {
            if (panel == null || panel.getVisibility() != View.VISIBLE || panel.getWidth() <= 0) {
                return out;
            }
            int[] loc = new int[2];
            panel.getLocationOnScreen(loc);
            out[0] = loc[0];
            out[1] = loc[1];
            out[2] = panel.getWidth();
            out[3] = panel.getHeight();
        } catch (Throwable ignored) {
        }
        return out;
    }

    private void saveAutoRegion(float l, float t, float r, float b) {
        try {
            prefs.putString("auto_region", l + "," + t + "," + r + "," + b);
        } catch (Throwable ignored) {
        }
    }

    /** 识别完成后继续低频轮询：不再重置差分基准，由题干指纹去重防止重复检索同一题 */
    private void pauseAutoMonitor() {
        if (autoOn) {
            scheduleTick(350);
        }
    }

    private void scheduleTick(long delay) {
        main.removeCallbacks(autoRunnable);
        if (autoOn && !shuttingDown) {
            main.postDelayed(autoRunnable, delay);
        }
    }

    private void grabAndJudge() {
        work.execute(new Runnable() {
            @Override
            public void run() {
                if (!autoOn || shuttingDown) return;
                // 轮询阶段只取一帧做低分辨率差分，不隐藏悬浮窗，避免闪烁卡顿
                Bitmap bmp = null;
                try {
                    bmp = capture.grabBitmap();
                } catch (Throwable ignored) {
                }
                if (bmp == null) {
                    scheduleTick(600);
                    return;
                }

                double diff = updateDiff(bmp);
                long now = System.currentTimeMillis();
                boolean changed = diff >= CHANGE_RATIO;
                if (changed) {
                    lastChangeMs = now;
                    dirtyFrame = true;
                    // 画面真的变了：清掉无题标记，允许新画面重新进入兜底识别
                    if (noTextStreak > 0 || FP_NONE.equals(lastAutoQuestion)) {
                        noTextStreak = 0;
                        if (FP_NONE.equals(lastAutoQuestion)) {
                            lastAutoQuestion = "";
                        }
                    }
                }

                // 触发条件：画面变化后稳定；或兜底到期（不管有没有变化，都尝试识别一次）
                boolean stable = dirtyFrame
                        && (now - lastChangeMs) >= STABLE_MS
                        && (now - lastTriggerMs) >= MIN_TRIGGER_GAP_MS
                        && (now - lastIdentifyMs) >= IDENTIFY_COOLDOWN_MS;
                long fallbackGap = seqMode ? SEQ_FALLBACK_INTERVAL_MS : FALLBACK_INTERVAL_MS;
                // 兜底只用于「这一屏还没识别过」或「质量不合格允许重读一次」；
                // 已出过结果的静止屏不再每 3 秒重复调云端 OCR（省额度、防限流）
                boolean idlePollAllowed = lastAutoQuestion.isEmpty() || retryAllowance > 0;
                boolean fallback = idlePollAllowed
                        && (now - lastTriggerMs) >= fallbackGap
                        && (now - lastIdentifyMs) >= IDENTIFY_COOLDOWN_MS;

                if (!stable && !fallback) {
                    bmp.recycle();
                    final boolean ch = changed;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (autoOn && !busy) {
                                if (ch) {
                                    setStatus("画面在变化…");
                                } else if (seqMode) {
                                    setStatus("等待第 " + expectedNo + " 题…");
                                } else {
                                    setStatus("自动识别中 · 等待换题");
                                }
                            }
                        }
                    });
                    scheduleTick(changed ? 350 : TICK_MS);
                    return;
                }

                long wnow = System.currentTimeMillis();
                if (wnow - windowStart > WINDOW_MS) {
                    windowStart = wnow;
                    triggerCount = 0;
                }
                if (triggerCount >= MAX_TRIGGERS_PER_WINDOW) {
                    pauseUntil = wnow + PAUSE_MS;
                    dirtyFrame = false;
                    bmp.recycle();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("变化太频繁，歇 " + (PAUSE_MS / 1000) + " 秒再继续自动识别");
                        }
                    });
                    scheduleTick(800);
                    return;
                }

                triggerCount++;
                dirtyFrame = false;
                lastTriggerMs = wnow;
                lastIdentifyMs = wnow;
                bmp.recycle();

                // 不隐藏面板，避免闪烁；改为在截图里把面板区域涂白，面板本身保持静止
                final float[] region = getAutoRegion();
                final int[] mask = panelMaskOnScreen();
                byte[] jpg = null;
                try {
                    jpg = capture.grabRegionMask(region[0], region[1], region[2], region[3], 78,
                            mask[2] > 0 ? mask[0] : null,
                            mask[2] > 0 ? mask[1] : null,
                            mask[2] > 0 ? mask[2] : null,
                            mask[2] > 0 ? mask[3] : null);
                } catch (Throwable ignored) {
                    try {
                        jpg = capture.grabRegion(region[0], region[1], region[2], region[3], 78);
                    } catch (Throwable ignored2) {
                    }
                }

                if (jpg == null) {
                    scheduleTick(500);
                    return;
                }
                final byte[] data = jpg;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (busy || !autoOn) {
                            scheduleTick(400);
                            return;
                        }
                        busy = true;
                        setStatus("画面已稳定，自动识别中…");
                        if (tvAnswer != null) {
                            tvAnswer.setText("…");
                        }
                        runOcr(data);
                    }
                });
            }
        });
    }

    /** 只取自动识别区域缩到 96 宽做灰度差分，并把悬浮窗自身区域置为常量，避免答案变化触发误识别 */
    private double updateDiff(Bitmap bmp) {
        float[] rg = getAutoRegion();
        int bw = bmp.getWidth();
        int bh = bmp.getHeight();
        int x0 = Math.max(0, (int) (rg[0] * bw));
        int y0 = Math.max(0, (int) (rg[1] * bh));
        int cw = Math.max(8, Math.min(bw - x0, (int) ((rg[2] - rg[0]) * bw)));
        int ch = Math.max(8, Math.min(bh - y0, (int) ((rg[3] - rg[1]) * bh)));
        Bitmap crop;
        try {
            crop = Bitmap.createBitmap(bmp, x0, y0, cw, ch);
        } catch (Throwable t) {
            return 0;
        }
        int w = 96;
        int h = (int) Math.max(1, Math.round((double) ch * w / cw));
        Bitmap small;
        try {
            small = Bitmap.createScaledBitmap(crop, w, h, false);
        } catch (Throwable t) {
            crop.recycle();
            return 0;
        }
        crop.recycle();
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        small.recycle();

        // 把悬浮窗区域涂成固定值，面板内容变化不会影响差分
        if (panel != null && panel.getVisibility() == View.VISIBLE) {
            try {
                int[] loc = new int[2];
                panel.getLocationOnScreen(loc);
                float sx = (float) w / cw;
                float sy = (float) h / ch;
                int mx0 = Math.max(0, (int) ((loc[0] - x0) * sx));
                int my0 = Math.max(0, (int) ((loc[1] - y0) * sy));
                int mx1 = Math.min(w, (int) ((loc[0] + panel.getWidth() - x0) * sx));
                int my1 = Math.min(h, (int) ((loc[1] + panel.getHeight() - y0) * sy));
                for (int y = my0; y < my1; y++) {
                    for (int x = mx0; x < mx1; x++) {
                        px[y * w + x] = 0;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (prevGray == null || prevGray.length != px.length) {
            prevGray = new int[px.length];
            for (int i = 0; i < px.length; i++) {
                prevGray[i] = luma(px[i]);
            }
            return 0;
        }

        int changed = 0;
        for (int i = 0; i < px.length; i++) {
            int g = luma(px[i]);
            if (Math.abs(g - prevGray[i]) > PIXEL_DELTA) {
                changed++;
            }
            prevGray[i] = g;
        }
        return (double) changed / px.length;
    }

    private static int luma(int c) {
        int r = (c >> 16) & 0xFF;
        int g = (c >> 8) & 0xFF;
        int b = c & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    private static byte[] jpeg(Bitmap bmp, int quality) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------ 主流程

    /** 框选识别：先拉一个全屏框选层，只截用户画的那一块 */
    private void doRegionScan() {
        if (busy) {
            return;
        }
        if (capture == null) {
            setStatus("截屏未就绪，请回主界面重新启动");
            return;
        }
        if (selection != null && selection.isShowing()) {
            selection.dismiss();
        }
        selection = new SelectionOverlay(this, wm);
        if (panel != null) {
            panel.setVisibility(View.INVISIBLE);
        }
        selection.show(new SelectionOverlay.OnDone() {
            @Override
            public void onRegion(final float l, final float t, final float r, final float b) {
                if (panel != null) {
                    panel.setVisibility(View.VISIBLE);
                }
                saveAutoRegion(l, t, r, b);
                setStatus("已设为自动识别区域 · 正在识别…");
                if (resumeAutoAfterRegion) {
                    resumeAutoAfterRegion = false;
                    main.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (!shuttingDown) setAutoOn(true);
                        }
                    }, 1500);
                }
                busy = true;
                setStatus("正在截取选区…");
                showAnswer("…");
                // 面板和框选层彻底从画面消失后再抓帧，否则会截进遮罩
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        work.execute(new Runnable() {
                            @Override
                            public void run() {
                                byte[] jpg = null;
                                String err = null;
                                try {
                                    jpg = capture.grabRegion(l, t, r, b, 78);
                                } catch (Throwable th) {
                                    err = th.getMessage();
                                }
                                final byte[] data = jpg;
                                final String e2 = err == null ? "未知原因" : err;
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (data == null) {
                                            busy = false;
                                            setStatus("截屏失败：" + e2);
                                            return;
                                        }
                                        runOcr(data);
                                    }
                                });
                            }
                        });
                    }
                }, 260);
            }

            @Override
            public void onCancel() {
                resumeAutoAfterRegion = false;
                if (panel != null) {
                    panel.setVisibility(View.VISIBLE);
                }
                setStatus("已取消框选");
                if (autoOn) {
                    scheduleTick(TICK_MS);
                }
            }
        });
    }

/** 只识别屏幕上当前可见区域（无扫描框限制） */
    private void doScan() {
        if (busy) {
            return;
        }
        if (capture == null) {
            setStatus("截屏未就绪，请回主界面重新启动");
            return;
        }
        busy = true;
        setStatus("正在识别屏幕内容…");
        showAnswer("…");
        if (panel != null) {
            panel.setVisibility(View.INVISIBLE);
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                work.execute(new Runnable() {
                    @Override
                    public void run() {
                        byte[] jpg = null;
                        String err = null;
                        try {
                            jpg = capture.grab(75);
                        } catch (Throwable th) {
                            err = th.getMessage();
                        }
                        final byte[] data = jpg;
                        final String e = err == null ? "未知原因" : err;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (panel != null) {
                                    panel.setVisibility(View.VISIBLE);
                                }
                                if (data == null) {
                                    busy = false;
                                    setStatus("截屏失败：" + e);
                                    scheduleTick(900);
                                    return;
                                }
                                runOcr(data);
                            }
                        });
                    }
                });
            }
        }, 170);
    }

    private void runOcr(final byte[] jpg) {
        setStatus("正在识别文字…");
        ocrStartMs = System.currentTimeMillis();
        ai.ocr(prefs.getBase(), prefs.getKey(), prefs.getModel(), jpg, prefs.getLockType(), new AiClient.Cb() {
            @Override
            public void onOk(final String text) {
                final long ms = System.currentTimeMillis() - ocrStartMs;
                ui(new Runnable() {
                    @Override
                    public void run() {
                        handleRecognized(text, ms);
                    }
                });
            }

            @Override
            public void onErr(final String msg) {
                Diag.log("ocr_err", "ms=" + (System.currentTimeMillis() - ocrStartMs) + " msg=" + msg);
                fail("识别失败：" + msg);
                scheduleTick(1200);
            }
        });
    }

    /** 失败时不再倒退题号：现在只有确认命中才推进，失败时题号本就未动 */
    private void rollbackSeq() {
        if (seqMode) {
            seqWaitNote = "识别失败，题号保持第 " + expectedNo + " 题";
        }
    }

    /** 统一失败出口：错误写进答案区，同时记到配置里，方便回主界面看 */
    private void fail(final String msg) {
        busy = false;
        prefs.setLastError(msg);
        Diag.log("fail", msg);
        main.post(new Runnable() {
            @Override
            public void run() {
                rollbackSeq();
                setStatus(msg);
                showError(msg);
            }
        });
        // 自动识别下失败也必须续调：否则按钮还显示「自动：开」，实际已经停摆
        if (autoOn) {
            scheduleTick(1200);
        }
    }

    private void handleRecognized(String text, long ocrMs) {
        final String question = clean(AiClient.extractText(text));
        if (question.length() < 2 || question.toUpperCase().contains("NO_TEXT")) {
            busy = false;
            lastQuestion = "";
            if (tvQuestion != null) {
                tvQuestion.setText("");
            }
            Diag.log("ocr", "ms=" + ocrMs + " len=0 notext=1");
            if (autoOn) {
                noTextStreak++;
                // 不暂停自动识别，只重置差分基准继续等下一题
                prevGray = null;
                // 第 1 次无题允许再试一次（可能是滑动后画面还没稳住）；
                // 第 2 次起写入无题标记，兜底轮询立刻停止，只等画面真正变化再识别，
                // 避免静止空屏每 3 秒调一次云端 OCR 烧额度
                lastAutoQuestion = noTextStreak >= 2 ? FP_NONE : "";
                setStatus(noTextStreak >= 2
                        ? "这一屏没读到题目 · 静止等待画面变化（不再重复识别）"
                        : "这一屏没读到题目，继续自动识别中…可点「框选」调整题目区域");
            } else {
                setStatus("没识别到题目文字，把题目区域放大后重试");
            }
            scheduleTick(600);
            return;
        }
        noTextStreak = 0;
        String fp = question.replaceAll("\\s+", "").toLowerCase();
        int found = QuestionNo.of(question);
        pendingFoundNo = found;
        updateDebug("ocr " + ocrMs + "ms len=" + question.length()
                + " found=" + found + " exp=" + expectedNo + " fp=" + Integer.toHexString(fp.hashCode()));
        String stemHead = stemOf(question).replaceAll("\\s+", "");
        if (stemHead.length() > 24) {
            stemHead = stemHead.substring(0, 24);
        }
        Diag.log("ocr", "ms=" + ocrMs + " len=" + question.length() + " found=" + found
                + " expected=" + expectedNo + " fp=" + Integer.toHexString(fp.hashCode())
                + " stem=" + stemHead);

        if (autoOn) {
            // 指纹去重：同一道题不重复检索；质量门控失败时允许重读一次
            if (fp.equals(lastAutoQuestion)) {
                if (retryAllowance > 0) {
                    retryAllowance = 0;
                    Diag.log("ocr_retry", "fp=" + Integer.toHexString(fp.hashCode()));
                } else {
                    busy = false;
                    prevGray = null;
                    setStatus("仍是同一题 · 自动识别继续等待换题");
                    scheduleTick(TICK_MS);
                    return;
                }
            }
            lastAutoQuestion = fp;
        }
        lastQuestion = question;
        if (tvQuestion != null) {
            tvQuestion.setText(question);
        }
        if (bodyBox != null && bodyBox.getVisibility() != View.VISIBLE) {
            bodyBox.setVisibility(View.VISIBLE);
            if (btnFold != null) {
                btnFold.setText("收起");
            }
        }
        resolveQuestion(question);
    }

    /** 按当前题型锁定设置，在题库里找答案；切换题型时也会复用这一方法 */
    private void resolveQuestion(final String question) {
        resolveQuestion(question, true);
    }

    /** allowAdvance=false 用于「答错重检索」：只重新匹配，不改题号与提示 */
    private void resolveQuestion(final String question, final boolean allowAdvance) {
        busy = true;
        setStatus("已提取题干，检索题库…");
        lastFromBank = false;
        lastBankQ = "";

        work.execute(new Runnable() {
            @Override
            public void run() {
                int count = 0;
                Matcher.MatchResult mr = new Matcher.MatchResult();
                List<Matcher.MatchResult> top3 = null;
                final String lock = prefs.getLockType();
                final String qType = lock.isEmpty() ? Matcher.typeOf(question) : lock;
                try {
                    List<QuestionBank.Item> all = QuestionBank.get(OverlayService.this).all();
                    count = all.size();
                    List<QuestionBank.Item> usable = filterWrong(all, question);
                    String stem = stemOf(question);
                    mr = Matcher.findBest(usable, stem, question, qType, !lock.isEmpty());
                    top3 = Matcher.findTop3(usable, stem, question, qType, !lock.isEmpty());
                } catch (Throwable t) {
                    Diag.log("match_err", String.valueOf(t));
                }

                final double fBest = mr.best;
                final double fSecond = mr.second;
                final String fAns = mr.answer;
                final String fQ = mr.question;
                final int fCount = count;
                final List<Matcher.MatchResult> fTop3 = top3;
                final String ansType = Matcher.typeOf("", fAns);
                final Decision.Result dec = Decision.decide(fBest, fSecond, prefs.getThreshold(),
                        fAns, ansType, qType);
                final int pct = (int) Math.round(fBest * 100);
                final int pct2 = (int) Math.round(fSecond * 100);
                updateDebug("best=" + pct + "% snd=" + pct2 + "% " + qType + "/" + ansType
                        + " act=" + dec.action + "/" + dec.reason + " exp=" + expectedNo);
                Diag.log("decide", "found=" + pendingFoundNo + " best=" + f3(fBest)
                        + " second=" + f3(fSecond) + " threshold=" + f3(prefs.getThreshold())
                        + " qType=" + qType + " aType=" + ansType
                        + " hasAns=" + (fAns == null ? "0" : "1")
                        + " action=" + dec.action + " reason=" + dec.reason
                        + " expected=" + expectedNo + " count=" + count);

                if (fCount == 0) {
                    busy = false;
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            if (allowAdvance) { commitSeq(false, pendingFoundNo); }
                            if (autoOn) setAutoOn(false);
                            setStatus("题库是空的，自动识别已停止，请先回主界面导入题库");
                            showError("题库 0 条");
                        }
                    });
                    return;
                }

                // 直接采用：分数过阈值 + 与次高分拉开差距 + 题型不冲突
                if (Decision.DIRECT.equals(dec.action)) {
                    busy = false;
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            if (allowAdvance) { commitSeq(true, pendingFoundNo); }
                            lastFromBank = true;
                            lastBankQ = fQ == null ? "" : fQ;
                            setStatus("题库命中 " + pct + "%（次高 " + pct2 + "%）· 共 " + fCount + " 条");
                            showAnswer(fAns, "✓ 与题库答案匹配");
                            if (fQ != null && fQ.length() > 0 && tvQuestion != null) {
                                tvQuestion.setText(fQ);
                            }
                            pauseAutoMonitor();
                            setStatus(autoWaitStatus());
                        }
                    });
                    return;
                }

                // 近似 / 歧义 / 题型冲突：交 AI 确认是否同一题
                if (Decision.AI_COMPARE.equals(dec.action) && fAns != null) {
                    busy = false;
                    final String why = Decision.R_AMBIGUOUS.equals(dec.reason) ? "有相似题"
                            : (Decision.R_TYPE_CONFLICT.equals(dec.reason) ? "题型不一致" : "近似");
                    Diag.log("ai_compare", "reason=" + dec.reason + " best=" + f3(fBest));
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("题库" + why + " " + pct + "% · AI 二次确认中…");
                            showUnsure("AI 确认中…", "⚠ 题库" + why + " " + pct
                                    + "%（次高 " + pct2 + "%），AI 正在判断是否同一题，暂未出答案");
                        }
                    });
                    ai.aiCompare(prefs.getBase(), prefs.getKey(), prefs.getModel(), question, fQ,
                            new AiClient.Cb() {
                                @Override
                                public void onOk(final String aiSay) {
                                    final boolean same = aiSay != null
                                            && aiSay.trim().toUpperCase().contains("YES");
                                    Diag.log("ai_compare_res", "same=" + same);
                                    ui(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (same) {
                                                if (allowAdvance) { commitSeq(true, pendingFoundNo); }
                                                lastFromBank = true;
                                                lastBankQ = fQ == null ? "" : fQ;
                                                setStatus("题库命中（AI 确认同题）");
                                                showAnswer(fAns, "✓ 与题库答案匹配（AI确认同题）");
                                                if (fQ != null && fQ.length() > 0 && tvQuestion != null) {
                                                    tvQuestion.setText(fQ);
                                                }
                                            } else {
                                                if (allowAdvance) { commitSeq(false, pendingFoundNo); }
                                                setStatus("题库" + why + " " + pct + "%（AI 未确认同题，未据此作答）");
                                                showUnsure("AI 未确认同题", "⚠ 未确认同题，未采用题库答案\n参考候选："
                                                        + buildTop3Candidates(fTop3));
                                            }
                                            pauseAutoMonitor();
                                            setStatus(autoWaitStatus());
                                        }
                                    });
                                }

                                @Override
                                public void onErr(final String msg) {
                                    Diag.log("ai_compare_err", msg);
                                    ui(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (allowAdvance) { commitSeq(false, pendingFoundNo); }
                                            setStatus("题库" + why + " " + pct + "%（AI 确认失败：" + msg + "）");
                                            showUnsure("AI 确认失败", "⚠ AI 确认失败，未采用题库答案\n参考候选："
                                                    + buildTop3Candidates(fTop3));
                                            pauseAutoMonitor();
                                            setStatus(autoWaitStatus());
                                        }
                                    });
                                }
                            });
                    return;
                }

                // 题库未命中（或答案为空）：先校验题干质量，识别不完整时不让 AI 编造
                final String stemCheck = stemOf(question);
                final int stemChars = stemCheck.replaceAll("[^\\u4e00-\\u9fa5]", "").length();
                final boolean hasOption = question.matches("(?s).*[A-Da-d]\\s*[、.．)）:：].*");
                final boolean hasJudge = question.contains("正确") || question.contains("错误")
                        || question.contains("判断") || question.contains("对") || question.contains("错");
                if (stemChars < 8 && !hasOption && !hasJudge) {
                    busy = false;
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            if (allowAdvance) { commitSeq(false, pendingFoundNo); }
                            allowRetryOnce(lastAutoQuestion);
                            setStatus("⚠ 识别不完整（题干仅 " + stemChars + " 字），请重新框选完整题目");
                            showError("识别不完整，未调用 AI 编造答案");
                            updateSeqButton();
                            pauseAutoMonitor();
                        }
                    });
                    return;
                }

                // 题干质量合格，AI 推测答案（题号不推进）
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        setStatus("题库未命中（共 " + fCount + " 条，最高 " + pct + "%），AI 作答…");
                        if (tvNote != null) {
                            tvNote.setVisibility(View.VISIBLE);
                            tvNote.setText(buildTop3Candidates(fTop3));
                        }
                    }
                });

                ai.answer(prefs.getBase(), prefs.getKey(), prefs.getModel(), question, qType, new AiClient.Cb() {
                    @Override
                    public void onOk(final String text2) {
                        if (text2 == null || text2.trim().length() == 0) {
                            fail("模型返回了空内容，换个模型再试");
                            scheduleTick(1200);
                            return;
                        }
                        busy = false;
                        prefs.setLastError("");
                        Diag.log("ai_answer", "len=" + text2.length());
                        ui(new Runnable() {
                            @Override
                            public void run() {
                                if (allowAdvance) { commitSeq(false, pendingFoundNo); }
                                lastFromBank = false;
                                lastBankQ = "";
                                setStatus("来源：AI 作答 · 题库 " + fCount + " 条最高 " + pct + "%");
                                showAnswer(text2, "? AI推测答案（题库未命中）");
                                appendNote("⚠ 题库没命中，这是 AI 推测的答案，题号未推进");
                                clearRetry();
                                pauseAutoMonitor();
                                setStatus(autoWaitStatus());
                            }
                        });
                    }

                    @Override
                    public void onErr(final String msg) {
                        Diag.log("ai_answer_err", msg);
                        if (fAns != null) {
                            busy = false;
                            prefs.setLastError("AI 作答失败：" + msg);
                            ui(new Runnable() {
                                @Override
                                public void run() {
                                    if (allowAdvance) { commitSeq(false, pendingFoundNo); }
                                    setStatus("AI 作答失败：" + msg);
                                    showUnsure("AI 作答失败", "⚠ AI 作答失败，未采用题库答案\n参考候选："
                                            + buildTop3Candidates(fTop3));
                                    pauseAutoMonitor();
                                    setStatus(autoWaitStatus());
                                }
                            });
                        } else {
                            fail("AI 作答失败：" + msg);
                        }
                    }
                });
            }
        });
    }

    /** 题号推进：只有确认命中才推进；跨多题、旧题号、未读到一律不推进（v1.38 保守） */
    private void commitSeq(boolean confirmed, int found) {
        if (!seqMode) {
            return;
        }
        int next = Decision.nextExpected(expectedNo, found, confirmed);
        Diag.log("commit", "from=" + expectedNo + " found=" + found
                + " confirmed=" + confirmed + " to=" + next);
        if (confirmed && next != expectedNo) {
            lastFoundNo = found;
            expectedNo = next;
            updateSeqButton();
            seqWaitNote = "第 " + found + " 题已确认，等第 " + expectedNo + " 题";
            return;
        }
        if (found <= 0) {
            seqWaitNote = "未读到题号，题号不推进（仍等第 " + expectedNo + " 题）";
        } else if (found > expectedNo + 1) {
            seqWaitNote = "读到第 " + found + " 题不自动跳（仍等第 " + expectedNo + " 题，点「题号」重设）";
        } else if (found < expectedNo) {
            seqWaitNote = "读到旧题号第 " + found + " 题，题号不推进（仍等第 " + expectedNo + " 题）";
        } else {
            seqWaitNote = "题号未推进（仍等第 " + expectedNo + " 题）";
        }
    }

    private static String f3(double v) {
        return String.format(java.util.Locale.US, "%.4f", v);
    }

    /** 过滤掉被用户标记为「答错」的题库条目，避免同一题反复给同一个错答案 */
    private List<QuestionBank.Item> filterWrong(List<QuestionBank.Item> all, String question) {
        String raw = prefs.getWrongPairs();
        if (raw == null || raw.length() == 0 || all == null || all.isEmpty()) {
            return all;
        }
        String key = wrongKey(question);
        if (key.length() == 0) {
            return all;
        }
        List<QuestionBank.Item> out = new ArrayList<QuestionBank.Item>(all.size());
        for (QuestionBank.Item it : all) {
            if (it.q != null && raw.contains(key + "\t" + oneLine(it.q) + "\n")) {
                continue;
            }
            out.add(it);
        }
        return out;
    }

    private static String wrongKey(String question) {
        return Matcher.cut(Matcher.norm(stemOf(question)), 80);
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }

    /** 答错反馈：拉黑当前命中的题库条目并重新检索（AI 推测无法拉黑，只做记录） */
    private void markWrong() {
        if (lastQuestion == null || lastQuestion.length() == 0) {
            setStatus("还没有可标记的识别结果");
            return;
        }
        String key = wrongKey(lastQuestion);
        if (key.length() == 0) {
            setStatus("题干太短，无法标记");
            return;
        }
        if (!lastFromBank || lastBankQ == null || lastBankQ.length() == 0) {
            Diag.log("wrong_ai", "key=" + key);
            setStatus("当前是 AI 推测答案，已记录为可疑，请核对后重试");
            appendNote("已标记 AI 推测答案可疑：" + Matcher.cut(lastQuestion, 30));
            return;
        }
        prefs.addWrongPair(key, oneLine(lastBankQ));
        Diag.log("wrong_bank", "key=" + key + " bankQ=" + oneLine(lastBankQ));
        setStatus("已拉黑该题库条目 · 重新检索中…");
        lastFromBank = false;
        lastBankQ = "";
        resolveQuestion(lastQuestion, false);   // 重新检索不重复推进题号
    }

    private void allowRetryOnce(String fp) {
        if (fp == null || fp.length() == 0) {
            return;
        }
        if (fp.equals(retryFp)) {
            return;   // 同一屏已经重读过，不再无限重试
        }
        retryFp = fp;
        retryAllowance = 1;
    }

    private void clearRetry() {
        retryAllowance = 0;
    }

    /** 把 Top-3 候选格式化成可滚动展示的文本，供多点对比。 */
    private String buildTop3Candidates(List<Matcher.MatchResult> top3) {
        if (top3 == null || top3.isEmpty()) {
            return "题库暂无可对比条目";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < top3.size(); i++) {
            Matcher.MatchResult mr = top3.get(i);
            if (mr == null || mr.answer == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("\n");
            }
            sb.append(String.format("第%d条 %d%%：%s", i + 1,
                    (int) Math.round(mr.best * 100), Matcher.cut(mr.question, 30)));
            sb.append("  答案：").append(AnswerFormat.of(mr.answer).letter);
        }
        if (sb.length() == 0) {
            return "题库暂无可对比条目";
        }
        return sb.toString();
    }

    private static String clean(String s) {
        if (s == null) {
            return "";
        }
        String r = s.trim();
        r = r.replaceAll("^```[a-zA-Z]*", "").replaceAll("```$", "");
        r = r.replaceAll("^题干[：:]", "");
        r = r.replaceAll("\\n{3,}", "\n\n");
        return r.trim();
    }

    /** 剥掉选项行和模型的括号注释，只留题干，提升题库命中率 */
    private static String stemOf(String s) {
        if (s == null) {
            return "";
        }
        String[] lines = s.split("\n");
        // 首行常带「1.【单选题】」这类题号/题型标签，先剥掉，避免干扰题干比对
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].trim().length() > 0) {
                lines[i] = Matcher.stripPrefix(lines[i].trim());
                break;
            }
        }
        StringBuilder sb = new StringBuilder();
        int used = 0;
        for (String line : lines) {
            String t = line.trim();
            if (t.length() == 0) {
                continue;
            }
            if (t.contains("考生得分") || t.contains("答题卡") || t.equals("退出")
                    || t.contains("屏幕共享") || t.contains("题库助手")
                    || t.matches("^\\d+(.\\d+)?分$")) {
                continue;
            }
            if (t.startsWith("（") || t.startsWith("(")) {
                if (t.contains("注：") || t.contains("注:") || t.contains("可能")
                        || t.contains("假设") || t.contains("最终") || t.contains("因此")
                        || t.contains("输出")) {
                    continue;
                }
            }
            if (t.matches("^[A-Ha-h]\\s*[、.．)）:：].*")
                    || t.matches("^\\(?[A-Ha-h]\\)\\s.*")
                    || t.matches("^（[A-Ha-h]）.*")) {
                break;
            }
            // OCR 把选项抄在同一行（「题干（ ）。 A、… B、… C、… D、…」）时剥掉选项，只留题干
            String stripped = Matcher.stripInlineOptions(t);
            if (!stripped.equals(t)) {
                sb.append(stripped).append('\n');
                used++;
                break;
            }
            sb.append(t).append('\n');
            used++;
            if (used >= 3 || sb.length() > 300) {
                break;
            }
        }
        String r = sb.toString().trim();
        return r.length() > 0 ? r : s;
    }

    /** 当前高亮的选项集合，点选项可循环切换（单选/多选/无） */
    private String curOptLetters = "";

    /** 统一渲染答案：选项字母单独高亮，正文大字，解析放小字。matchTag 为非空时在答案下方显示匹配状态 */
    private void showAnswer(String ans, String matchTag) {
        AnswerFormat f = AnswerFormat.of(ans);
        curOptLetters = f.letter;
        if (optionBar != null) {
            if (f.letter.length() > 0) {
                optionBar.setVisibility(View.VISIBLE);
                setOpt(tvOptA, f.letter.indexOf("A") >= 0);
                setOpt(tvOptB, f.letter.indexOf("B") >= 0);
                setOpt(tvOptC, f.letter.indexOf("C") >= 0);
                setOpt(tvOptD, f.letter.indexOf("D") >= 0);
            } else {
                optionBar.setVisibility(View.GONE);
            }
        }
        if (tvAnswer != null) {
            tvAnswer.setTextSize(18);
            tvAnswer.setTextColor(0xFFFFE066);
            tvAnswer.setText(f.main);
        }
        if (tvNote != null) {
            StringBuilder sb = new StringBuilder();
            if (matchTag != null && matchTag.length() > 0) {
                sb.append(matchTag);
            }
            if (f.note.length() > 0) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(f.note);
            }
            if (sb.length() > 0) {
                tvNote.setVisibility(View.VISIBLE);
                tvNote.setText(sb.toString());
            } else {
                tvNote.setVisibility(View.GONE);
                tvNote.setText("");
            }
        }
    }

    /** 兼容旧调用：不传匹配标签 */
    private void showAnswer(String ans) {
        showAnswer(ans, null);
    }

    /** 未确认/不确定时：不把题库候选当答案大字显示，只给醒目标注 + 候选放小字 */
    private void showUnsure(String title, String note) {
        curOptLetters = "";
        if (optionBar != null) {
            optionBar.setVisibility(View.GONE);
        }
        if (tvAnswer != null) {
            tvAnswer.setTextSize(13);
            tvAnswer.setTextColor(0xFFFFB060);
            tvAnswer.setText("⚠ " + title);
        }
        if (tvNote != null) {
            if (note != null && note.length() > 0) {
                tvNote.setVisibility(View.VISIBLE);
                tvNote.setText(note);
            } else {
                tvNote.setVisibility(View.GONE);
                tvNote.setText("");
            }
        }
    }

    /** 循环切换高亮选项：无 → 全选 → 单字母 → …，便于框选不完整时手动修正 */
    private void toggleOpt(char letter) {
        String s = curOptLetters;
        if (s.indexOf(letter) < 0) {
            // 加入
            s = s + letter;
        } else {
            // 去掉
            s = s.replace(String.valueOf(letter), "");
        }
        curOptLetters = s;
        if (optionBar != null) {
            setOpt(tvOptA, s.indexOf("A") >= 0);
            setOpt(tvOptB, s.indexOf("B") >= 0);
            setOpt(tvOptC, s.indexOf("C") >= 0);
            setOpt(tvOptD, s.indexOf("D") >= 0);
        }
        String main = curOptLetters.length() > 0 ? curOptLetters : "—";
        if (tvAnswer != null) {
            tvAnswer.setText(main);
        }
    }

    private void setOpt(TextView tv, boolean on) {
        if (tv == null) {
            return;
        }
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(6));
        d.setColor(on ? 0xFFFFE066 : 0x1AFFFFFF);
        tv.setBackground(d);
        tv.setTextColor(on ? 0xFF1A1A1A : 0xFF888888);
    }

    /** 出错时恢复成普通样式 */
    private void showError(String msg) {        if (optionBar != null) {
            optionBar.setVisibility(View.GONE);
        }
        if (tvAnswer != null) {
            tvAnswer.setTextSize(12);
            tvAnswer.setTextColor(0xFFFF8A8A);
            tvAnswer.setText("⚠ " + msg);
        }
        if (tvNote != null) {
            tvNote.setVisibility(View.GONE);
        }
    }

    /** 在小字区追加一行说明 */
    private void appendNote(String extra) {
        if (tvNote == null) {
            return;
        }
        String old = tvNote.getVisibility() == View.VISIBLE ? tvNote.getText().toString().trim() : "";
        tvNote.setVisibility(View.VISIBLE);
        tvNote.setText(old.length() > 0 ? old + "\n" + extra : extra);
    }

    private String autoWaitStatus() {
        if (!seqMode) {
            return "答案已显示 · 自动识别继续等待下一题";
        }
        String note = seqWaitNote.length() > 0 ? seqWaitNote : ("等第 " + expectedNo + " 题");
        return "答案已显示 · " + note;
    }

    /** 长按标题切换调试条：显示 OCR 耗时、题号读数、匹配分与决策路径 */
    private void toggleDebug() {
        dbgOn = !dbgOn;
        if (tvDebug != null) {
            tvDebug.setVisibility(dbgOn ? View.VISIBLE : View.GONE);
            tvDebug.setText(dbgOn ? (dbgLine.length() > 0 ? dbgLine : "调试已开 · 等待识别") : "");
        }
    }

    private void updateDebug(final String line) {
        dbgLine = line;
        if (dbgOn) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (dbgOn && tvDebug != null) {
                        tvDebug.setText(line);
                    }
                }
            });
        }
    }

    private void setStatus(String s) {
        lastActiveMs = System.currentTimeMillis();
        if (tvStatus != null) {
            tvStatus.setText(s);
        }
    }

    private void ui(Runnable r) {
        main.post(r);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}

