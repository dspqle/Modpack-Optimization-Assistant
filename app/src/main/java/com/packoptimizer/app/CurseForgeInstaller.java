package com.packoptimizer.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * CurseForge 整合包安装流程（Java 版，参考 https://github.com/zack-zzq/curseforge-dl ：
 * installer.py / url.py / api.py）。
 *
 * 流程与 curseforge-dl 的 ModpackInstaller 一致：
 *   1. 解析整合包 zip 内的 manifest.json
 *   2. 通过 CurseForge v1 API 解析每个 projectID / fileID 的文件名、下载地址与项目 classId；
 *      已配置有效 API Key 时优先调用 CurseForge 官方 API，未配置或 Key 失效时自动降级到
 *      免 Key 的 MCIM 镜像（https://mod.mcimirror.top/curseforge，接口与官方 v1 一致）
 *   3. 按 classId 归类到 mods / resourcepacks / shaderpacks 并下载到应用私有目录
 *   4. 将 zip 内 overrides 目录的全部文件释放到目标目录
 *   5. 将下载好的文件并入目标目录的 mods / resourcepacks / shaderpacks
 *
 * 不会下载 Minecraft 游戏本体、加载器库或资源索引，只处理整合包 manifest 中的附加文件。
 */
public final class CurseForgeInstaller {

    public static final int SECTION_MOD = 6;
    public static final int SECTION_RESOURCE_PACK = 12;
    public static final int SECTION_SHADER_PACK = 6552;

    public static final String API_BASE = "https://api.curseforge.com";
    /** 免 Key 的 CurseForge API 镜像（MCIM），请求路径与官方 v1 API 一致 */
    public static final String MCIM_API_BASE = "https://mod.mcimirror.top/curseforge";
    public static final String CDN_BASE = "https://edge.forgecdn.net/files/";
    private static final String USER_AGENT = "PackOptimizer-Android/1.7-beta (CurseForge modpack installer)";
    private static final int MAX_CONCURRENCY = 6;
    private static final int MAX_RETRIES = 3;
    private static final int MAX_MANIFEST_RESPONSE = 8 * 1024 * 1024;

    /** 日志级别与 OptimizerEngine 保持一致：0 INFO / 1 OK / 2 WARN / 3 ERR */
    public interface Listener {
        void onLog(int level, String message);
    }

    private static final Listener NO_OP = (level, message) -> {};

    public static final class InstallException extends Exception {
        public InstallException(String message) {
            super(message);
        }
    }

    /** 解析 + 下载完成后的整合包状态（所有文件已位于私有 downloads 目录） */
    public static final class PreparedPack {
        public CurseManifest manifest;
        public File zipFile;
        public File downloadsDir;
        public int total;
        public int resolved;
        public int downloaded;
        public int cached;
        public int failed;
        public final List<String> errors = Collections.synchronizedList(new ArrayList<>());
    }

    public static final class StageResult {
        public int overrides;
        public int mods;
        public int resourcePacks;
        public int shaderPacks;
    }

    private CurseForgeInstaller() {}

    /** 与 curseforge-dl 的 build_cdn_url 一致：https://edge.forgecdn.net/files/{id/1000}/{id%1000}/{fileName} */
    public static String buildCdnUrl(int fileId, String fileName) {
        return CDN_BASE + (fileId / 1000) + "/" + (fileId % 1000) + "/" + fileName;
    }

    public static String subDirForClass(int classId) {
        if (classId == SECTION_RESOURCE_PACK) return "resourcepacks";
        if (classId == SECTION_SHADER_PACK) return "shaderpacks";
        return "mods";
    }

