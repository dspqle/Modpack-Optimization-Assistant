package com.packoptimizer.app;

import android.content.pm.PackageManager;

import rikka.shizuku.Shizuku;

import java.io.BufferedInputStream;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 通过 Root(su) 或 Shizuku 以高权限访问启动器私有目录。
 * 权限策略：Root 可用时直接使用 Root 并跳过 Shizuku；否则强制要求 Shizuku 授权。
 */
public final class PrivilegedIO {

    public static final String FCL_SHARED = "/storage/emulated/0/FCL/.minecraft";
    public static final String FCL_PRIVATE = "/storage/emulated/0/Android/data/com.tungsten.fcl/files/.minecraft";
    public static final String ZL_PRIVATE = "/storage/emulated/0/Android/data/com.movtery.zalithlauncher.v2/files/.minecraft";
    /** FCL 启动器日志目录（FCLPath.LOG_DIR）与最新游戏日志（FCLPath.LATEST_GAME_LOG） */
    public static final String FCL_LOG_DIR = "/storage/emulated/0/FCL/log";
    public static final String FCL_LATEST_GAME_LOG = FCL_LOG_DIR + "/latest_game.log";

    public static final String[] LAUNCHER_DIRS = {FCL_SHARED, FCL_PRIVATE, ZL_PRIVATE};
    public static final String[] LAUNCHER_LABELS = {"FCL 共有目录", "FCL 私有目录", "ZL 私有目录"};

    public static final int MODE_NONE = 0;
    public static final int MODE_ROOT = 1;
    public static final int MODE_SHIZUKU = 2;

