package com.packoptimizer.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 优化方案 zip 中的 disabled.json 支持：
 * - zip 内不存在 disabled.json 时完全跳过，不产生任何额外操作；
 * - 存在时解析模组名称，在实例 mods 目录中检索对应 .jar，命中后重命名为 <原名>.jar.disabled。
 */
public final class DisabledMods {

    public static final String FILE_NAME = "disabled.json";
    private static final long MAX_JSON_BYTES = 4L * 1024 * 1024;
    private static final String[] NAME_KEYS = {
            "name", "file", "filename", "fileName", "mod", "modName", "mod_name",
            "id", "path", "jar", "jarName", "jar_name"
    };
    private static final Set<String> META_KEYS = new LinkedHashSet<>(java.util.Arrays.asList(
            "version", "description", "author", "format", "formatVersion", "type", "modpack",
            "minecraft", "loader", "enabled", "note", "notes", "comment", "comments"));
    private static final String[] LIST_KEYS = {
            "disabled", "mods", "names", "list", "files", "disabled_mods", "disabledMods",
            "disabledModsList", "entries", "items", "disabled_mod_names"
    };

    private DisabledMods() {}

    public static final class Rename {
        public final String oldRel;
        public final String newRel;
        public Rename(String oldRel, String newRel) {
            this.oldRel = oldRel;
            this.newRel = newRel;
        }
    }

    public static final class Result {
        public int matched;
        public int alreadyDisabled;
        public int unmatched;
        public final List<Rename> renames = new ArrayList<>();
        public final List<String> unmatchedNames = new ArrayList<>();
    }

