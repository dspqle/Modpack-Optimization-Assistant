package com.packoptimizer.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 后台扫描调度与断点续扫状态：
 * - 进入 App（MainActivity 首次就绪）自动启动后台静默扫描；
 * - 进入扫描页时暂停后台扫描（Rust 保留已完成根目录的断点文件）；
 * - 关闭扫描页后按断点继续；手动扫描同样自动复用断点。
 */
public final class AutoScan {

    private static final String PREFS_NAME = "pack_optimizer_prefs";
    private static final String KEY_AUTO = "auto_silent_scan";
    private static final String KEY_PENDING = "scan_pending";
    private static final String KEY_ACTIVE_ROOTS = "scan_active_roots";
    private static final String KEY_CUSTOM_DIRS = "custom_launcher_dirs";

    private static final AtomicLong TASK_SEQ =
            new AtomicLong(System.currentTimeMillis());
    private static long lastStartAt = 0L;
    private static volatile boolean scanPageVisible = false;

    private AutoScan() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean autoEnabled(Context c) {
        return c != null && prefs(c).getBoolean(KEY_AUTO, true);
    }

    public static long nextTaskId() {
        long id = TASK_SEQ.incrementAndGet();
        return id == 0L ? TASK_SEQ.incrementAndGet() : id;
    }

    /** 默认扫描根目录：FCL 共有/私有、ZL 私有/共有 + 用户自定义目录 */
    public static List<String> defaultRoots(Context c) {
        Set<String> set = new LinkedHashSet<>();
        set.add(PrivilegedIO.FCL_SHARED);
        set.add(PrivilegedIO.FCL_PRIVATE);
        set.add(PrivilegedIO.ZL_PRIVATE);
        set.add(PrivilegedIO.cachedZlSharedPath());
        if (c != null) {
            String saved = prefs(c).getString(KEY_CUSTOM_DIRS, "");
            if (saved != null) {
                for (String line : saved.split("\\n")) {
                    String p = line.trim();
                    if (p.startsWith("/")) set.add(p);
                }
            }
        }
        return new ArrayList<>(set);
    }

    public static boolean hasPending(Context c) {
        return c != null && prefs(c).getBoolean(KEY_PENDING, false);
    }

    public static List<String> activeRoots(Context c) {
        List<String> out = new ArrayList<>();
        if (c == null) return out;
        String saved = prefs(c).getString(KEY_ACTIVE_ROOTS, "");
        if (saved == null) return out;
        for (String line : saved.split("\\n")) {
            String p = line.trim();
            if (p.startsWith("/") && !out.contains(p)) out.add(p);
        }
        return out;
    }

    /** 标记扫描开始：记录本次根目录并置为“未完成”，供暂停/关闭页面后续扫 */
    public static void markScanStarted(Context c, List<String> roots) {
        if (c == null || roots == null || roots.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (String r : roots) {
            if (r == null || r.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(r.trim());
        }
        prefs(c).edit()
                .putBoolean(KEY_PENDING, true)
                .putString(KEY_ACTIVE_ROOTS, sb.toString())
                .apply();
    }

    /** 扫描正常完成（或明确失败）后清除未完成标记；断点文件由 Rust 核心在完成时清理 */
    public static void markScanComplete(Context c) {
        if (c == null) return;
        prefs(c).edit()
                .remove(KEY_PENDING)
                .remove(KEY_ACTIVE_ROOTS)
                .apply();
    }

    /** 扫描页可见状态：自动后台扫描在页面内不启动/不恢复，避免与页面操作冲突 */
    public static void setScanPageVisible(boolean visible) {
        scanPageVisible = visible;
    }

    public static boolean isScanPageVisible() {
        return scanPageVisible;
    }

    private static boolean canStart(Context c, boolean needAuto) {
        if (c == null) return false;
        if (needAuto && !autoEnabled(c)) return false;
        if (scanPageVisible) return false;
        if (!PrivilegedIO.isReady()) return false;
        if (!RustScanner.isAvailable()) return false;
        if (ScanBus.isRunning() || RustScanner.isScanning()) return false;
        return true;
    }

    /** 启动后台静默扫描服务；roots 为空时使用默认根目录 */
    public static boolean startSilent(Context c, List<String> roots) {
        if (!canStart(c, false)) return false;
        List<String> target = new ArrayList<>();
        if (roots != null) {
            for (String r : roots) {
                if (r != null && r.trim().startsWith("/") && !target.contains(r.trim())) {
                    target.add(r.trim());
                }
            }
        }
        if (target.isEmpty()) target = defaultRoots(c);
        if (target.isEmpty()) return false;
        long now = System.currentTimeMillis();
        synchronized (AutoScan.class) {
            if (now - lastStartAt < 1200L) return false;
            if (ScanBus.isRunning() || RustScanner.isScanning()) return false;
            long id = nextTaskId();
            Intent svc = new Intent(c, ScanService.class)
                    .setAction(ScanService.ACTION_SILENT_SCAN)
                    .putStringArrayListExtra(ScanService.EXTRA_ROOTS, new ArrayList<>(target))
                    .putExtra(ScanService.EXTRA_TASK_ID, id)
                    .putExtra(ScanService.EXTRA_AUTO, true);
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(svc);
                else c.startService(svc);
                lastStartAt = now;
                markScanStarted(c, target);
                return true;
            } catch (Throwable t) {
                lastStartAt = 0L;
                return false;
            }
        }
    }

    /** 进入 App：有断点则续扫，否则从头后台扫描 */
    public static void startBackgroundOnAppEntry(Context c) {
        if (!canStart(c, true)) return;
        List<String> roots = hasPending(c) ? activeRoots(c) : Collections.<String>emptyList();
        if (roots.isEmpty()) roots = defaultRoots(c);
        startSilent(c, roots);
    }

    /** 关闭扫描页/权限恢复后：仅当存在未完成的扫描记录时继续扫描 */
    public static void resumeIfPending(Context c) {
        if (!hasPending(c)) return;
        if (!canStart(c, false)) return;
        List<String> roots = activeRoots(c);
        if (roots.isEmpty()) roots = defaultRoots(c);
        startSilent(c, roots);
    }

    /** 进入扫描页：停止后台扫描（Rust 会将已完成根目录写入断点文件） */
    public static void pauseForScanPage(Context c) {
        ScanService.pauseRunning();
    }
}
