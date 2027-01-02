package com.packoptimizer.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * CurseForge 整合包 manifest.json 解析（参考 zack-zzq/curseforge-dl 的 models 与 installer）。
 * 只解析整合包元数据与文件清单，不涉及游戏本体、加载器库或资源索引。
 */
public final class CurseManifest {

    private static final int MAX_MANIFEST_BYTES = 8 * 1024 * 1024;

    /** manifest.json 中的单个文件条目，后续由 CurseForge API 补全文件名与下载地址 */
    public static final class FileEntry {
        public final int projectId;
        public final int fileId;
        public final boolean required;
        /** manifest 中偶尔自带的字段，通常为空 */
        public String fileName = "";
        public String url = "";
        public String downloadUrl = "";
        /** 按 CurseForge classId 归类后的目标目录：mods / resourcepacks / shaderpacks */
        public String subDir = "mods";
        public int classId = CurseForgeInstaller.SECTION_MOD;
        public boolean resolved = false;
        public String error = "";

        public FileEntry(int projectId, int fileId, boolean required) {
            this.projectId = projectId;
            this.fileId = fileId;
            this.required = required;
        }
    }

    public String manifestType = "minecraftModpack";
    public int manifestVersion = 1;
    public String name = "";
    public String version = "";
    public String author = "";
    public String overrides = "overrides";
    public String mcVersion = "";
    public String loaderId = "";
    public final List<FileEntry> files = new ArrayList<>();

    private CurseManifest() {}

    /** 从整合包 zip 中查找 manifest.json（优先根目录，其次层级最浅的）并解析 */
    public static CurseManifest parse(File zipFile) throws IOException {
        if (zipFile == null || !zipFile.isFile()) throw new IOException("整合包 zip 不存在");
        String json;
        try (ZipFile zf = new ZipFile(zipFile)) {
            ZipEntry best = null;
            int bestDepth = Integer.MAX_VALUE;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String n = e.getName().replace('\\', '/');
                String base = n.substring(n.lastIndexOf('/') + 1);
                if (!"manifest.json".equalsIgnoreCase(base)) continue;
                int depth = 0;
                for (int i = 0; i < n.length(); i++) if (n.charAt(i) == '/') depth++;
                if (best == null || depth < bestDepth) {
                    best = e;
                    bestDepth = depth;
                }
            }
            if (best == null) throw new IOException("整合包压缩包内未找到 manifest.json");
            try (InputStream is = zf.getInputStream(best)) {
                json = new String(readLimited(is), StandardCharsets.UTF_8);
            }
        } catch (ZipException e) {
            throw new IOException("不是有效的 zip 压缩包");
        }
        return parseJson(json);
    }

    public static CurseManifest parseJson(String json) throws IOException {
        CurseManifest m = new CurseManifest();
        try {
            JSONObject root = new JSONObject(stripBom(json));
            m.manifestType = root.optString("manifestType", m.manifestType);
            m.manifestVersion = root.optInt("manifestVersion", m.manifestVersion);
            m.name = root.optString("name", "").trim();
            m.version = root.optString("version", "").trim();
            m.author = root.optString("author", "").trim();
            String ov = root.optString("overrides", "overrides");
            if (ov == null) ov = "overrides";
            ov = ov.replace('\\', '/').trim();
            while (ov.startsWith("/")) ov = ov.substring(1);
            while (ov.endsWith("/")) ov = ov.substring(0, ov.length() - 1);
            m.overrides = ov.isEmpty() ? "overrides" : ov;

            JSONObject mc = root.optJSONObject("minecraft");
            if (mc != null) {
                m.mcVersion = mc.optString("version", "").trim();
                JSONArray loaders = mc.optJSONArray("modLoaders");
                if (loaders != null) {
                    for (int i = 0; i < loaders.length(); i++) {
                        JSONObject o = loaders.optJSONObject(i);
                        if (o == null) continue;
                        String id = o.optString("id", "").trim();
                        if (id.isEmpty()) continue;
                        if (m.loaderId.isEmpty() || o.optBoolean("primary", false)) {
                            m.loaderId = id;
                            if (o.optBoolean("primary", false)) break;
                        }
                    }
                }
            }

            JSONArray arr = root.optJSONArray("files");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject f = arr.optJSONObject(i);
                    if (f == null) continue;
                    int projectId = f.optInt("projectID", f.optInt("projectId", 0));
                    int fileId = f.optInt("fileID", f.optInt("fileId", 0));
                    if (projectId <= 0 || fileId <= 0) continue;
                    boolean required = f.optBoolean("required", true);
                    FileEntry e = new FileEntry(projectId, fileId, required);
                    e.fileName = f.optString("fileName", "").trim();
                    e.url = f.isNull("url") ? "" : f.optString("url", "").trim();
                    e.downloadUrl = e.url;
                    m.files.add(e);
                }
            }
        } catch (Exception e) {
            throw new IOException("manifest.json 格式错误: " + e.getMessage());
        }
        return m;
    }

    /** 展示用加载器描述，如 forge-47.2.0 → Forge 47.2.0 */
    public String loaderDisplay() {
        if (loaderId == null || loaderId.isEmpty()) return "";
        String low = loaderId.toLowerCase(Locale.ROOT);
        int dash = low.indexOf('-');
        if (dash <= 0) return loaderId;
        String name = low.substring(0, dash);
        String ver = loaderId.substring(dash + 1);
        switch (name) {
            case "forge": return "Forge " + ver;
            case "neoforge": return "NeoForge " + ver;
            case "fabric": return "Fabric " + ver;
            case "quilt": return "Quilt " + ver;
            case "neo": return "NeoForge " + ver;
            default: return loaderId;
        }
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(name.isEmpty() ? "CurseForge 整合包" : name);
        if (!version.isEmpty()) sb.append(" v").append(version);
        if (!mcVersion.isEmpty()) sb.append(" · MC ").append(mcVersion);
        String ld = loaderDisplay();
        if (!ld.isEmpty()) sb.append(" · ").append(ld);
        sb.append(" · 文件 ").append(files.size()).append(" 项");
        return sb.toString();
    }

    private static String stripBom(String s) {
        if (s == null) return "";
        if (s.startsWith("\uFEFF")) return s.substring(1);
        return s;
    }

    private static byte[] readLimited(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = is.read(buf)) > 0) {
            total += n;
            if (total > MAX_MANIFEST_BYTES) throw new IOException("manifest.json 过大");
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }
}