    /** 从方案 zip 读取 disabled.json；不存在或读取失败返回 null（调用方据此跳过检测） */
    public static byte[] readFromZip(File zip) {
        if (zip == null || !zip.isFile()) return null;
        try (ZipFile zf = new ZipFile(zip)) {
            ZipEntry target = null;
            ZipEntry overrideTarget = null;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                while (name.startsWith("/")) name = name.substring(1);
                while (name.startsWith("./")) name = name.substring(2);
                if (name.equalsIgnoreCase(FILE_NAME)) target = e;
                else if (name.equalsIgnoreCase("overrides/" + FILE_NAME)) overrideTarget = e;
            }
            if (target == null) target = overrideTarget;
            if (target == null) return null;
            try (InputStream is = zf.getInputStream(target)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = is.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_JSON_BYTES) break;
                    bos.write(buf, 0, n);
                }
                return bos.toByteArray();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static File savedFile(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "plan_package");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "disabled_saved.json");
    }

    /** 保存方案 zip 中的 disabled.json（CurseForge 整合包模式下外层方案 zip 不保留，单独缓存） */
    public static void saveSaved(Context ctx, byte[] data) {
        if (ctx == null) return;
        File f = savedFile(ctx);
        if (data == null || data.length == 0) {
            clearSaved(ctx);
            return;
        }
        try (FileOutputStream os = new FileOutputStream(f)) {
            os.write(data);
        } catch (IOException ignored) {
        }
    }

    public static byte[] loadSaved(Context ctx) {
        if (ctx == null) return null;
        File f = savedFile(ctx);
        if (!f.isFile() || f.length() <= 0 || f.length() > MAX_JSON_BYTES) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    public static void clearSaved(Context ctx) {
        if (ctx == null) return;
        File f = savedFile(ctx);
        if (f.exists()) f.delete();
    }

    /** 解析 disabled.json 中的模组名称列表（兼容数组、对象、映射与逐行文本） */
    public static List<String> parseNames(byte[] data) {
        List<String> raw = new ArrayList<>();
        if (data == null || data.length == 0) return raw;
        String text = new String(data, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String t = text.trim();
        if (t.isEmpty()) return raw;
        boolean parsed = false;
        try {
            if (t.startsWith("[")) {
                collectArray(new JSONArray(t), raw);
                parsed = true;
            } else if (t.startsWith("{")) {
                collectObject(new JSONObject(t), raw);
                parsed = true;
            }
        } catch (Throwable ignored) {
            parsed = false;
        }
        if (!parsed) {
            for (String line : t.split("[\\r\\n,;]+")) {
                String s = cleanup(line);
                if (!s.isEmpty()) raw.add(s);
            }
        }
        LinkedHashSet<String> uniq = new LinkedHashSet<>();
        for (String s : raw) {
            String c = cleanup(s);
            if (!c.isEmpty()) uniq.add(c);
        }
        return new ArrayList<>(uniq);
    }

    private static void collectArray(JSONArray arr, List<String> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            Object o = arr.opt(i);
            if (o == null || o == JSONObject.NULL) continue;
            if (o instanceof String) {
                out.add((String) o);
            } else if (o instanceof JSONObject) {
                JSONObject jo = (JSONObject) o;
                String found = "";
                for (String k : NAME_KEYS) {
                    if (!jo.has(k)) continue;
                    Object v = jo.opt(k);
                    if (v instanceof String && !((String) v).trim().isEmpty()) {
                        found = (String) v;
                        break;
                    }
                }
                if (!found.isEmpty()) {
                    out.add(found);
                } else {
                    Iterator<String> it = jo.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        Object v = jo.opt(k);
                        if (v instanceof Boolean && (Boolean) v) out.add(k);
                        else if (v instanceof String && looksLikeModFile((String) v)) out.add((String) v);
                    }
                }
            } else if (o instanceof JSONArray) {
                collectArray((JSONArray) o, out);
            } else {
                out.add(String.valueOf(o));
            }
        }
    }

    private static void collectObject(JSONObject jo, List<String> out) {
        if (jo == null) return;
        boolean consumed = false;
        for (String k : LIST_KEYS) {
            if (!jo.has(k)) continue;
            Object v = jo.opt(k);
            if (v instanceof JSONArray) {
                collectArray((JSONArray) v, out);
                consumed = true;
            } else if (v instanceof JSONObject) {
                collectObject((JSONObject) v, out);
                consumed = true;
            }
        }
        Iterator<String> it = jo.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (META_KEYS.contains(k)) continue;
            if (k.startsWith("_")) continue;
            Object v = jo.opt(k);
            if (v instanceof JSONArray || v instanceof JSONObject) continue;
            if (v instanceof Boolean) {
                if ((Boolean) v) out.add(k);
            } else if (v instanceof String) {
                String sv = ((String) v).trim();
                boolean keyLooks = looksLikeModFile(k);
                boolean valLooks = looksLikeModFile(sv);
                boolean enabled = sv.equalsIgnoreCase("true") || sv.equalsIgnoreCase("false");
                if (keyLooks || !enabled) out.add(k);
                if (valLooks && !sv.equalsIgnoreCase(k)) out.add(sv);
            } else if (v != null && v != JSONObject.NULL) {
                out.add(k);
            }
        }
        if (consumed) {
            // 已从列表字段收集，剩余键仅当形似模组文件名时补充
            Iterator<String> it2 = jo.keys();
            while (it2.hasNext()) {
                String k = it2.next();
                if (META_KEYS.contains(k)) continue;
                boolean isListKey = false;
                for (String lk : LIST_KEYS) if (lk.equals(k)) isListKey = true;
                if (isListKey) continue;
                if (looksLikeModFile(k)) out.add(k);
            }
        }
    }

    private static boolean looksLikeModFile(String s) {
        if (s == null) return false;
        String l = s.toLowerCase(Locale.ROOT);
        return l.endsWith(".jar") || l.endsWith(".jar.disabled") || l.endsWith(".zip")
                || l.endsWith(".litemod") || l.endsWith(".disabled");
    }

    private static String cleanup(String s) {
        if (s == null) return "";
        String v = s.trim();
        if (v.startsWith("\uFEFF")) v = v.substring(1).trim();
        while (v.length() >= 2) {
            char a = v.charAt(0), b = v.charAt(v.length() - 1);
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'') || (a == '[' && b == ']')) {
                v = v.substring(1, v.length() - 1).trim();
            } else {
                break;
            }
        }
        v = v.replace('\\', '/');
        while (v.startsWith("/")) v = v.substring(1);
        while (v.startsWith("./")) v = v.substring(2);
        int slash = v.lastIndexOf('/');
        if (slash >= 0) v = v.substring(slash + 1);
        return v.trim();
    }

    private static boolean isAlnum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z');
    }

    private static boolean tokenContains(String base, String key) {
        if (key.isEmpty()) return false;
        int from = 0;
        while (true) {
            int i = base.indexOf(key, from);
            if (i < 0) return false;
            boolean left = i == 0 || !isAlnum(base.charAt(i - 1));
            int end = i + key.length();
            boolean right = end >= base.length() || !isAlnum(base.charAt(end));
            if (left && right) return true;
            from = i + 1;
        }
    }

    /**
     * 在 baseDir/mods 中检索并重命名对应模组。
     * workDir 用于生成返回的相对路径（instance 根目录；packZip 模式下 baseDir 可能为 workDir/overrides）。
     */
    public static Result apply(File workDir, File baseDir, byte[] data, OptimizerEngine.Callback cb) {
        Result res = new Result();
        List<String> names = parseNames(data);
        if (names.isEmpty()) {
            if (cb != null) cb.log(OptimizerEngine.INFO, "disabled.json 内容为空，已跳过模组禁用检测");
            return res;
        }
        File mods = new File(baseDir, "mods");
        if (!mods.isDirectory()) {
            res.unmatched = names.size();
            res.unmatchedNames.addAll(names);
            if (cb != null) {
                cb.log(OptimizerEngine.WARN, "disabled.json 检测到 " + names.size()
                        + " 个待禁用模组，但实例中没有 mods 目录");
            }
            return res;
        }
        File[] list = mods.listFiles();
        List<File> activeJars = new ArrayList<>();
        List<String> disabledLower = new ArrayList<>();
        if (list != null) {
            for (File f : list) {
                if (!f.isFile()) continue;
                String low = f.getName().toLowerCase(Locale.ROOT);
                if (low.endsWith(".jar")) activeJars.add(f);
                else if (low.endsWith(".jar.disabled")) disabledLower.add(low);
            }
        }
        String workAbs = workDir.getAbsolutePath();
        String baseAbs = baseDir.getAbsolutePath();
        String baseRel = "";
        if (!baseAbs.equals(workAbs) && baseAbs.startsWith(workAbs + File.separator)) {
            baseRel = baseAbs.substring(workAbs.length() + 1).replace(File.separatorChar, '/');
        }
        for (String entry : names) {
            String lower = cleanup(entry).toLowerCase(Locale.ROOT);
            if (lower.isEmpty()) continue;
            if (lower.endsWith(".disabled")) lower = lower.substring(0, lower.length() - 9);
            if (lower.isEmpty()) continue;
            String eNoJar = lower.endsWith(".jar") ? lower.substring(0, lower.length() - 4) : lower;
            List<File> exact = new ArrayList<>();
            List<File> fuzzy = new ArrayList<>();
            for (File f : activeJars) {
                String fn = f.getName().toLowerCase(Locale.ROOT);
                String base = fn.substring(0, fn.length() - 4);
                if (fn.equals(lower) || fn.equals(eNoJar + ".jar")
                        || base.equals(lower) || base.equals(eNoJar)) {
                    exact.add(f);
                } else if (eNoJar.length() >= 2 && tokenContains(base, eNoJar)) {
                    fuzzy.add(f);
                }
            }
            List<File> hits = !exact.isEmpty() ? exact : fuzzy;
            if (hits.isEmpty()) {
                boolean already = false;
                for (String dn : disabledLower) {
                    String dNoDisabled = dn.endsWith(".disabled")
                            ? dn.substring(0, dn.length() - 9) : dn; // strip ".disabled" -> foo.jar
                    String dBase = dNoDisabled.endsWith(".jar")
                            ? dNoDisabled.substring(0, dNoDisabled.length() - 4) : dNoDisabled;
                    if (dn.equals(lower + ".disabled") || dn.equals(eNoJar + ".jar.disabled")
                            || dBase.equals(lower) || dBase.equals(eNoJar)) {
                        already = true;
                        break;
                    }
                }
                if (already) {
                    res.alreadyDisabled++;
                } else {
                    res.unmatched++;
                    res.unmatchedNames.add(cleanup(entry));
                    if (cb != null) {
                        cb.log(OptimizerEngine.WARN, "  · disabled.json 未在实例 mods 中找到: " + cleanup(entry));
                    }
                }
                continue;
            }
            for (File f : hits) {
                if (!activeJars.remove(f)) continue;
                String newName = f.getName() + ".disabled";
                File target = new File(mods, newName);
                if (target.exists() && target.isFile()) target.delete();
                if (f.renameTo(target)) {
                    res.matched++;
                    String oldRel = joinRel(baseRel, "mods/" + f.getName());
                    String newRel = joinRel(baseRel, "mods/" + newName);
                    res.renames.add(new Rename(oldRel, newRel));
                    if (cb != null) {
                        cb.log(OptimizerEngine.OK, "✓ disabled.json 已禁用模组: " + f.getName()
                                + " → " + newName);
                    }
                } else if (cb != null) {
                    cb.log(OptimizerEngine.WARN, "  · 禁用模组失败（无法重命名）: " + f.getName());
                }
            }
        }
        if (cb != null) {
            StringBuilder sb = new StringBuilder("disabled.json 检测完成：禁用 ")
                    .append(res.matched).append(" 个");
            if (res.alreadyDisabled > 0) sb.append("，已处于禁用状态 ").append(res.alreadyDisabled).append(" 个");
            if (res.unmatched > 0) sb.append("，未匹配 ").append(res.unmatched).append(" 个");
            cb.log(OptimizerEngine.OK, "✓ " + sb);
        }
        return res;
    }

    private static String joinRel(String base, String rel) {
        return base == null || base.isEmpty() ? rel : base + "/" + rel;
    }

    private static void merge(Result into, Result from) {
        into.matched += from.matched;
        into.alreadyDisabled += from.alreadyDisabled;
        into.unmatched += from.unmatched;
        into.renames.addAll(from.renames);
        into.unmatchedNames.addAll(from.unmatchedNames);
    }

    /** CurseForge 安装流程：应用导入时缓存的外层 disabled.json 与整合包 zip 内的 disabled.json（不存在则跳过） */
    public static Result applyForCurse(Context ctx, File workDir, File packZip,
                                       OptimizerEngine.Callback cb) {
        Result combined = new Result();
        byte[] saved = loadSaved(ctx);
        if (saved != null) {
            merge(combined, apply(workDir, workDir, saved, cb));
        }
        byte[] inner = readFromZip(packZip);
        if (inner != null) {
            merge(combined, apply(workDir, workDir, inner, cb));
        }
        return combined;
    }
}
