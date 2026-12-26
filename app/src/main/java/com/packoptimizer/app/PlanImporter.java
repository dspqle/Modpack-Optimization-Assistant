package com.packoptimizer.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * 优化方案压缩包导入器。
 * 压缩包内必须包含 key.txt、modpack.cfg 与 Version.txt：
 * - key.txt 内容为 Base64 编码的授权密钥，解码后必须等于 dspqle520；
 * - Version.txt 内容不得高于当前 APP 版本，高于则拒绝导入并提示更新；
 * - modpack.cfg 为方案配置文件，支持本应用方案 JSON 与 Curse 清单结构两种格式。
 */
public final class PlanImporter {

    public static final String VALID_KEY = "dspqle520";
    /** 与 app/build.gradle 的 versionName 保持同步（仅作读取失败时的兜底） */
    public static final String CURRENT_APP_VERSION = "1.1-beta";
    public static final String ERR_INVALID_ZIP = "该文件不是正确的zip 请从功能页中下载";
    private static final int MAX_ENTRY_BYTES = 16 * 1024 * 1024;

    private PlanImporter() {}

    public static class ImportException extends Exception {
        public ImportException(String message) {
            super(message);
        }
    }

    /** Version.txt 内容高于当前 APP 版本时抛出，由界面弹窗提示更新并跳转网盘 */
    public static class VersionTooLowException extends ImportException {
        public final String fileVersion;

        public VersionTooLowException(String fileVersion) {
            super("请更新APP至最新版本");
            this.fileVersion = fileVersion;
        }
    }

    public static Plan importFromZip(InputStream in) throws Exception {
        return importFromZip(in, CURRENT_APP_VERSION);
    }

    public static Plan importFromZip(InputStream in, String currentVersion) throws Exception {
        byte[] keyBytes = null;
        byte[] cfgBytes = null;
        byte[] versionBytes = null;
        try (ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                String base = name.substring(name.lastIndexOf('/') + 1);
                if ("key.txt".equalsIgnoreCase(base)) {
                    keyBytes = readLimited(zis);
                } else if ("modpack.cfg".equalsIgnoreCase(base)) {
                    cfgBytes = readLimited(zis);
                } else if ("Version.txt".equalsIgnoreCase(base)) {
                    versionBytes = readLimited(zis);
                }
                zis.closeEntry();
            }
        }
        if (keyBytes == null || cfgBytes == null) {
            throw new ImportException(ERR_INVALID_ZIP);
        }
        validateVersionFile(versionBytes, currentVersion);
        String key;
        try {
            byte[] raw = stripUtf8Bom(keyBytes);
            key = new String(decodeBase64(raw), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            throw new ImportException(ERR_INVALID_ZIP);
        }
        if (!VALID_KEY.equals(key)) {
            throw new ImportException(ERR_INVALID_ZIP);
        }
        String cfg = new String(stripUtf8Bom(cfgBytes), StandardCharsets.UTF_8).trim();
        try {
            return parseCfg(cfg);
        } catch (ImportException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportException("modpack.cfg 解析失败: " + e.getMessage());
        }
    }

    /**
     * 从本地文件导入方案 zip（使用 ZipFile 随机定位 key.txt / modpack.cfg / Version.txt，无需解压方案包内的其它大文件）。
     */
    public static Plan importFromFile(java.io.File file) throws Exception {
        return importFromFile(file, CURRENT_APP_VERSION);
    }

