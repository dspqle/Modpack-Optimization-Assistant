package com.packoptimizer.app;

import android.content.Context;

/**
 * 扫描线程数设置：
 * 默认使用设备最大线程数（按物理/可见 CPU 核心数计算，不采用受 Android cgroup 配额影响的
 * available_parallelism 自动值），用户可通过滑动条只减不增。
 */
public final class ScanTuning {

    public static final String PREFS_NAME = "pack_optimizer_prefs";
    public static final String KEY_SCAN_THREADS = "scan_threads";

    private ScanTuning() {
    }

    /** 设备最大扫描线程数（CPU 核心数，上限 32） */
    public static int maxThreads() {
        int cpus = 1;
        try {
            cpus = Runtime.getRuntime().availableProcessors();
        } catch (Throwable ignored) {
        }
        try {
            java.io.File[] list = new java.io.File("/sys/devices/system/cpu").listFiles();
            if (list != null) {
                int n = 0;
                for (java.io.File f : list) {
                    String name = f.getName();
                    if (name.length() > 3 && name.startsWith("cpu")) {
                        boolean digits = true;
                        for (int i = 3; i < name.length(); i++) {
                            if (!Character.isDigit(name.charAt(i))) {
                                digits = false;
                                break;
                            }
                        }
                        if (digits) n++;
                    }
                }
                if (n > cpus) cpus = n;
            }
        } catch (Throwable ignored) {
        }
        if (cpus < 1) cpus = 1;
        if (cpus > 32) cpus = 32;
        return cpus;
    }

    /** 读取当前设置的扫描线程数：未设置或超过最大值时取最大线程数 */
    public static int threads(Context ctx) {
        int max = maxThreads();
        if (ctx == null) return max;
        int saved;
        try {
            saved = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getInt(KEY_SCAN_THREADS, 0);
        } catch (Throwable t) {
            saved = 0;
        }
        if (saved <= 0 || saved > max) return max;
        return saved;
    }

    /** 保存线程数：等于最大线程数时写 0（表示默认最大，适应设备变化） */
    public static void saveThreads(Context ctx, int threads) {
        if (ctx == null) return;
        int max = maxThreads();
        int v = Math.max(1, Math.min(threads, max));
        try {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_SCAN_THREADS, v >= max ? 0 : v)
                    .apply();
        } catch (Throwable ignored) {
        }
    }
}