    public static volatile int mode = MODE_NONE;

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
            case MODE_SHIZUKU: return "Shizuku 权限";
            default: return "未授权";
        }
    }

    /** 检测 su Root 权限 */
    public static boolean detectRoot() {
        try {
            Process p = new ProcessBuilder("su", "-c", "id").start();
            String out = drainToString(p, 4096, 5000);
            p.waitFor(5, TimeUnit.SECONDS);
            return out.contains("uid=0");
        } catch (Throwable t) {
            return false;
        }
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

    private static Process launch(String cmd) throws IOException {
        if (mode == MODE_ROOT) {
            return new ProcessBuilder("su", "-c", cmd).start();
        }
        if (mode == MODE_SHIZUKU && shizukuGranted()) {
            return Shizuku.newProcess(new String[]{"sh", "-c", cmd}, null, null);
        }
        throw new IOException("尚未获取 Root 或 Shizuku 权限");
    }

    private static String drainToString(Process p, int limit, long timeoutMs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread t1 = drainAsync(p.getInputStream(), out, limit);
        Thread t2 = drainAsync(p.getErrorStream(), err, limit);
        try {
            p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        try { t1.join(1000); } catch (InterruptedException ignored) {}
        try { t2.join(1000); } catch (InterruptedException ignored) {}
        if (p.isAlive()) p.destroy();
        String s = new String(out.toByteArray(), StandardCharsets.UTF_8);
        if (s.trim().isEmpty()) s = new String(err.toByteArray(), StandardCharsets.UTF_8);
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
        untar(p.getInputStream(), local);
        try {
            if (!p.waitFor(60, TimeUnit.SECONDS)) p.destroy();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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
                boolean done = unpack.waitFor(60, TimeUnit.SECONDS);
                if (!done || unpack.exitValue() != 0) throw new IOException("写回失败: " + err.trim());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("写回被中断", e);
            } finally {
                pack.destroy();
                unpack.destroy();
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

    /** 一次高权限调用获取多个目录的存在/可写状态：值 bit0=存在，bit1=可写 */
    public static Map<String, Integer> dirStatus(List<String> paths) throws IOException {
        StringBuilder sb = new StringBuilder("for d in");
        for (String p : paths) sb.append(' ').append(q(p));
        sb.append("; do if [ -d \"$d\" ]; then if [ -w \"$d\" ]; then printf 'D\\t%s\\t3\\n' \"$d\"; else printf 'D\\t%s\\t1\\n' \"$d\"; fi; else printf 'D\\t%s\\t0\\n' \"$d\"; fi; done");
        String out = exec(sb.toString(), 15000);
        Map<String, Integer> map = new LinkedHashMap<>();
        for (String line : out.split("\n")) {
            if (!line.startsWith("D\t")) continue;
            int last = line.lastIndexOf('\t');
            if (last <= 2) continue;
            String path = line.substring(2, last);
            try {
                map.put(path, Integer.parseInt(line.substring(last + 1).trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return map;
    }

    /** 单个实例的扫描元数据（按 FCL 版本解析规则补充） */
    public static class InstanceMeta {
        /** V = FCL/ZL 版本目录(versions/<id>)，D = 普通实例目录 */
        public String type = "D";
        /** 实例所属的启动器目录（.minecraft 根目录） */
        public String rootDir = "";
        /** 实际运行目录：隔离版本为版本目录本身，未隔离版本为 .minecraft 根目录 */
        public String runDir = "";
        /** FCL 解析出的 jar 标识（json 的 jar 字段 / inheritsFrom 链 / 版本 id） */
        public String jarId = "";
        public boolean jarExists = false;
        /** 被 FCL 禁用/旧版后缀的模组文件名（.disabled / .old） */
        public final List<String> disabledMods = new ArrayList<>();
    }

    /** 批量扫描回调 */
    public interface ScanListener {
        void onRoot(String root, boolean exists);
        void onInstance(String remotePath, File mirror, List<String> jars, List<String> jsons,
                        InstanceMeta meta);
    }

    /**
     * 单次高权限 shell 调用扫描全部启动器目录：
     * 设备端一次性枚举候选实例并输出元数据，本地按同样的镜像结构落盘后交给识别引擎。
     */
    public static void batchScan(List<String> roots, File workRoot, ScanListener listener) throws IOException {
        if (!isReady()) throw new IOException("尚未获取 Root 或 Shizuku 权限");
        if (!workRoot.exists() && !workRoot.mkdirs()) throw new IOException("无法创建扫描缓存目录");
        StringBuilder cmd = new StringBuilder(SCAN_SCRIPT);
        for (String r : roots) cmd.append("\nscan_root ").append(q(r));
        cmd.append('\n');
        Process p = launch(cmd.toString());
        Thread errDrain = drainAsync(p.getErrorStream(), new ByteArrayOutputStream(), 1024 * 1024);
        Set<String> seen = new java.util.LinkedHashSet<>();
        int id = 0;
        String current = null;
        File currentDir = null;
        List<String> currentJars = new ArrayList<>();
        List<String> currentJsons = new ArrayList<>();
        InstanceMeta currentMeta = null;
        try {
            InputStream in = new BufferedInputStream(p.getInputStream(), 65536);
            ScanLineReader lr = new ScanLineReader(in);
            String line;
            while ((line = lr.readLine()) != null) {
                if (line.isEmpty()) continue;
                int tab = line.indexOf('\t');
                String tag = tab < 0 ? line : line.substring(0, tab);
                String rest = tab < 0 ? "" : line.substring(tab + 1);
                switch (tag) {
                    case "R": {
                        int t2 = rest.lastIndexOf('\t');
                        if (t2 > 0) {
                            String root = rest.substring(0, t2);
                            listener.onRoot(root, "1".equals(rest.substring(t2 + 1).trim()));
                        }
                        break;
                    }
                    case "I": {
                        // 格式: I\t<remotePath>\t<rootDir>\t<type>
                        int t3 = rest.lastIndexOf('\t');
                        int t2 = t3 > 0 ? rest.lastIndexOf('\t', t3 - 1) : -1;
                        InstanceMeta meta = new InstanceMeta();
                        if (t2 > 0 && t3 > t2) {
                            current = rest.substring(0, t2);
                            meta.rootDir = rest.substring(t2 + 1, t3);
                            meta.type = rest.substring(t3 + 1).trim();
                        } else {
                            current = rest;
                        }
                        if (meta.runDir.isEmpty()) meta.runDir = current;
                        currentMeta = meta;
                        currentDir = new File(workRoot, "m_" + (id++));
                        currentDir.mkdirs();
                        currentJars = new ArrayList<>();
                        currentJsons = new ArrayList<>();
                        break;
                    }
                    case "JID": {
                        // JID\t<versionId>\t<resolvedJarId>\t<exists 0|1>
                        if (currentMeta == null) break;
                        int t1 = rest.indexOf('\t');
                        int t2 = t1 > 0 ? rest.indexOf('\t', t1 + 1) : -1;
                        if (t1 > 0 && t2 > t1) {
                            currentMeta.jarId = rest.substring(t1 + 1, t2).trim();
                            currentMeta.jarExists = "1".equals(rest.substring(t2 + 1).trim());
                        }
                        break;
                    }
                    case "RUN":
                        if (currentMeta != null && !rest.trim().isEmpty()) currentMeta.runDir = rest.trim();
                        break;
                    case "JAR":
                        if (current != null && !rest.isEmpty()) currentJars.add(rest);
                        break;
                    case "JSON":
                        if (current != null && !rest.isEmpty()) currentJsons.add(rest);
                        break;
                    case "E":
                        if (current != null && currentDir != null && currentMeta != null) {
                            if (currentMeta.runDir.isEmpty()) currentMeta.runDir = current;
                            if (seen.add(current)) {
                                listener.onInstance(current, currentDir,
                                        new ArrayList<>(currentJars), new ArrayList<>(currentJsons),
                                        currentMeta);
                            } else ZipHelper.deleteRecursive(currentDir);
                        }
                        current = null;
                        currentDir = null;
                        currentMeta = null;
                        break;
                    case "X":
                        if (currentDir != null && safeRel(rest, false)) new File(currentDir, rest).mkdirs();
                        break;
                    case "F": {
                        int t2 = rest.lastIndexOf('\t');
                        long size = parseSize(rest, t2);
                        String name = t2 > 0 ? rest.substring(0, t2) : "";
                        File f = (currentDir != null && safeRel(name, false)) ? new File(currentDir, name) : null;
                        copyExact(in, size, f);
                        break;
                    }
                    case "V": {
                        int t2 = rest.lastIndexOf('\t');
                        long size = parseSize(rest, t2);
                        String rel = t2 > 0 ? rest.substring(0, t2) : "";
                        File f = (currentDir != null && safeRel(rel, true)) ? new File(currentDir, "versions/" + rel) : null;
                        copyExact(in, size, f);
                        break;
                    }
                    case "M":
                        if (currentDir != null && safeRel(rest, false)) {
                            String low = rest.toLowerCase(Locale.ROOT);
                            if (low.endsWith(".jar") || low.endsWith(".zip") || low.endsWith(".litemod")) {
                                touch(new File(currentDir, "mods/" + rest));
                            }
                        }
                        break;
                    case "MD":
                        // FCL ModManager 识别但已禁用的模组（.disabled / .old）
                        if (currentDir != null && safeRel(rest, false)) {
                            touch(new File(currentDir, "mods/" + rest));
                            if (currentMeta != null) currentMeta.disabledMods.add(rest);
                        }
                        break;
                    case "C":
                        if (currentDir != null && safeRel(rest, false) && !rest.startsWith(".")) {
                            touch(new File(currentDir, "config/" + rest));
                        }
                        break;
                    case "J":
                        if (currentDir != null && safeRel(rest, true)) {
                            touch(new File(currentDir, "versions/" + rest));
                        }
                        break;
                    case "L":
                    case "LS": {
                        if (currentDir == null) break;
                        String rel = libRel(rest);
                        if (rel != null) new File(currentDir, "libraries/" + rel).mkdirs();
                        break;
                    }
                    default:
                        break;
                }
            }
            boolean done = false;
            try {
                done = p.waitFor(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!done) p.destroy();
        } finally {
            p.destroy();
            try { errDrain.join(500); } catch (InterruptedException ignored) {}
        }
    }

    private static long parseSize(String rest, int tabIdx) throws IOException {
        if (tabIdx <= 0 || tabIdx + 1 >= rest.length()) throw new IOException("扫描数据格式异常");
        try {
            long size = Long.parseLong(rest.substring(tabIdx + 1).trim());
            if (size < 0 || size > 8L * 1024 * 1024) throw new IOException("元数据文件超出安全上限");
            return size;
        } catch (NumberFormatException e) {
            throw new IOException("扫描数据格式异常");
        }
    }

    private static boolean safeRel(String rel, boolean allowSlash) {
        if (rel == null || rel.isEmpty() || rel.startsWith("/") || rel.contains("..")) return false;
        return allowSlash || !rel.contains("/");
    }

    private static String libRel(String abs) {
        String p = abs.replace('\\', '/');
        int i = p.lastIndexOf("/libraries/");
        if (i < 0) return null;
        String rel = p.substring(i + "/libraries/".length());
        return safeRel(rel, true) ? rel : null;
    }

    private static void copyExact(InputStream in, long size, File target) throws IOException {
        OutputStream os = null;
        try {
            if (target != null) {
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                os = new BufferedOutputStream(new FileOutputStream(target));
            }
            byte[] buf = new byte[16384];
            long left = size;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n == -1) throw new IOException("扫描数据不完整");
                if (os != null) os.write(buf, 0, n);
                left -= n;
            }
        } finally {
            if (os != null) try { os.close(); } catch (IOException ignored) {}
        }
        int nl = in.read();
        if (nl == '\r') in.read();
    }

    private static final class ScanLineReader {
        private final InputStream in;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream(256);

        ScanLineReader(InputStream in) {
            this.in = in;
        }

        String readLine() throws IOException {
            buf.reset();
            int c = -1;
            while ((c = in.read()) != -1) {
                if (c == '\n') break;
                buf.write(c);
            }
            if (c == -1 && buf.size() == 0) return null;
            String s = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            if (s.endsWith("\r")) s = s.substring(0, s.length() - 1);
            return s;
        }
    }

    /** 设备端一次执行：枚举候选整合包并输出识别所需的元数据 */
    private static final String SCAN_SCRIPT = """
            is_inst() {
              [ -d "$1/mods" ] || [ -d "$1/config" ] || [ -f "$1/options.txt" ] || [ -f "$1/server.properties" ] || [ -f "$1/manifest.json" ] || [ -f "$1/modrinth.index.json" ] || [ -f "$1/mmc-pack.json" ] || [ -f "$1/instance.cfg" ] || [ -f "$1/instance.toml" ]
            }
            has_ver_file() {
              for f in "$1"/*.jar "$1"/*.json; do [ -f "$f" ] && return 0; done
              return 1
            }
            copy_file() {
              sz=$(wc -c < "$1" 2>/dev/null | tr -d ' ')
              [ -n "$sz" ] || return 0
              if [ "$sz" -le 2097152 ]; then
                printf '%s\\t%s\\t%s\\n' "$2" "$3" "$sz"
                cat "$1"
                printf '\\n'
              fi
            }
            get_field() {
              [ -f "$1" ] || return 0
              grep -o "\\"$2\\"[[:space:]]*:[[:space:]]*\\"[^\\"]*\\"" "$1" 2>/dev/null | head -1 | sed 's/.*:[[:space:]]*"//; s/"$//'
            }
            resolve_jar_id() {
              vers="$1"; cur="$2"; i=0
              while [ "$i" -lt 8 ]; do
                jf="$vers/$cur/$cur.json"
                [ -f "$jf" ] || { echo ""; return 0; }
                jid=$(get_field "$jf" jar)
                [ -n "$jid" ] && { echo "$jid"; return 0; }
                inh=$(get_field "$jf" inheritsFrom)
                if [ -n "$inh" ]; then cur="$inh"; i=$((i+1)); continue; fi
                echo "$cur"; return 0
              done
              echo "$cur"
            }
            emit_libs() {
              lib="$1/libraries"
              [ -d "$lib" ] || return 0
              for rel in net/fabricmc net/minecraftforge net/neoforged org/quiltmc com/cleanroommc optifine net/minecraft; do
                [ -d "$lib/$rel" ] || continue
                find "$lib/$rel" -maxdepth 3 -type d 2>/dev/null | while IFS= read -r ld; do
                  printf 'L\\t%s\\n' "$ld"
                done
              done
            }
            emit_mods() {
              md="$1/mods"
              [ -d "$md" ] || return 0
              for m in "$md"/*; do
                [ -f "$m" ] || continue
                n=${m##*/}
                low=$(printf '%s' "$n" | tr 'A-Z' 'a-z')
                case "$low" in
                  *.jar|*.zip|*.litemod) printf 'M\\t%s\\n' "$n";;
                  *.disabled|*.old)
                    base=${low%.disabled}
                    [ "$base" = "$low" ] && base=${low%.old}
                    case "$base" in
                      *.jar|*.zip|*.litemod) printf 'MD\\t%s\\n' "$n";;
                    esac
                    ;;
                esac
              done
            }
            emit_configs() {
              cd="$1/config"
              [ -d "$cd" ] || return 0
              for c in "$cd"/*; do
                [ -e "$c" ] || continue
                n=${c##*/}
                case "$n" in .*) continue;; esac
                printf 'C\\t%s\\n' "$n"
              done
            }
            dump_inst() {
              d="$1"
              printf 'I\\t%s\\t%s\\tD\\n' "$d" "$d"
              b=${d##*/}
              [ -f "$d/$b.json" ] && copy_file "$d/$b.json" V "$b/$b.json"
              [ -f "$d/$b.jar" ] && printf 'J\\t%s\\n' "$b/$b.jar"
              for sub in mods config versions libraries; do
                [ -d "$d/$sub" ] && printf 'X\\t%s\\n' "$sub"
              done
              for f in modpack.cfg fclversion.cfg manifest.json modrinth.index.json mmc-pack.json instance.cfg instance.toml version.json options.txt server.properties eula.txt; do
                [ -f "$d/$f" ] && copy_file "$d/$f" F "$f"
              done
              emit_mods "$d"
              emit_configs "$d"
              if [ -d "$d/versions" ]; then
                find "$d/versions" -maxdepth 3 -type f \\( -name '*.json' -o -name '*.jar' \\) 2>/dev/null | while IFS= read -r vf; do
                  rel=${vf#"$d/versions/"}
                  case "$vf" in
                    *.json) copy_file "$vf" V "$rel";;
                    *) printf 'J\\t%s\\n' "$rel";;
                  esac
                done
              fi
              for f in "$d"/*.jar; do [ -f "$f" ] && printf 'JAR\\t%s\\n' "${f##*/}"; done
              for f in "$d"/*.json; do [ -f "$f" ] && printf 'JSON\\t%s\\n' "${f##*/}"; done
              emit_libs "$d"
              printf 'E\\n'
            }
            dump_fcl_version() {
              d="$1"; root="$2"; id=${d##*/}
              printf 'I\\t%s\\t%s\\tV\\n' "$d" "$root"
              found=0; jf=""; jn=""
              if [ -f "$d/$id.json" ]; then jf="$d/$id.json"; jn="$id.json"; found=1; else
                cnt=0; only=""
                for f in "$d"/*.json; do
                  [ -f "$f" ] || continue
                  cnt=$((cnt+1)); only="$f"
                done
                if [ "$cnt" -eq 1 ]; then jf="$only"; jn=${only##*/}; found=1; fi
              fi
              if [ "$found" -eq 1 ]; then
                copy_file "$jf" V "$id/$id.json"
                printf 'JSON\\t%s.json\\n' "$id"
              fi
              [ -f "$d/$id.jar" ] && printf 'J\\t%s/%s.jar\\n' "$id" "$id"
              jid=$(resolve_jar_id "$root/versions" "$id")
              jex=0
              [ -f "$root/versions/$jid/$jid.jar" ] && jex=1
              printf 'JID\\t%s\\t%s\\t%s\\n' "$id" "$jid" "$jex"
              iso=0
              if [ -f "$d/modpack.cfg" ] || [ -f "$d/manifest.json" ] || [ -f "$d/modrinth.index.json" ] || [ -f "$d/mmc-pack.json" ]; then iso=1; fi
              if [ -f "$d/fclversion.cfg" ] && grep -q '"isolateGameDir"[[:space:]]*:[[:space:]]*true' "$d/fclversion.cfg" 2>/dev/null; then iso=1; fi
              if [ -d "$d/mods" ] || [ -d "$d/config" ] || [ -f "$d/options.txt" ]; then iso=1; fi
              run="$d"; [ "$iso" -eq 0 ] && run="$root"
              printf 'RUN\\t%s\\n' "$run"
              for sub in mods config logs crash-reports; do
                [ -d "$run/$sub" ] && printf 'X\\t%s\\n' "$sub"
              done
              [ -d "$root/libraries" ] && printf 'X\\tlibraries\\n'
              for f in modpack.cfg fclversion.cfg manifest.json modrinth.index.json mmc-pack.json options.txt server.properties eula.txt version.json; do
                [ -f "$d/$f" ] && copy_file "$d/$f" F "$f"
              done
              if [ "$run" != "$d" ]; then
                for f in options.txt server.properties eula.txt; do
                  [ -f "$run/$f" ] && copy_file "$run/$f" F "$f"
                done
              fi
              emit_mods "$run"
              emit_configs "$run"
              emit_libs "$root"
              printf 'E\\n'
            }
            scan_root() {
              root=${1%/}
              if [ -d "$root" ]; then printf 'R\\t%s\\t1\\n' "$root"; else printf 'R\\t%s\\t0\\n' "$root"; return 0; fi
              fcl_found=0
              if [ -d "$root/versions" ]; then
                for d in "$root/versions"/*; do
                  [ -d "$d" ] || continue
                  id=${d##*/}
                  case "$id" in .*) continue;; esac
                  cnt=0
                  for jf in "$d"/*.json; do [ -f "$jf" ] && cnt=$((cnt+1)); done
                  if [ -f "$d/$id.json" ] || [ "$cnt" -eq 1 ]; then
                    fcl_found=1
                    dump_fcl_version "$d" "$root"
                  elif is_inst "$d"; then
                    fcl_found=1
                    dump_inst "$d"
                  fi
                done
              fi
              if [ "$fcl_found" -eq 1 ]; then return 0; fi
              is_inst "$root" && dump_inst "$root"
              if [ -d "$root/instances" ]; then
                for d in "$root/instances"/*; do
                  [ -d "$d" ] || continue
                  b=${d##*/}
                  case "$b" in .*) continue;; esac
                  if is_inst "$d" || [ -f "$d/$b.json" ] || has_ver_file "$d"; then dump_inst "$d"; fi
                  for f in "$d"/*orge*.jar; do [ -e "$f" ] && { dump_inst "$d"; break; }; done
                done
              fi
              for d in "$root"/*; do
                [ -d "$d" ] || continue
                b=${d##*/}
                case "$b" in
                  .*|libraries|assets|cache|logs|crash-reports|saves|screenshots|resourcepacks|shaderpacks|backups|native|jars|versions|instances|config|mods|resources|tmp|temp|download|skin|fcl|zl) continue;;
                esac
                if is_inst "$d"; then dump_inst "$d"; fi
                for s in "$d"/*; do
                  [ -d "$s" ] || continue
                  sb=${s##*/}
                  case "$sb" in .*) continue;; esac
                  if is_inst "$s"; then dump_inst "$s"; fi
                done
              done
            }
            """;

    /** 扫描单个启动器目录下的候选整合包实例目录 */
    public static List<String> findInstanceDirs(String root) {
        List<String> out = new ArrayList<>();
        if (!isDir(root)) return out;
        List<String> top = safeList(root);
        addIfInstance(out, root, top);

        // versions/* 与 instances/* 是 FCL / ZL / PCL 常见的版本隔离目录
        for (String container : new String[]{"versions", "instances"}) {
            List<String> subs = safeList(root + "/" + container);
            if (subs == null) continue;
            for (String name : subs) {
                if (name.startsWith(".")) continue;
                String d = root + "/" + container + "/" + name;
                List<String> entries = safeList(d);
                if (entries == null) continue;
                if (looksLikeInstance(entries) || hasVersionJson(name, entries)) out.add(d);
            }
        }

        // 一层子目录中的整合包（例如 .minecraft/某个整合包/ 或 .minecraft/实例/子目录/）
        if (top != null) for (String name : top) {
            if (name.startsWith(".") || IGNORED.contains(name.toLowerCase(Locale.ROOT))) continue;
            String d = root + "/" + name;
            List<String> entries = safeList(d);
            if (entries == null) continue;
            if (looksLikeInstance(entries)) out.add(d);
            for (String sub : entries) {
                if (sub.startsWith(".")) continue;
                String sd = d + "/" + sub;
                List<String> subEntries = safeList(sd);
                if (subEntries != null && looksLikeInstance(subEntries)) out.add(sd);
            }
        }
        return dedup(out);
    }

    private static List<String> dedup(List<String> in) {
        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>(in);
        return new ArrayList<>(s);
    }

    private static List<String> safeList(String path) {
        try { return listDir(path); } catch (IOException e) { return null; }
    }

    private static void addIfInstance(List<String> out, String dir, List<String> entries) {
        if (entries != null && looksLikeInstance(entries)) out.add(dir);
    }

    private static final Set<String> IGNORED = new java.util.HashSet<>(java.util.Arrays.asList(
            "libraries", "assets", "cache", "logs", "crash-reports", "saves", "screenshots",
            "resourcepacks", "shaderpacks", "backups", "native", "jars", "versions", "instances",
            "config", "mods", "resources", "tmp", "temp", "download", "skin", "fcl", "zl"));

    private static final Set<String> MARKERS = new java.util.HashSet<>(java.util.Arrays.asList(
            "mods", "config", "options.txt", "server.properties",
            "manifest.json", "modrinth.index.json", "mmc-pack.json", "instance.cfg", "instance.toml"));

    private static boolean looksLikeInstance(List<String> entries) {
        for (String e : entries) if (MARKERS.contains(e.toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    private static boolean hasVersionJson(String dirName, List<String> entries) {
        for (String e : entries) {
            if (e.equalsIgnoreCase(dirName + ".json")) return true;
            if (e.toLowerCase(Locale.ROOT).contains("forge-") && e.endsWith(".jar")) return true;
        }
        return false;
    }

    public static boolean looksLikeInstance(String dir) {
        List<String> entries = safeList(dir);
        return entries != null && looksLikeInstance(entries);
    }

    private static final Set<String> METADATA_FILES = new java.util.HashSet<>(java.util.Arrays.asList(
            "modpack.cfg", "fclversion.cfg", "manifest.json", "modrinth.index.json", "mmc-pack.json",
            "instance.cfg", "instance.toml", "version.json", "options.txt", "server.properties",
            "eula.txt"));

    /** 只镜像识别所需的元数据与文件名到本地，避免扫描时复制整个整合包 */
    public static void mirrorMetadata(String remote, File local) {
        if (!local.exists() && !local.mkdirs()) return;
        List<String> entries = safeList(remote);
        if (entries == null) return;
        for (String e : entries) {
            if (!METADATA_FILES.contains(e.toLowerCase(Locale.ROOT))) continue;
            try {
                String txt = readText(remote + "/" + e, 4 * 1024 * 1024);
                java.nio.file.Files.write(new File(local, e).toPath(), txt.getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }
        List<String> mods = safeList(remote + "/mods");
        if (mods != null) {
            File lm = new File(local, "mods");
            lm.mkdirs();
            for (String m : mods) {
                String low = m.toLowerCase(Locale.ROOT);
                if (low.endsWith(".jar") || low.endsWith(".zip")) touch(new File(lm, m));
            }
        }
        List<String> cfg = safeList(remote + "/config");
        if (cfg != null) {
            File lc = new File(local, "config");
            lc.mkdirs();
            for (String c : cfg) if (!c.startsWith(".")) touch(new File(lc, c));
        }
        List<String> vers = safeList(remote + "/versions");
        if (vers != null) {
            File lv = new File(local, "versions");
            lv.mkdirs();
            for (String v : vers) {
                if (v.endsWith(".json")) {
                    mirrorText(remote + "/versions/" + v, new File(lv, v), 1024 * 1024);
                } else {
                    String d = remote + "/versions/" + v;
                    List<String> sub = safeList(d);
                    if (sub == null) continue;
                    File lvd = new File(lv, v);
                    lvd.mkdirs();
                    for (String s : sub) {
                        if (s.endsWith(".json")) mirrorText(d + "/" + s, new File(lvd, s), 1024 * 1024);
                        else if (s.endsWith(".jar")) touch(new File(lvd, s));
                    }
                }
            }
        }
        mirrorDirSkeleton(remote + "/libraries", new File(local, "libraries"), 0);
    }

    private static void mirrorText(String remote, File local, int max) {
        try {
            java.nio.file.Files.write(local.toPath(), readText(remote, max).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private static void touch(File f) {
        try {
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            if (!f.exists()) f.createNewFile();
        } catch (IOException ignored) {
        }
    }

    private static void mirrorDirSkeleton(String remote, File local, int depth) {
        if (depth > 3) return;
        List<String> entries = safeList(remote);
        if (entries == null) return;
        if (!local.exists()) local.mkdirs();
        for (String e : entries) {
            if (e.startsWith(".")) continue;
            File child = new File(local, e);
            if (e.endsWith(".jar") || e.endsWith(".json")) {
                touch(child);
            } else {
                child.mkdirs();
                mirrorDirSkeleton(remote + "/" + e, child, depth + 1);
            }
        }
    }
}