    public static Plan importFromFile(java.io.File file, String currentVersion) throws Exception {
        ZipEntry keyEntry = null, cfgEntry = null, versionEntry = null;
        byte[] keyBytes = null, cfgBytes = null, versionBytes = null;
        try (ZipFile zf = new ZipFile(file)) {
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                String base = name.substring(name.lastIndexOf('/') + 1);
                if ("key.txt".equalsIgnoreCase(base)) keyEntry = e;
                else if ("modpack.cfg".equalsIgnoreCase(base)) cfgEntry = e;
                else if ("Version.txt".equalsIgnoreCase(base)) versionEntry = e;
            }
            if (keyEntry == null || cfgEntry == null) throw new ImportException(ERR_INVALID_ZIP);
            try (InputStream is = zf.getInputStream(keyEntry)) {
                keyBytes = readLimited(is);
            }
            try (InputStream is = zf.getInputStream(cfgEntry)) {
                cfgBytes = readLimited(is);
            }
            if (versionEntry != null) {
                try (InputStream is = zf.getInputStream(versionEntry)) {
                    versionBytes = readLimited(is);
                }
            }
        } catch (ImportException e) {
            throw e;
        } catch (java.util.zip.ZipException e) {
            throw new ImportException(ERR_INVALID_ZIP);
        } catch (Exception e) {
            throw new ImportException(ERR_INVALID_ZIP);
        }
        validateVersionFile(versionBytes, currentVersion);
        String key;
        try {
            byte[] raw = stripUtf8Bom(keyBytes);
            key = new String(decodeBase64(raw), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            throw new ImportException(ERR_INVALID_ZIP);
        }
        if (!VALID_KEY.equals(key)) {
            throw new ImportException(ERR_INVALID_ZIP);
        }
        String cfg = new String(stripUtf8Bom(cfgBytes), StandardCharsets.UTF_8).trim();
        try {
            return parseCfg(cfg);
        } catch (ImportException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportException("modpack.cfg 解析失败: " + e.getMessage());
        }
    }

