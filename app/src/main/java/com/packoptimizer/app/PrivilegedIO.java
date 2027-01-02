package com.packoptimizer.app;

import android.content.pm.PackageManager;

import rikka.shizuku.Shizuku;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 通过 Root(su) 或 Shizuku 以高权限访问启动器私有目录。
 * 权限策略：Root 可用时直接使用 Root 并跳过 Shizuku；否则强制要求 Shizuku 授权。
 */
public final class PrivilegedIO {

    public static final String FCL_SHARED = "/storage/emulated/0/FCL/.minecraft";
    public static final String FCL_PRIVATE = "/storage/emulated/0/Android/data/com.tungsten.fcl/files/.minecraft";
    public static final String ZL_PRIVATE = "/storage/emulated/0/Android/data/com.movtery.zalithlauncher.v2/files/.minecraft";
    /**
     * ZL 共有（公共）目录：ZL2 没有固定的公共游戏目录，默认使用私有目录，
     * 公共目录由用户在「游戏路径管理 → 添加新路径」中从 /storage/emulated/0 选取。
     * 这里给出常见路径，并在提权就绪后自动探测实际存在的公共 .minecraft 目录。
     */
    public static final String ZL_SHARED = "/storage/emulated/0/ZalithLauncher/.minecraft";
    public static final String[] ZL_SHARED_CANDIDATES = {
            ZL_SHARED,
            "/storage/emulated/0/ZalithLauncher2/.minecraft",
            "/storage/emulated/0/games/.minecraft",
            "/storage/emulated/0/.minecraft"
    };
    /** FCL 启动器日志目录（FCLPath.LOG_DIR）与最新游戏日志（FCLPath.LATEST_GAME_LOG） */
    public static final String FCL_LOG_DIR = "/storage/emulated/0/FCL/log";
    public static final String FCL_LATEST_GAME_LOG = FCL_LOG_DIR + "/latest_game.log";

    public static final String[] LAUNCHER_DIRS = {FCL_SHARED, FCL_PRIVATE, ZL_PRIVATE, ZL_SHARED};
    public static final String[] LAUNCHER_LABELS = {"FCL 共有目录", "FCL 私有目录", "ZL 私有目录", "ZL 共有目录"};

    public static final int MODE_NONE = 0;
    public static final int MODE_ROOT = 1;
    public static final int MODE_SHIZUKU = 2;

    public static volatile int mode = MODE_NONE;
    /** Shizuku 服务运行身份 UID：0=Root，2000=Shell，-1=尚未探测 */
    private static volatile int shizukuUid = -1;
    /** 自动探测到的 ZL 共有目录缓存 */
    private static volatile String zlSharedResolved = null;

    private static final int MAX_SINGLE_FILE = 256 * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 3L * 1024 * 1024 * 1024;
    private static final int MAX_FILES = 30000;

    private PrivilegedIO() {}

    public static String q(String path) {
        return "'" + path.replace("'", "'\\''") + "'";
    }

    public static String modeLabel() {
        switch (mode) {
            case MODE_ROOT: return "Root 权限（已跳过 Shizuku）";
            case MODE_SHIZUKU:
                if (shizukuUid == 0) return "Shizuku 权限（Root 身份）";
                if (shizukuUid > 0) return "Shizuku 权限（Shell 身份）";
                return "Shizuku 权限";
            default: return "未授权";
        }
    }

    /** 检测 su Root 权限（依次探测 PATH 与常见 su 路径，授权被拒时不再重复弹窗） */
    public static boolean detectRoot() {
        String[] candidates = {"su", "/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su"};
        for (String su : candidates) {
            try {
                Process p = new ProcessBuilder(su, "-c", "id").start();
                String out = drainToString(p, 4096, 5000);
                p.waitFor(5, TimeUnit.SECONDS);
                return out.contains("uid=0");
            } catch (IOException notFound) {
                // 当前路径没有 su，继续尝试下一个候选路径
            } catch (Throwable t) {
                return false;
            }
        }
        return false;
    }

