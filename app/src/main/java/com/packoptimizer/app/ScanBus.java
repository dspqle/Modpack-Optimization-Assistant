package com.packoptimizer.app;

/** 进程内后台扫描状态总线：连接 ScanService 与 InstanceActivity */
public final class ScanBus {

    public interface Listener {
        void onScanStateChanged(boolean running, boolean silent);

        void onScanFinished(RustScanner.Result result, boolean silent);
    }

    private static volatile Listener listener;
    private static volatile boolean running;
    private static volatile boolean silent;
    private static volatile long taskId;

    private ScanBus() {}

    public static void setListener(Listener l) {
        listener = l;
    }

    public static void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    public static boolean isRunning() {
        return running;
    }

    public static boolean isSilentRunning() {
        return running && silent;
    }

    public static long currentTaskId() {
        return taskId;
    }

    static void markStarted(long id, boolean isSilent) {
        running = true;
        taskId = id;
        silent = isSilent;
        Listener l = listener;
        if (l != null) l.onScanStateChanged(true, isSilent);
    }

    static void markFinished(RustScanner.Result result, boolean isSilent) {
        running = false;
        silent = false;
        Listener l = listener;
        if (l != null) l.onScanFinished(result, isSilent);
    }
}