    /**
     * 校验 Version.txt：内容版本高于当前 APP 版本时拒绝导入并提示更新；
     * 低于或等于当前版本（含文件缺失）时正常导入。
     */
    private static void validateVersionFile(byte[] versionBytes, String currentVersion) throws ImportException {
        if (versionBytes == null) return;
        String fileVer;
        try {
            fileVer = new String(stripUtf8Bom(versionBytes), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return;
        }
        if (fileVer.isEmpty()) return;
        String cur = currentVersion == null || currentVersion.trim().isEmpty()
                ? CURRENT_APP_VERSION : currentVersion.trim();
        if (compareVersion(fileVer, cur) > 0) {
            throw new VersionTooLowException(fileVer);
        }
    }

    private static int compareVersion(String a, String b) {
        int[] va = parseVersion(a);
        int[] vb = parseVersion(b);
        int n = Math.max(va.length, vb.length);
        for (int i = 0; i < n; i++) {
            int x = i < va.length ? va[i] : 0;
            int y = i < vb.length ? vb[i] : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int[] parseVersion(String s) {
        if (s == null) return new int[0];
        String v = s.trim();
        int nl = v.indexOf('\n');
        if (nl >= 0) v = v.substring(0, nl).trim();
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\""))
                || (v.startsWith("'") && v.endsWith("'")))) {
            v = v.substring(1, v.length() - 1).trim();
        }
        if (v.toLowerCase(Locale.ROOT).startsWith("version")) {
            v = v.substring(7).trim();
            if (v.startsWith(":") || v.startsWith("：") || v.startsWith("=")) {
                v = v.substring(1).trim();
            }
        }
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        int cut = v.length();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '-' || c == '+') {
                cut = i;
                break;
            }
        }
        v = v.substring(0, cut);
        if (v.isEmpty()) return new int[0];
        String[] parts = v.split("\\.");
        List<Integer> nums = new ArrayList<>();
        for (String p : parts) {
            try {
                nums.add(Integer.parseInt(p.trim()));
            } catch (Exception e) {
                return new int[0];
            }
        }
        int[] out = new int[nums.size()];
        for (int i = 0; i < out.length; i++) out[i] = nums.get(i);
        return out;
    }

    /** 解析 modpack.cfg：优先按本应用方案 JSON，其次按 Curse 清单格式转换 */
    public static Plan parseCfg(String cfg) throws Exception {
        JSONObject root = new JSONObject(cfg);
        if (root.optJSONArray("mods") != null || root.optJSONArray("configs") != null
                || root.optJSONArray("conflicts") != null) {
            return Plan.fromJson(cfg);
        }
        JSONObject manifest = root.optJSONObject("manifest");
        if (manifest == null) {
            throw new IllegalArgumentException("缺少 manifest 字段");
        }

        Plan plan = new Plan();
        plan.version = "3.0.0";
        String name = manifest.optString("name", "").trim();
        if (name.isEmpty()) name = root.optString("name", "").trim();
        plan.name = name.isEmpty() ? "优化方案" : name + " 优化方案";

        JSONObject mc = manifest.optJSONObject("minecraft");
        String mcVersion = mc != null ? mc.optString("version", "").trim() : "";
        List<String> loaders = new ArrayList<>();
        String loaderDisplay = "";
        JSONArray ml = mc != null ? mc.optJSONArray("modLoaders") : null;
        if (ml != null) {
            for (int i = 0; i < ml.length(); i++) {
                JSONObject o = ml.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "").trim();
                if (id.isEmpty()) continue;
                String lower = id.toLowerCase(Locale.ROOT);
                int dash = lower.indexOf('-');
                String loader = dash > 0 ? lower.substring(0, dash) : lower;
                if ("neo".equals(loader)) loader = "neoforge";
                if (!loaders.contains(loader)) loaders.add(loader);
                if (loaderDisplay.isEmpty()) loaderDisplay = id;
            }
        }

        JSONArray files = manifest.optJSONArray("files");
        JSONArray overrides = root.optJSONArray("overrides");
        StringBuilder desc = new StringBuilder("导入自 modpack.cfg");
        String author = manifest.optString("author", "").trim();
        if (!author.isEmpty()) desc.append(" · 作者 ").append(author);
        String type = root.optString("type", "").trim();
        if (!type.isEmpty()) desc.append(" · 类型 ").append(type);
        if (!mcVersion.isEmpty()) desc.append(" · MC ").append(mcVersion);
        if (!loaderDisplay.isEmpty()) desc.append(" / ").append(loaderDisplay);
        desc.append(" · 模组 ").append(files != null ? files.length() : 0).append(" 项");
        desc.append(" · 配置文件 ").append(overrides != null ? overrides.length() : 0).append(" 项");
        plan.description = desc.toString();
        // 方案包直接释放 zip 内容到目标目录
        plan.settings.unpackOnly = true;

        if (files != null) {
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null) continue;
                int projectId = f.optInt("projectID", 0);
                if (projectId <= 0) continue;
                Plan.ModRule r = new Plan.ModRule();
                r.name = "CurseForge 模组 " + projectId;
                r.module = Plan.MOD_GENERAL;
                r.side = "both";
                if (!mcVersion.isEmpty()) r.versions.add(mcVersion);
                r.loaders.addAll(loaders);
                String idText = String.valueOf(projectId);
                r.detectKeywords.add(idText);
                r.relatedIds.add(idText);
                r.enabled = true;
                r.note = "modpack.cfg 清单" + (f.optBoolean("required", true) ? "" : "（可选）");
                plan.mods.add(r);
            }
        }

        if (overrides != null) {
            for (int i = 0; i < overrides.length(); i++) {
                JSONObject o = overrides.optJSONObject(i);
                if (o == null) continue;
                String path = o.optString("path", "").trim();
                if (path.isEmpty()) continue;
                Plan.ConfigRule c = new Plan.ConfigRule();
                c.path = path;
                c.content = "";
                c.strategy = "create_only";
                c.side = "both";
                c.module = "";
                c.enabled = false;
                c.note = "配置文件清单 · SHA1 " + o.optString("hash", "") + "（仅记录，不自动写入）";
                plan.configs.add(c);
            }
        }

        if (plan.mods.isEmpty() && plan.configs.isEmpty()) {
            throw new IllegalArgumentException("未找到可导入的模组或配置项");
        }
        return plan;
    }

    private static byte[] readLimited(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = is.read(buf)) > 0) {
            total += n;
            if (total > MAX_ENTRY_BYTES) throw new IOException("压缩包内文件过大");
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static byte[] stripUtf8Bom(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            byte[] out = new byte[data.length - 3];
            System.arraycopy(data, 3, out, 0, out.length);
            return out;
        }
        return data;
    }

    /** Base64 解码（兼容换行、空格与 URL 安全字符），不依赖系统版本 */
    private static byte[] decodeBase64(byte[] raw) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (byte b : raw) {
            int c = b & 0xFF;
            if (c == '=') break;
            int v;
            if (c >= 'A' && c <= 'Z') v = c - 'A';
            else if (c >= 'a' && c <= 'z') v = c - 'a' + 26;
            else if (c >= '0' && c <= '9') v = c - '0' + 52;
            else if (c == '+' || c == '-') v = 62;
            else if (c == '/' || c == '_') v = 63;
            else if (c == ' ' || c == '\t' || c == '\r' || c == '\n') continue;
            else throw new IllegalArgumentException("invalid base64");
            buffer = (buffer << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xFF);
            }
        }
        if (bits >= 6) throw new IllegalArgumentException("invalid base64 length");
        return out.toByteArray();
    }
}