    /** 检测 Shizuku 服务 Binder 是否已就绪（已安装并启动服务） */
    public static boolean shizukuBinderReady() {
        try {
            return Shizuku.pingBinder() && Shizuku.getBinder() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 检测 Shizuku 是否已授权且服务存活 */
    public static boolean shizukuGranted() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    && Shizuku.getBinder() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean enableRoot() {
        if (detectRoot()) {
            mode = MODE_ROOT;
            return true;
        }
        return false;
    }

    public static boolean enableShizuku() {
        if (shizukuGranted()) {
            mode = MODE_SHIZUKU;
            return true;
        }
        return false;
    }

    public static boolean isReady() {
        return mode == MODE_ROOT || (mode == MODE_SHIZUKU && shizukuGranted());
    }

    /** Shizuku 服务以 Root（UID 0）身份运行 */
    public static boolean isShizukuRoot() {
        return mode == MODE_SHIZUKU && shizukuUid == 0;
    }

    public static int shizukuUid() {
        return shizukuUid;
    }

    /** 在后台线程探测 Shizuku 服务的运行身份（Root UID 0 / Shell UID 2000） */
    public static int detectShizukuIdentity() {
        if (mode != MODE_SHIZUKU || !shizukuGranted()) {
            return -1;
        }
        try {
            int uid = Shizuku.getUid();
            if (uid >= 0) {
                shizukuUid = uid;
                return uid;
            }
        } catch (Throwable ignored) {
            // 回退到 id 命令探测
        }
        try {
            String out = exec("id", 5000);
            Matcher m = Pattern.compile("uid=(\\d+)").matcher(out);
            if (m.find()) {
                shizukuUid = Integer.parseInt(m.group(1));
            }
        } catch (Throwable ignored) {
        }
        return shizukuUid;
    }

    private static Process launch(String cmd) throws IOException {
        if (mode == MODE_ROOT) {
            return new ProcessBuilder("su", "-c", cmd).start();
        }
        if (mode == MODE_SHIZUKU && shizukuGranted()) {
            // 统一使用绝对路径 /system/bin/sh；Shizuku Shell 身份即可访问共享存储与 Android/data
            return openShizukuProcess(new String[]{"/system/bin/sh", "-c", cmd});
        }
        throw new IOException("尚未获取 Root 或 Shizuku 权限");
    }

    /**
     * 启动 Shizuku 远程进程并立即校验三条流通道。
     * ShizukuRemoteProcess 在进程运行期间取流可能抛出 RuntimeException，这里统一转换为 IOException，
     * 避免异常越过 JNI 边界变成无信息的“提权扫描命令执行异常”。
     */
    private static Process openShizukuProcess(String[] argv) throws IOException {
        Process p;
        try {
            p = Shizuku.newProcess(argv, null, null);
        } catch (Throwable t) {
            throw new IOException("Shizuku 启动进程失败: " + t, t);
        }
        try {
            p.getInputStream();
            p.getErrorStream();
            p.getOutputStream();
        } catch (Throwable t) {
            try { p.destroy(); } catch (Throwable ignored) {}
            throw new IOException("Shizuku 进程通道初始化失败: " + t, t);
        }
        return p;
    }

    /** 等待线程句柄：规避 ShizukuRemoteProcess.exitValue / waitFor(timeout) 抛 RuntimeException 的问题 */
    private static final class ProcWait {
        final Object lock = new Object();
        boolean done;
        int exitCode = Integer.MIN_VALUE;
        Throwable error;
    }

    private static ProcWait startWait(final Process p) {
        final ProcWait w = new ProcWait();
        Thread t = new Thread(() -> {
            int code = Integer.MIN_VALUE;
            Throwable err = null;
            try {
                code = p.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                err = e;
            } catch (Throwable t2) {
                err = t2;
            }
            synchronized (w.lock) {
                w.exitCode = code;
                w.error = err;
                w.done = true;
                w.lock.notifyAll();
            }
        }, "pio-wait");
        t.setDaemon(true);
        t.start();
        return w;
    }

    /**
     * 等待进程结束（阻塞 waitFor 线程），支持超时与扫描取消。
     * 超时或取消时销毁远端进程；返回的 ProcWait 中 done/exitCode 为最终状态。
     */
    private static ProcWait waitProcess(Process p, long timeoutMs, long taskId, boolean[] cancelledOut) {
        ProcWait w = startWait(p);
        long deadline = System.currentTimeMillis() + Math.max(100L, timeoutMs);
        boolean cancelled = false;
        boolean done;
        synchronized (w.lock) {
            while (!w.done) {
                if (taskId != 0 && RustScanner.isCancelRequested(taskId)) {
                    cancelled = true;
                    break;
                }
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) break;
                try {
                    w.lock.wait(Math.min(rem, taskId != 0 ? 40 : 150));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            done = w.done;
        }
        if (!done) {
            try { p.destroy(); } catch (Throwable ignored) {}
            long until = System.currentTimeMillis() + 400;
            synchronized (w.lock) {
                while (!w.done) {
                    long rem = until - System.currentTimeMillis();
                    if (rem <= 0) break;
                    try { w.lock.wait(rem); } catch (InterruptedException e) { break; }
                }
                done = w.done;
            }
        }
        if (cancelledOut != null) cancelledOut[0] = cancelled;
        return w;
    }

    private static String drainToString(Process p, int limit, long timeoutMs) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread t1;
        Thread t2;
        try {
            t1 = drainAsync(p.getInputStream(), out, limit);
            t2 = drainAsync(p.getErrorStream(), err, limit);
        } catch (Throwable t) {
            try { p.destroy(); } catch (Throwable ignored) {}
            throw new IOException("读取提权进程输出流失败: " + t, t);
        }
        ProcWait w = waitProcess(p, timeoutMs, 0, null);
        try { t1.join(1000); } catch (InterruptedException ignored) {}
        try { t2.join(1000); } catch (InterruptedException ignored) {}
        if (!w.done) {
            try { p.destroy(); } catch (Throwable ignored) {}
        }
        String s = new String(out.toByteArray(), StandardCharsets.UTF_8);
        if (s.trim().isEmpty()) s = new String(err.toByteArray(), StandardCharsets.UTF_8);
        if (w.error != null && s.trim().isEmpty()) {
            s = "进程等待异常: " + w.error;
        }
        return s;
    }

    private static Thread drainAsync(final InputStream in, final ByteArrayOutputStream out, final int limit) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            try {
                while (total < limit && (n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    total += n;
                }
            } catch (IOException ignored) {
            }
        }, "pio-drain");
        t.setDaemon(true);
        t.start();
        return t;
    }

