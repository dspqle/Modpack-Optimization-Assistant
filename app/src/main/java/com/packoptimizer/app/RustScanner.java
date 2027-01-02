package com.packoptimizer.app;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 整合包扫描 Rust 核心（libpackscanner.so）的 JNI 封装。
 * 多线程 root 枚举 + 实例检测均在 Rust 中完成，这里只负责调用与解析 TSV 结果。
 */
public final class RustScanner {

    private static volatile boolean loaded = false;
    private static volatile String loadError = "";
    /** 扫描串行锁：后台扫描暂停写断点与手动扫描续扫不会并发执行 */
    private static final Object SCAN_LOCK = new Object();
    private static volatile boolean scanning = false;
    private static final Set<Long> CANCEL_SET =
            Collections.newSetFromMap(new ConcurrentHashMap<Long, Boolean>());

    static {
        try {
            System.loadLibrary("packscanner");
            loaded = true;
        } catch (Throwable t) {
            String msg = t.getMessage();
            loadError = t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg);
        }
    }

    private RustScanner() {}

    public static boolean isAvailable() {
        return loaded;
    }

    /** 原生库加载失败时的原因（成功加载时为空字符串） */
    public static String loadError() {
        return loadError;
    }

    public static String version() {
        if (!loaded) return "";
        try {
            String v = nativeVersion();
            return v == null ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    private static native String nativeScan(String[] roots, String workDir, int threads, long taskId, boolean useGpu);
    private static native void nativeCancel(long taskId);
    private static native String nativeVersion();
    private static native int nativeProgress(long taskId);

    /** 扫描进度阶段：0=枚举目录 1=GPU 预处理 2=识别实例 3=生成结果 4=完成；-1 表示尚未开始/任务不匹配 */
    public static int progressPhase(long taskId) {
        int raw = progressRaw(taskId);
        return raw < 0 ? -1 : raw / 10000;
    }

    /** 当前阶段百分比（0-100） */
    public static int progressPercent(long taskId) {
        int raw = progressRaw(taskId);
        return raw < 0 ? 0 : (raw % 10000) / 10;
    }

    private static int progressRaw(long taskId) {
        if (!loaded || taskId == 0) return -1;
        try {
            return nativeProgress(taskId);
        } catch (Throwable t) {
            return -1;
        }
    }

    public static void cancel(long taskId) {
        if (!loaded || taskId == 0) return;
        CANCEL_SET.add(taskId);
        try {
            nativeCancel(taskId);
        } catch (Throwable ignored) {
        }
    }

    /** 是否有扫描正在执行（含暂停收尾写断点阶段） */
    public static boolean isScanning() {
        return scanning;
    }

    /** Java 侧提权进程轮询用：判断任务是否已被请求暂停/取消 */
    public static boolean isCancelRequested(long taskId) {
        return taskId != 0 && CANCEL_SET.contains(taskId);
    }

    public static class RootInfo {
        public String path = "";
        public boolean exists;
        public String error = "";
    }

    public static class InstanceInfo {
        public String name = "";
        public String mcVersion = "";
        public String loader = "";
        public String loaderVersion = "";
        public int modCount;
        public int disabledModCount;
        public int configCount;
        public boolean fclVersion;
        public boolean valid;
        public String invalidReason = "";
        public String versionPath = "";
        public String runPath = "";
        public String jarId = "";
        public boolean hasOptiFine;
        public List<String> modNames = new ArrayList<>();
        public List<String> disabledModNames = new ArrayList<>();
    }

    public static class Result {
        /** 原始 TSV（用于缓存到磁盘，下次进入页面直接恢复） */
        public String raw = "";
        public boolean ok = true;
        public boolean cancelled = false;
        public String error = "";
        public long elapsedMs;
        public long timestampMs;
        public int threads;
        public String scannerVersion = "";
        public String rawVersion = "";
        /** GPU 加速搜索状态（Vulkan 计算着色器） */
        public boolean gpuUsed;
        public boolean gpuAvailable;
        public int gpuCount;
        public String gpuName = "";
        public String gpuKind = "";
        public String gpuError = "";
        public List<RootInfo> roots = new ArrayList<>();
        public List<InstanceInfo> instances = new ArrayList<>();
    }

    /** 执行一次完整扫描（调用线程会被阻塞；多线程与 GPU 加速在 Rust 内部完成） */
    public static Result scan(List<String> roots, File workRoot, int threads, long taskId, boolean useGpu) {
        Result res = new Result();
        if (!loaded) {
            res.ok = false;
            res.error = "Rust 扫描库未加载" + (loadError.isEmpty() ? "" : "（" + loadError + "）");
            return res;
        }
        if (roots == null || roots.isEmpty()) {
            res.ok = false;
            res.error = "未提供启动器目录";
            return res;
        }
        synchronized (SCAN_LOCK) {
            scanning = true;
            long t0 = System.currentTimeMillis();
            try {
                String raw = nativeScan(roots.toArray(new String[0]), workRoot.getAbsolutePath(),
                        threads, taskId, useGpu);
                if (raw == null) {
                    res.ok = false;
                    res.error = "Rust 扫描核心未返回结果";
                    res.elapsedMs = System.currentTimeMillis() - t0;
                    return res;
                }
                res = parse(raw);
                if (res.elapsedMs <= 0) res.elapsedMs = System.currentTimeMillis() - t0;
                if (res.rawVersion.isEmpty()) res.rawVersion = version();
                return res;
            } catch (Throwable t) {
                res.ok = false;
                res.error = "Rust 扫描异常: " + t;
                res.elapsedMs = System.currentTimeMillis() - t0;
                return res;
            } finally {
                scanning = false;
                CANCEL_SET.remove(taskId);
            }
        }
    }

    /** 解析 Rust 输出的 TSV 结果（也用于读取缓存） */
    public static Result parse(String raw) {
        Result res = new Result();
        res.raw = raw == null ? "" : raw;
        if (raw == null || raw.isEmpty()) {
            res.ok = false;
            res.error = "空扫描结果";
            return res;
        }
        String[] lines = raw.split("\n", -1);
        for (String line : lines) {
            if (line.isEmpty()) continue;
            String[] f = line.split("\t", -1);
            switch (f[0]) {
                case "META":
                    if (f.length >= 7) {
                        try {
                            res.elapsedMs = Long.parseLong(f[1].trim());
                            res.threads = Integer.parseInt(f[2].trim());
                            res.cancelled = "1".equals(f[3].trim());
                            res.timestampMs = Long.parseLong(f[4].trim());
                            res.scannerVersion = f[5];
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    break;
                case "GPU":
                    if (f.length >= 7) {
                        res.gpuUsed = "1".equals(f[1].trim());
                        res.gpuAvailable = "1".equals(f[2].trim());
                        res.gpuCount = parseInt(f[3]);
                        res.gpuName = f[4];
                        res.gpuKind = f[5];
                        res.gpuError = f[6];
                    }
                    break;
                case "ERROR":
                    res.ok = false;
                    res.error = f.length > 1 ? f[1] : "未知扫描错误";
                    break;
                case "ROOT":
                    if (f.length >= 4) {
                        RootInfo ri = new RootInfo();
                        ri.path = f[1];
                        ri.exists = "1".equals(f[2].trim());
                        ri.error = f[3];
                        res.roots.add(ri);
                    }
                    break;
                case "INST":
                    if (f.length >= 17) {
                        InstanceInfo in = new InstanceInfo();
                        in.name = f[1];
                        in.mcVersion = f[2];
                        in.loader = f[3];
                        in.loaderVersion = f[4];
                        in.modCount = parseInt(f[5]);
                        in.disabledModCount = parseInt(f[6]);
                        in.configCount = parseInt(f[7]);
                        in.fclVersion = "1".equals(f[8].trim());
                        in.valid = "1".equals(f[9].trim());
                        in.invalidReason = f[10];
                        in.versionPath = f[11];
                        in.runPath = f[12];
                        in.jarId = f[13];
                        in.hasOptiFine = "1".equals(f[14].trim());
                        in.modNames = splitList(f[15]);
                        in.disabledModNames = splitList(f[16]);
                        res.instances.add(in);
                    }
                    break;
                default:
                    break;
            }
        }
        return res;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static List<String> splitList(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        for (String item : s.split("\u001e", -1)) {
            if (!item.isEmpty()) out.add(item);
        }
        return out;
    }
}