    /**
     * 解析 manifest 并通过 CurseForge API 下载全部附加文件到私有目录（同步阻塞，需在后台线程调用）。
     * 不会触发任何 Minecraft 游戏本体相关下载。
     */
    public static PreparedPack prepare(Context ctx, File modpackZip, String apiKey, Listener cb) throws Exception {
        final Listener log = cb == null ? NO_OP : cb;
        PreparedPack pack = new PreparedPack();
        pack.zipFile = modpackZip;
        pack.downloadsDir = CursePackStore.downloadsDir(ctx);
        try {
            pack.manifest = CurseManifest.parse(modpackZip);
        } catch (IOException e) {
            throw new InstallException("解析整合包失败: " + e.getMessage());
        }
        final CurseManifest manifest = pack.manifest;
        pack.total = manifest.files.size();
        log.onLog(OptimizerEngine.INFO, "▶ CurseForge 整合包: " + manifest.summary());
        log.onLog(OptimizerEngine.INFO, "仅解析并下载 manifest 中的模组 / 资源包 / 光影，不下载游戏本体与加载器");

        if (pack.total == 0) {
            writeResolvedManifest(ctx, manifest);
            log.onLog(OptimizerEngine.WARN, "manifest 中没有文件条目，仅会释放 overrides 覆盖文件");
            return pack;
        }

        final ApiClient api = new ApiClient(apiKey, log);
        final Map<Integer, Integer> classCache = new ConcurrentHashMap<>();
        final AtomicInteger resolved = new AtomicInteger();
        final AtomicInteger failed = new AtomicInteger();
        final List<String> errors = Collections.synchronizedList(new ArrayList<>());

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(MAX_CONCURRENCY, pack.total));
        for (final CurseManifest.FileEntry e : manifest.files) {
            pool.submit(() -> {
                try {
                    int classId = resolveClassId(e.projectId, api, classCache);
                    e.classId = classId;
                    e.subDir = subDirForClass(classId);
                    resolveFile(e, api);
                    e.resolved = true;
                    resolved.incrementAndGet();
                } catch (Throwable t) {
                    e.resolved = false;
                    e.error = msg(t);
                    failed.incrementAndGet();
                    String line = "mod " + e.projectId + " / file " + e.fileId + ": " + e.error;
                    errors.add(line);
                }
            });
        }
        pool.shutdown();
        awaitPool(pool);

        pack.resolved = resolved.get();
        pack.failed = failed.get();
        pack.errors.addAll(errors);
        writeResolvedManifest(ctx, manifest);
        log.onLog(OptimizerEngine.OK, "✓ CurseForge 文件解析完成：" + pack.resolved + " / " + pack.total + " 项");
        if (!errors.isEmpty()) {
            int shown = 0;
            for (String err : errors) {
                if (shown++ >= 6) {
                    log.onLog(OptimizerEngine.WARN, "……另有 " + (errors.size() - 6) + " 项解析失败");
                    break;
                }
                log.onLog(OptimizerEngine.WARN, "解析失败: " + err);
            }
        }
        if (pack.resolved == 0) {
            String first = errors.isEmpty() ? "没有可下载的文件" : errors.get(0);
            throw new InstallException("没有可下载的模组文件：" + first);
        }

