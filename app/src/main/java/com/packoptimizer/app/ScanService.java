package com.packoptimizer.app;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 后台静默扫描服务：以前台低优先级通知运行，调用 Rust 多线程扫描核心，
 * 完成后静默写入 ScanCache 并通过 ScanBus 通知页面，不弹窗、不打断用户。
 */
public class ScanService extends Service {

    public static final String ACTION_SILENT_SCAN = "com.packoptimizer.app.action.SILENT_SCAN";
    public static final String EXTRA_ROOTS = "roots";
    public static final String EXTRA_TASK_ID = "task_id";
    public static final String EXTRA_AUTO = "auto";

    private static final String CHANNEL_ID = "scan_background";
    private static final int NOTIF_ID = 4101;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean finished = new AtomicBoolean(false);
    private volatile boolean running = false;
    private volatile boolean pauseRequested = false;
    private volatile long taskId = 0L;
    private volatile Thread worker;
    private static volatile ScanService active;

    @Override
    public void onCreate() {
        super.onCreate();
        active = this;
        createChannel();
    }

    /** 暂停当前后台扫描（进入扫描页时调用）：取消任务，Rust 保留断点后返回 */
    public static void pauseRunning() {
        ScanService s = active;
        if (s != null) s.pauseInternal();
    }

    /** 暂停并等待后台扫描线程收尾（写断点完成），供手动扫描前串行等待 */
    public static void pauseAndWait(long timeoutMs) {
        ScanService s = active;
        if (s == null) return;
        s.pauseInternal();
        Thread w = s.worker;
        if (w != null && w != Thread.currentThread()) {
            try {
                w.join(Math.max(100L, timeoutMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void pauseInternal() {
        if (!running) return;
        pauseRequested = true;
        RustScanner.cancel(taskId);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !ACTION_SILENT_SCAN.equals(intent.getAction())) {
            if (!running) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (running || ScanBus.isRunning()) {
            if (!running) stopSelf(startId);
            return START_NOT_STICKY;
        }
        final ArrayList<String> roots = intent.getStringArrayListExtra(EXTRA_ROOTS);
        final long id = intent.getLongExtra(EXTRA_TASK_ID, 0L);
        if (roots == null || roots.isEmpty() || id == 0L) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        // 自动后台扫描不在扫描页打开期间启动（页面内手动点击“后台静默扫描”不受限）
        if (intent.getBooleanExtra(EXTRA_AUTO, false) && AutoScan.isScanPageVisible()) {
            // startForegroundService 启动后必须先进入前台再停止，避免系统抛前台服务超时异常
            startAsForeground(roots.size());
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        running = true;
        pauseRequested = false;
        taskId = id;
        finished.set(false);
        final boolean useGpu = getSharedPreferences("pack_optimizer_prefs", MODE_PRIVATE)
                .getBoolean("gpu_accel_search", true);
        final int scanThreads = ScanTuning.threads(this);
        AutoScan.markScanStarted(this, roots);
        startAsForeground(roots.size());
        ScanBus.markStarted(id, true);
        worker = new Thread(() -> {
            RustScanner.Result r;
            if (!RustScanner.isAvailable()) {
                r = new RustScanner.Result();
                r.ok = false;
                r.error = "Rust 扫描库未加载（当前 ABI 不支持）";
            } else {
                try {
                    // 手动扫描与后台扫描共用同一工作目录，从而共享断点续扫文件
                    File work = new File(getCacheDir(), "scan");
                    r = RustScanner.scan(roots, work, scanThreads, id, useGpu);
                    if (r.ok && !r.cancelled) {
                        ScanCache.save(getApplicationContext(), r.raw);
                        AutoScan.markScanComplete(getApplicationContext());
                    } else if (!r.ok && !r.cancelled) {
                        // 明确失败时清除待续扫标记，避免反复自动重试；断点文件仍可供下次手动扫描续扫
                        AutoScan.markScanComplete(getApplicationContext());
                    }
                    // 暂停/取消时保留 pending 与断点文件，关闭页面或下次进入时继续
                } catch (Throwable t) {
                    r = new RustScanner.Result();
                    r.ok = false;
                    r.error = "后台扫描异常: " + t;
                    AutoScan.markScanComplete(getApplicationContext());
                }
            }
            finishSilently(r);
        }, "silent-scan-rust");
        worker.start();
        return START_NOT_STICKY;
    }

    private void finishSilently(RustScanner.Result r) {
        if (!finished.compareAndSet(false, true)) return;
        if (r != null && r.cancelled && pauseRequested
                && (r.error == null || r.error.isEmpty())) {
            r.error = "已暂停";
        }
        running = false;
        ScanBus.markFinished(r, true);
        uiHandler.post(() -> {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } catch (Throwable ignored) {
            }
            stopSelf();
        });
    }

    @Override
    public void onDestroy() {
        if (running) {
            RustScanner.cancel(taskId);
            RustScanner.Result r = new RustScanner.Result();
            r.ok = false;
            r.cancelled = true;
            r.error = "后台静默扫描已取消";
            finishSilently(r);
        }
        if (active == this) active = null;
        if (worker != null) {
            try {
                worker.interrupt();
            } catch (Throwable ignored) {
            }
            worker = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "后台静默扫描",
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.enableVibration(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private Notification buildNotification(int count) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_scan)
                .setContentTitle("整合包优化助手")
                .setContentText("正在后台静默扫描 " + count + " 个目录…")
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        return b.build();
    }

    @TargetApi(Build.VERSION_CODES.Q)
    private void startAsForeground(int count) {
        Notification n = buildNotification(count);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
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
}