    public static String exec(String cmd, long timeoutMs) throws IOException {
        return drainToString(launch(cmd), 512 * 1024, timeoutMs);
    }

    public static boolean exists(String path) {
        try {
            return exec("test -e " + q(path) + " && echo 1", 5000).contains("1");
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isDir(String path) {
        try {
            return exec("test -d " + q(path) + " && echo 1", 5000).contains("1");
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean canWrite(String path) {
        try {
            return exec("test -w " + q(path) + " && echo 1", 5000).contains("1");
        } catch (Throwable t) {
            return false;
        }
    }

    public static List<String> listDir(String path) throws IOException {
        String out = exec("ls -1 " + q(path), 10000);
        List<String> list = new ArrayList<>();
        for (String s : out.split("\n")) {
            s = s.trim();
            if (!s.isEmpty()) list.add(s);
        }
        return list;
    }

    public static String readText(String path, int maxBytes) throws IOException {
        return exec("head -c " + maxBytes + " " + q(path), 8000);
    }

    /** 读取文件末尾 maxBytes 字节（游戏日志/崩溃报告诊断用） */
    public static String readTail(String path, int maxBytes) throws IOException {
        return exec("tail -c " + maxBytes + " " + q(path) + " 2>/dev/null", 8000);
    }

    /** 返回目录下最近修改的文件名（无则返回空串） */
    public static String latestFile(String dir) {
        try {
            return exec("ls -t " + q(dir) + " 2>/dev/null | head -1", 5000).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    public static void mkdirs(String path) throws IOException {
        exec("mkdir -p " + q(path), 6000);
    }

    /** 将高权限远端目录完整复制到本地工作目录（tar 流） */
    public static void copyDirToLocal(String remote, File local) throws IOException {
        if (!local.exists() && !local.mkdirs()) throw new IOException("无法创建本地目录: " + local);
        Process p = launch("tar -C " + q(remote) + " -cf - . 2>/dev/null");
        try {
            untar(p.getInputStream(), local);
            ProcWait w = waitProcess(p, 60000, 0, null);
            if (!w.done) throw new IOException("读取远端目录超时");
        } catch (RuntimeException e) {
            throw new IOException("读取远端目录失败: " + e, e);
        } finally {
            try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    /** 将本地工作目录中的指定变更文件写回高权限远端目录 */
    public static void syncFilesToRemote(File local, String remote, Set<String> relPaths) throws IOException {
        if (relPaths == null || relPaths.isEmpty()) return;
        mkdirs(remote);
        List<String> safe = new ArrayList<>();
        for (String p : relPaths) {
            if (p == null || p.isEmpty() || p.startsWith("/") || p.contains("..")) continue;
            File f = new File(local, p);
            if (f.exists()) safe.add(p);
        }
        for (int i = 0; i < safe.size(); i += 40) {
            List<String> batch = safe.subList(i, Math.min(i + 40, safe.size()));
            StringBuilder args = new StringBuilder();
            for (String s : batch) args.append(' ').append(q(s));
            Process pack = launch("tar -C " + q(local.getAbsolutePath()) + " -cf -" + args + " 2>/dev/null");
            Process unpack = launch("tar -C " + q(remote) + " -xf -");
            try {
                pipe(pack.getInputStream(), unpack.getOutputStream());
                pack.getInputStream().close();
                unpack.getOutputStream().close();
                String err = readErr(unpack.getErrorStream());
                ProcWait w = waitProcess(unpack, 60000, 0, null);
                if (!w.done || w.exitCode != 0) throw new IOException("写回失败: " + err.trim());
            } catch (RuntimeException e) {
                throw new IOException("写回通道异常: " + e, e);
            } finally {
                try { pack.destroy(); } catch (Throwable ignored) {}
                try { unpack.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    /** 删除高权限远端目录中的指定文件（disabled.json 重命名后清理旧的 .jar） */
    public static void removeRemoteFiles(String remote, Set<String> relPaths) throws IOException {
        if (relPaths == null || relPaths.isEmpty()) return;
        List<String> safe = new ArrayList<>();
        for (String p : relPaths) {
            if (p == null || p.isEmpty() || p.startsWith("/") || p.contains("..")) continue;
            safe.add(p);
        }
        for (int i = 0; i < safe.size(); i += 40) {
            List<String> batch = safe.subList(i, Math.min(i + 40, safe.size()));
            StringBuilder cmd = new StringBuilder("rm -f --");
            for (String s : batch) {
                cmd.append(' ').append(q(remote.endsWith("/") ? remote + s : remote + "/" + s));
            }
            String out = exec(cmd.toString(), 30000);
            // exec 在命令失败时通常返回空；rm -f 不存在文件也返回 0
            if (out != null && out.contains("Permission denied")) {
                throw new IOException("无法删除实例中的旧文件: " + out.trim());
            }
        }
    }

    private static String readErr(InputStream in) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        Thread t = drainAsync(in, bos, 8192);
        try { t.join(3000); } catch (InterruptedException ignored) {}
        return bos.toString(StandardCharsets.UTF_8);
    }

    private static void pipe(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        out.flush();
    }

    private static void untar(InputStream in, File dest) throws IOException {
        byte[] block = new byte[512];
        long total = 0;
        int count = 0;
        while (true) {
            if (!readFully(in, block)) break;
            boolean zero = true;
            for (byte b : block) { if (b != 0) { zero = false; break; } }
            if (zero) break;

            String name = octalStr(block, 0, 100);
            String prefix = octalStr(block, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            long size = octalLong(block, 124, 12);
            char type = (char) block[156];
            if (name.isEmpty() || name.startsWith("/") || name.contains("..")) {
                skipFully(in, pad(size));
                continue;
            }
            if (size > MAX_SINGLE_FILE || total + size > MAX_TOTAL_BYTES || count > MAX_FILES) {
                throw new IOException("整合包体积超出安全上限");
            }
            File target = new File(dest, name);
            if (!target.getCanonicalPath().startsWith(dest.getCanonicalPath() + File.separator)
                    && !target.getCanonicalPath().equals(dest.getCanonicalPath())) {
                throw new IOException("非法压缩包路径: " + name);
            }
            if (type == '5') {
                if (!target.exists() && !target.mkdirs()) throw new IOException("无法创建目录: " + name);
                skipFully(in, pad(size));
            } else if (type == '0' || type == '\0') {
                File parent = target.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("无法创建目录: " + parent);
                }
                try (OutputStream os = new FileOutputStream(target)) {
                    copyN(in, os, size);
                }
                skipFully(in, pad(size));
                total += size;
                count++;
            } else {
                skipFully(in, size + pad(size));
            }
        }
    }

    private static long pad(long size) {
        return (512 - (size % 512)) % 512;
    }

    private static boolean readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n == -1) return off > 0;
            off += n;
        }
        return true;
    }

    private static void skipFully(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) {
                if (in.read() == -1) throw new IOException("tar 数据意外结束");
                n--;
            } else n -= s;
        }
    }

    private static void copyN(InputStream in, OutputStream out, long n) throws IOException {
        byte[] buf = new byte[16384];
        while (n > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, n));
            if (r == -1) throw new IOException("tar 文件数据不完整");
            out.write(buf, 0, r);
            n -= r;
        }
    }

    private static String octalStr(byte[] b, int off, int len) {
        String s = new String(b, off, len, StandardCharsets.US_ASCII).trim();
        int z = s.indexOf('\0');
        return z >= 0 ? s.substring(0, z) : s;
    }

    private static long octalLong(byte[] b, int off, int len) {
        String s = octalStr(b, off, len);
        if (s.isEmpty()) return 0;
        try {
            return Long.parseLong(s.trim(), 8);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 单个目录的访问探测结果 */
    public static class DirProbe {
        public boolean exists;
        public boolean readable;
        public boolean writable;
        public boolean denied;
        public String reason = "";

        public boolean available() {
            return exists && readable && !denied;
        }
    }

    /**
     * 一次高权限调用探测多个目录：是否存在、可列目录（可读）、可写、是否被权限拒绝。
     * 返回标志位：bit0=存在, bit1=可读(可列目录), bit2=可写, bit3=被权限拒绝。
     */
    public static Map<String, DirProbe> probeDirs(List<String> paths) throws IOException {
        Map<String, DirProbe> map = new LinkedHashMap<>();
        if (paths == null || paths.isEmpty()) return map;
        StringBuilder sb = new StringBuilder("for d in");
        for (String p : paths) sb.append(' ').append(q(p));
        sb.append("; do ");
        sb.append("if [ -d \"$d\" ]; then f=1; r=0; dn=0; msg=\"\"; ");
        sb.append("err=$(ls \"$d\" 2>&1 >/dev/null); ");
        sb.append("if [ $? -eq 0 ]; then r=1; else case \"$err\" in *ermission*|*permitted*|*EACCES*) dn=1; msg=permission_denied;; *) msg=$(printf '%s' \"$err\" | tr '\\t\\n' '  ');; esac; fi; ");
        sb.append("[ \"$r\" = 1 ] && f=$((f+2)); ");
        sb.append("[ \"$r\" = 1 ] && [ -w \"$d\" ] && f=$((f+4)); ");
        sb.append("[ \"$dn\" = 1 ] && f=$((f+8)); ");
        sb.append("printf 'D\\t%s\\t%s\\t%s\\n' \"$d\" \"$f\" \"$msg\"; ");
        sb.append("elif [ -e \"$d\" ]; then printf 'D\\t%s\\t0\\tnot_dir\\n' \"$d\"; ");
        sb.append("else err=$(ls -d \"$d\" 2>&1 >/dev/null); ");
        sb.append("case \"$err\" in *ermission*|*permitted*|*EACCES*) printf 'D\\t%s\\t8\\tpermission_denied\\n' \"$d\";; ");
        sb.append("*) printf 'D\\t%s\\t0\\tnot_found\\n' \"$d\";; esac; fi; done");
        String out = exec(sb.toString(), 20000);
        for (String line : out.split("\n")) {
            if (!line.startsWith("D\t")) continue;
            String[] parts = line.split("\t", 4);
            if (parts.length < 3) continue;
            String path = parts[1];
            int f;
            try {
                f = Integer.parseInt(parts[2].trim());
            } catch (NumberFormatException ignored) {
                continue;
            }
            DirProbe d = new DirProbe();
            d.exists = (f & 1) != 0;
            d.readable = (f & 2) != 0;
            d.writable = (f & 4) != 0;
            d.denied = (f & 8) != 0;
            d.reason = parts.length >= 4 ? parts[3].trim() : "";
            if (d.denied && d.reason.isEmpty()) d.reason = "permission_denied";
            if (!d.exists && d.denied) d.reason = "permission_denied";
            if (!d.exists && d.reason.isEmpty()) d.reason = "not_found";
            map.put(path, d);
        }
        return map;
    }

    /** 一次高权限调用获取多个目录的存在/可写状态：值 bit0=存在，bit1=可写 */
    public static Map<String, Integer> dirStatus(List<String> paths) throws IOException {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (Map.Entry<String, DirProbe> e : probeDirs(paths).entrySet()) {
            DirProbe p = e.getValue();
            int v = p.exists ? (p.writable && !p.denied ? 3 : 1) : 0;
            map.put(e.getKey(), v);
        }
        return map;
    }

    /** 最近一次自动探测到的 ZL 共有目录（未探测时返回默认候选 ZL_SHARED） */
    public static String cachedZlSharedPath() {
        String p = zlSharedResolved;
        return (p != null && !p.isEmpty()) ? p : ZL_SHARED;
    }

    /**
     * 自动探测 ZL 共有目录：依次检查常见候选路径与 /storage/emulated/0/ 下的一级公共
     * .minecraft 目录（排除 FCL），找到即缓存并返回；未找到返回默认候选 ZL_SHARED。
     */
    public static String resolveZlShared() {
        String cached = zlSharedResolved;
        if (cached != null && !cached.isEmpty() && isDir(cached)) return cached;
        if (!isReady()) return ZL_SHARED;
        try {
            StringBuilder sb = new StringBuilder("for d in");
            for (String p : ZL_SHARED_CANDIDATES) sb.append(' ').append(q(p));
            sb.append("; do [ -d \"$d\" ] && { printf '%s\\n' \"$d\"; exit 0; }; done; ");
            sb.append("for d in /storage/emulated/0/*/.minecraft; do [ -d \"$d\" ] || continue; ");
            sb.append("case \"$d\" in /storage/emulated/0/FCL/*) continue;; esac; ");
            sb.append("printf '%s\\n' \"$d\"; exit 0; done; true");
            String out = exec(sb.toString(), 12000);
            for (String line : out.split("\n")) {
                String p = line.trim();
                if (p.startsWith("/") && p.endsWith("/.minecraft")) {
                    zlSharedResolved = p;
                    return p;
                }
            }
        } catch (Throwable ignored) {
        }
        return ZL_SHARED;
    }

    /**
     * 供 Rust 扫描核心调用：以 Root / Shizuku 权限执行枚举脚本并返回完整字节输出。
     * 脚本通过标准输入送入 `sh -s`，避免超长命令行参数在 su -c 下失败；
     * 过程错误不会抛异常，而是以 `#ERROR\t<原因>\n` 返回，方便日志直接显示。
     */
    public static byte[] execScan(String script, long timeoutMs) {
        return execScan(script, timeoutMs, 0L);
    }

    public static byte[] execScan(String script, long timeoutMs, long taskId) {
        try {
            return execScanInternal(script, timeoutMs, taskId);
        } catch (Throwable t) {
            return scanError("提权执行异常: " + t);
        }
    }

    private static byte[] execScanInternal(String script, long timeoutMs, long taskId) {
        final int limit = 64 * 1024 * 1024;
        Process p;
        try {
            if (!isReady()) return scanError("尚未获取 Root 或 Shizuku 权限");
            if (mode == MODE_ROOT) {
                p = new ProcessBuilder("su", "-c", "sh -s").start();
            } else if (mode == MODE_SHIZUKU && shizukuGranted()) {
                p = openShizukuProcess(new String[]{"/system/bin/sh", "-s"});
            } else {
                return scanError("尚未获取 Root 或 Shizuku 权限");
            }
        } catch (Throwable t) {
            return scanError("启动提权进程失败: " + t);
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        InputStream in;
        InputStream errIn;
        OutputStream os;
        try {
            in = p.getInputStream();
            errIn = p.getErrorStream();
            os = p.getOutputStream();
        } catch (Throwable t) {
            try { p.destroy(); } catch (Throwable ignored) {}
            return scanError("获取提权进程通道失败: " + t);
        }
        Thread t1 = drainAsync(in, out, limit);
        Thread t2 = drainAsync(errIn, err, 1024 * 1024);
        try {
            os.write(script.getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.close();
        } catch (Throwable ignored) {
            // 写入失败时继续等待进程退出，稍后用 stderr 给出原因
        }

        boolean[] cancelled = new boolean[1];
        ProcWait w = waitProcess(p, Math.max(1000L, timeoutMs), taskId, cancelled);
        if (cancelled[0]) {
            // 暂停扫描：终止提权枚举进程，由 Rust 保留已完成根目录的断点并返回
            try { p.destroy(); } catch (Throwable ignored) {}
            try { t1.join(1200); } catch (InterruptedException ignored) {}
            try { t2.join(300); } catch (InterruptedException ignored) {}
            return "#CANCELLED".getBytes(StandardCharsets.UTF_8);
        }
        if (!w.done) {
            try { p.destroy(); } catch (Throwable ignored) {}
        }
        try { t1.join(3000); } catch (InterruptedException ignored) {}
        try { t2.join(1000); } catch (InterruptedException ignored) {}
        if (out.size() >= limit) return scanError("扫描输出超过安全上限");
        if (out.size() == 0) {
            String e = new String(err.toByteArray(), StandardCharsets.UTF_8).trim();
            if (!e.isEmpty()) return scanError(e);
            if (w.error != null) return scanError("进程等待异常: " + w.error);
            if (!w.done) return scanError("提权扫描命令执行超时");
        }
        return out.toByteArray();
    }

    private static byte[] scanError(String message) {
        String clean = (message == null || message.isEmpty()) ? "未知错误" : message;
        clean = clean.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
        if (clean.length() > 300) clean = clean.substring(0, 300);
        return ("#ERROR\t" + clean + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