        final AtomicInteger downloaded = new AtomicInteger();
        final AtomicInteger cached = new AtomicInteger();
        final AtomicInteger dlFailed = new AtomicInteger();
        final AtomicInteger done = new AtomicInteger();
        final List<String> dlErrors = Collections.synchronizedList(new ArrayList<>());
        List<CurseManifest.FileEntry> todo = new ArrayList<>();
        for (CurseManifest.FileEntry e : manifest.files) if (e.resolved) todo.add(e);
        final int todoCount = todo.size();
        ExecutorService dlPool = Executors.newFixedThreadPool(Math.min(MAX_CONCURRENCY, Math.max(1, todoCount)));
        if (!pack.downloadsDir.exists()) pack.downloadsDir.mkdirs();
        for (final CurseManifest.FileEntry e : todo) {
            dlPool.submit(() -> {
                File target = new File(pack.downloadsDir, e.subDir + "/" + e.fileName);
                int idx = done.incrementAndGet();
                try {
                    if (target.isFile() && target.length() > 0) {
                        cached.incrementAndGet();
                    } else {
                        downloadFile(e.downloadUrl, target);
                        downloaded.incrementAndGet();
                    }
                    log.onLog(OptimizerEngine.OK, "✓ [" + idx + "/" + todoCount + "] "
                            + e.subDir + "/" + e.fileName);
                } catch (Throwable t) {
                    dlFailed.incrementAndGet();
                    dlErrors.add(e.subDir + "/" + e.fileName + ": " + msg(t));
                }
            });
        }
        dlPool.shutdown();
        awaitPool(dlPool);
        pack.downloaded = downloaded.get();
        pack.cached = cached.get();
        pack.failed += dlFailed.get();
        pack.errors.addAll(dlErrors);
        log.onLog(OptimizerEngine.OK, "✓ 下载完成：新下载 " + pack.downloaded + " 个，复用缓存 " + pack.cached
                + " 个，失败 " + dlFailed.get() + " 个");
        if (!dlErrors.isEmpty()) {
            int shown = 0;
            for (String err : dlErrors) {
                if (shown++ >= 6) break;
                log.onLog(OptimizerEngine.ERR, "下载失败: " + err);
            }
        }
        return pack;
    }

    private static int resolveClassId(int projectId, ApiClient api, Map<Integer, Integer> cache) {
        Integer c = cache.get(projectId);
        if (c != null) return c;
        int classId = SECTION_MOD;
        try {
            JSONObject data = api.get("/v1/mods/" + projectId);
            classId = data.optInt("classId", SECTION_MOD);
        } catch (Throwable ignored) {
            // 项目查询失败时按模组处理，后续单文件解析会给出具体错误
        }
        cache.put(projectId, classId);
        return classId;
    }

    private static void resolveFile(CurseManifest.FileEntry e, ApiClient api) throws IOException {
        if (!e.fileName.isEmpty()) {
            if (e.downloadUrl == null || e.downloadUrl.isEmpty()) {
                e.downloadUrl = buildCdnUrl(e.fileId, e.fileName);
            }
            return;
        }
        JSONObject data = api.get("/v1/mods/" + e.projectId + "/files/" + e.fileId);
        String fn = data.optString("fileName", "").trim();
        if (fn.isEmpty()) throw new IOException("API 未返回 fileName");
        fn = sanitizeFileName(fn);
        String url = data.isNull("downloadUrl") ? "" : data.optString("downloadUrl", "").trim();
        if (url.isEmpty()) {
            int id = data.optInt("id", e.fileId);
            if (id <= 0) id = e.fileId;
            url = buildCdnUrl(id, fn);
        }
        e.fileName = fn;
        e.downloadUrl = url;
    }

    /** CurseForge API 请求异常（携带 HTTP 状态码，用于区分 Key 失效与临时错误） */
    private static final class ApiException extends IOException {
        final int code;

        ApiException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    /**
     * CurseForge API 客户端：配置了 API Key 时优先请求官方 API；
     * Key 为空直接使用 MCIM 免 Key 镜像；Key 失效（401/403）时自动降级并切换到 MCIM 镜像；
     * 其他请求失败时也会尝试 MCIM 镜像兜底，尽量保证下载流程可用。
     */
    private static final class ApiClient {
        private final String apiKey;
        private final Listener log;
        private final AtomicBoolean mirror = new AtomicBoolean(false);
        private final AtomicBoolean loggedFallback = new AtomicBoolean(false);

        ApiClient(String apiKey, Listener log) {
            this.apiKey = apiKey == null ? "" : apiKey.trim();
            this.log = log;
            if (this.apiKey.isEmpty()) {
                mirror.set(true);
                log.onLog(OptimizerEngine.INFO, "未配置 CurseForge API Key，使用 MCIM 免 Key 镜像（mod.mcimirror.top）");
            } else {
                log.onLog(OptimizerEngine.INFO, "已配置 CurseForge API Key，优先使用 CurseForge 官方 API");
            }
        }

        JSONObject get(String path) throws IOException {
            if (mirror.get()) return getFromMirror(path);
            IOException primary;
            try {
                return apiGetObject(API_BASE, path, apiKey);
            } catch (ApiException e) {
                if (e.code == 401 || e.code == 403) {
                    if (mirror.compareAndSet(false, true)) {
                        log.onLog(OptimizerEngine.WARN, "CurseForge API Key 无效或已失效（HTTP " + e.code
                                + "），已自动切换为 MCIM 免 Key 镜像");
                    }
                    return getFromMirror(path);
                }
                primary = e;
            } catch (IOException e) {
                primary = e;
            }
            if (loggedFallback.compareAndSet(false, true)) {
                log.onLog(OptimizerEngine.WARN, "CurseForge 官方 API 请求失败（" + msg(primary)
                        + "），尝试使用 MCIM 免 Key 镜像");
            }
            try {
                return apiGetObject(MCIM_API_BASE, path, "");
            } catch (IOException mirrorErr) {
                throw new IOException("官方 API：" + msg(primary) + "；MCIM 镜像：" + msg(mirrorErr));
            }
        }

        private JSONObject getFromMirror(String path) throws IOException {
            try {
                return apiGetObject(MCIM_API_BASE, path, "");
            } catch (IOException e) {
                throw new IOException("MCIM 镜像请求失败：" + msg(e));
            }
        }
    }

    private static JSONObject apiGetObject(String base, String path, String apiKey) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(base + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            if (apiKey != null && !apiKey.isEmpty()) conn.setRequestProperty("x-api-key", apiKey);
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = in == null ? "" : readString(in, MAX_MANIFEST_RESPONSE);
            if (code < 200 || code >= 300) {
                throw new ApiException(code, "HTTP " + code);
            }
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            if (data == null) throw new IOException("API 响应缺少 data");
            return data;
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException("API 响应解析失败: " + msg(t));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void downloadFile(String urlStr, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("无法创建目录");
        IOException last = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            File tmp = new File(parent, target.getName() + ".part");
            if (tmp.exists()) tmp.delete();
            HttpURLConnection conn = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("User-Agent", USER_AGENT);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
                long expected = conn.getContentLengthLong();
                long total = 0;
                try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
                     OutputStream os = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        total += n;
                    }
                }
                if (expected > 0 && total != expected) {
                    throw new IOException("下载不完整（" + total + "/" + expected + " 字节）");
                }
                if (target.exists()) target.delete();
                if (!tmp.renameTo(target)) throw new IOException("无法保存下载文件");
                return;
            } catch (IOException e) {
                last = e;
                if (tmp.exists()) tmp.delete();
                if (attempt < MAX_RETRIES) {
                    try {
                        Thread.sleep(attempt * 1000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw last != null ? last : new IOException("下载失败");
    }

    /**
     * 把已准备的整合包写入本地目标目录：先释放 zip 内 overrides，再并入已下载的模组 / 资源包 / 光影。
     * 返回的 changed 为相对目标目录的路径集合，同名文件会被覆盖。
     */
    public static StageResult stageInto(PreparedPack pack, File localDir, Set<String> changed, Listener cb)
            throws IOException {
        final Listener log = cb == null ? NO_OP : cb;
        StageResult result = new StageResult();
        if (pack == null || pack.manifest == null) throw new IOException("整合包尚未准备完成");
        if (!localDir.exists() && !localDir.mkdirs()) throw new IOException("无法创建本地目标目录");

        // 1. 释放 overrides
        String prefix = pack.manifest.overrides == null ? "overrides" : pack.manifest.overrides.trim();
        while (prefix.startsWith("/")) prefix = prefix.substring(1);
        while (prefix.endsWith("/")) prefix = prefix.substring(0, prefix.length() - 1);
        if (prefix.isEmpty()) prefix = "overrides";
        prefix = prefix + "/";
        try (ZipFile zf = new ZipFile(pack.zipFile)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                if (!name.startsWith(prefix)) continue;
                String rel = name.substring(prefix.length());
                rel = safeRel(rel);
                if (rel == null || rel.isEmpty()) continue;
                File out = new File(localDir, rel);
                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                if (out.exists() && out.isDirectory()) ZipHelper.deleteRecursive(out);
                try (InputStream in = zf.getInputStream(e);
                     OutputStream os = new FileOutputStream(out, false)) {
                    copy(in, os);
                }
                if (changed != null) changed.add(rel);
                result.overrides++;
            }
        }
        if (result.overrides == 0) {
            log.onLog(OptimizerEngine.WARN, "整合包 zip 内未找到 " + prefix + " 文件");
        } else {
            log.onLog(OptimizerEngine.OK, "✓ 已释放 " + prefix + " 内 " + result.overrides + " 个文件");
        }

        // 2. 并入下载好的文件（不包含游戏本体）
        String[] subDirs = {"mods", "resourcepacks", "shaderpacks"};
        for (String sub : subDirs) {
            File srcDir = new File(pack.downloadsDir, sub);
            File[] list = srcDir.listFiles();
            if (list == null) continue;
            for (File f : list) {
                if (!f.isFile() || f.getName().endsWith(".part")) continue;
                File out = new File(localDir, sub + "/" + f.getName());
                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                if (out.exists() && out.isDirectory()) ZipHelper.deleteRecursive(out);
                try (InputStream in = new FileInputStream(f);
                     OutputStream os = new FileOutputStream(out, false)) {
                    copy(in, os);
                }
                if (changed != null) changed.add(sub + "/" + f.getName());
                if ("resourcepacks".equals(sub)) result.resourcePacks++;
                else if ("shaderpacks".equals(sub)) result.shaderPacks++;
                else result.mods++;
            }
        }
        log.onLog(OptimizerEngine.OK, "✓ 已并入下载文件：模组 " + result.mods + " 个 / 资源包 "
                + result.resourcePacks + " 个 / 光影 " + result.shaderPacks + " 个");
        return result;
    }

    private static void writeResolvedManifest(Context ctx, CurseManifest manifest) {
        try {
            JSONObject root = new JSONObject();
            root.put("manifestType", manifest.manifestType);
            root.put("manifestVersion", manifest.manifestVersion);
            root.put("name", manifest.name);
            root.put("version", manifest.version);
            root.put("author", manifest.author);
            root.put("overrides", manifest.overrides);
            JSONObject mc = new JSONObject();
            mc.put("version", manifest.mcVersion);
            if (!manifest.loaderId.isEmpty()) {
                JSONArray loaders = new JSONArray();
                JSONObject ld = new JSONObject();
                ld.put("id", manifest.loaderId);
                ld.put("primary", true);
                loaders.put(ld);
                mc.put("modLoaders", loaders);
            }
            root.put("minecraft", mc);
            JSONArray files = new JSONArray();
            for (CurseManifest.FileEntry e : manifest.files) {
                JSONObject f = new JSONObject();
                f.put("projectID", e.projectId);
                f.put("fileID", e.fileId);
                if (e.fileName != null && !e.fileName.isEmpty()) f.put("fileName", e.fileName);
                if (e.downloadUrl != null && !e.downloadUrl.isEmpty()) f.put("url", e.downloadUrl);
                f.put("required", e.required);
                files.put(f);
            }
            root.put("files", files);
            File out = CursePackStore.resolvedManifest(ctx);
            File parent = out.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (OutputStream os = new FileOutputStream(out)) {
                os.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
            // 解析结果仅作诊断留档，写入失败不影响安装
        }
    }

    private static void awaitPool(ExecutorService pool) {
        try {
            pool.awaitTermination(10, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
    }

    private static String readString(InputStream is, int maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = is.read(buf)) > 0) {
            total += n;
            if (total > maxBytes) throw new IOException("响应内容过大");
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String sanitizeFileName(String name) {
        String n = name.replace('\\', '/');
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        return n.trim();
    }

    private static String safeRel(String p) {
        if (p == null) return null;
        String n = p.replace('\\', '/').trim();
        while (n.startsWith("/")) n = n.substring(1);
        if (n.isEmpty()) return null;
        for (String part : n.split("/")) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) return null;
        }
        return n;
    }

    private static String msg(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        if (m == null || m.trim().isEmpty()) return t.getClass().getSimpleName();
        return m.trim();
    }
}
