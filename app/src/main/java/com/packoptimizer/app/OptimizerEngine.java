package com.packoptimizer.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 配置驱动的整合包自动优化引擎。
 * 所有优化动作均由用户可编辑的 Plan 决定，不包含硬编码模组清单。
 */
public final class OptimizerEngine {

    public static final int INFO = 0;
    public static final int OK = 1;
    public static final int WARN = 2;
    public static final int ERR = 3;

    public interface Callback {
        void log(int level, String message);
        void progress(int current, int total);
    }

    public static class DetectionResult {
        public String packName = "";
        public String mcVersion = "未识别";
        public String loader = "未识别";
        public String loaderVersion = "";
        public String side = "未知";
        public String modpackName = "";
        public String modpackVersion = "";
        public String modpackType = "";
        public boolean isModpack = false;
        public String inheritedFrom = "";
        public String mainClass = "";
        public String jarId = "";
        /** 是否成功解析了 versions/<id>/<id>.json（FCL 版本入口） */
        public boolean versionJsonOk = false;
        public int modCount;
        public int disabledModCount;
        public int configCount;
        public Set<String> modNames = new HashSet<>();
        public Set<String> disabledModNames = new HashSet<>();
        public boolean hasOptiFine;
        private int mcConfidence = 0;
        private int loaderConfidence = 0;
        private int nameConfidence = 0;

        private void setMc(String v, int conf) {
            if (v != null && !v.isEmpty() && conf >= mcConfidence) {
                mcVersion = v;
                mcConfidence = conf;
            }
        }
        private void setLoader(String v, String lv, int conf) {
            if (v != null && !v.isEmpty() && conf >= loaderConfidence) {
                boolean changed = !v.equals(loader);
                loader = v;
                if (lv != null && !lv.isEmpty()) loaderVersion = lv;
                else if (changed) loaderVersion = "";
                loaderConfidence = conf;
            }
        }
        private void setName(String v, int conf) {
            if (v != null && !v.trim().isEmpty() && conf >= nameConfidence) {
                packName = v.trim();
                nameConfidence = conf;
            }
        }
    }

    public static class Result {
        public boolean success;
        public String message = "";
        public Set<String> changedFiles = new HashSet<>();
        public int configTotal;
        public int configDone;
        public int disabledConflicts;
        public String backupPath = "";
    }

    private OptimizerEngine() {}

    private static final java.util.regex.Pattern MC_VER =
            java.util.regex.Pattern.compile("1\\.\\d+\\.\\d+");
    private static final java.util.regex.Pattern LOADER_MC =
            java.util.regex.Pattern.compile("(?:forge|neoforge|fabric|quilt)[-_]?(1\\.\\d+\\.\\d+)",
                    java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern NEO_MC =
            java.util.regex.Pattern.compile("neoforge[-_]?(2[0-9]\\.\\d+)",
                    java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern NUM_VER =
            java.util.regex.Pattern.compile("\\d+\\.\\d+(?:\\.\\d+)+");

    private static String firstMatch(String text, java.util.regex.Pattern p) {
        if (text == null) return "";
        java.util.regex.Matcher m = p.matcher(text);
        return m.find() ? (m.groupCount() >= 1 ? m.group(1) : m.group()) : "";
    }

    private static String neoToMc(String neo) {
        String[] p = neo.split("\\.");
        if (p.length < 2) return "";
        try {
            int major = Integer.parseInt(p[0]);
            // NeoForge 正式版本号从 20.x 起（对应 MC 1.20.x）; 早期 FML 独立版本号(4.x)不换算
            if (major < 20 || major > 99) return "";
            int minor = Integer.parseInt(p[1]);
            return "1." + major + (minor == 0 ? "" : "." + minor);
        } catch (NumberFormatException e) {
            return "";
        }
    }

    /** 解析 Forge 版本前缀中的 MC 版本，如 1.20.1-47.4.0 → 1.20.1 / 47.4.0 */
    private static String forgeMcPrefix(String ver) {
        if (ver == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(1\\.\\d+(?:\\.\\d+)?)-").matcher(ver);
        return m.find() ? m.group(1) : "";
    }

    private static String stripForgeMcPrefix(String ver) {
        if (ver == null) return "";
        return ver.replaceFirst("^1\\.\\d+(?:\\.\\d+)?-", "");
    }

    /**
     * 按 FCL LibraryAnalyzer 规则解析 version JSON 的 libraries：
     * 通过 group:artifact:version 判断 Fabric/Forge/NeoForge/Quilt 与 OptiFine。
     */
    private static void parseFclLibraries(JSONArray libs, DetectionResult r, int conf) {
        if (libs == null) return;
        for (int i = 0; i < libs.length(); i++) {
            JSONObject lib = libs.optJSONObject(i);
            if (lib == null) continue;
            String name = lib.optString("name", "");
            if (name.isEmpty()) continue;
            String[] p = name.split(":");
            if (p.length < 2) continue;
            String group = p[0].toLowerCase(Locale.ROOT);
            String artifact = p[1].toLowerCase(Locale.ROOT);
            String ver = p.length >= 3 ? p[2] : "";
            if (group.equals("net.fabricmc") && artifact.equals("fabric-loader")) {
                r.setLoader("Fabric", ver, conf);
            } else if (group.equals("net.minecraftforge")
                    && (artifact.equals("forge") || artifact.equals("fmlloader"))) {
                String mc = forgeMcPrefix(ver);
                if (!mc.isEmpty()) r.setMc(mc, conf);
                r.setLoader("Forge", stripForgeMcPrefix(ver), conf);
            } else if (group.startsWith("net.neoforged")
                    && (artifact.equals("neoforge") || artifact.equals("core")
                    || artifact.equals("loader") || group.contains("fancymodloader"))) {
                String mcPrefix = forgeMcPrefix(ver);
                String lv = stripForgeMcPrefix(ver);
                r.setLoader("NeoForge", lv, conf);
                if (!mcPrefix.isEmpty()) {
                    r.setMc(mcPrefix, conf);
                } else {
                    String mc = neoToMc(lv);
                    if (!mc.isEmpty()) r.setMc(mc, conf);
                }
            } else if (group.equals("org.quiltmc") && artifact.equals("quilt-loader")) {
                r.setLoader("Quilt", ver, conf);
            } else if (group.startsWith("com.cleanroommc") && artifact.contains("cleanroom")) {
                r.setLoader("Cleanroom", ver, conf);
                r.setMc("1.12.2", conf);
            } else if (group.contains("optifine") && !artifact.contains("launchwrapper")) {
                r.hasOptiFine = true;
            } else if (group.equals("net.minecraft")
                    && (artifact.equals("client") || artifact.equals("minecraft") || artifact.equals("server"))
                    && !ver.isEmpty()) {
                String mc = firstMatch(ver, MC_VER);
                if (!mc.isEmpty()) r.setMc(mc, conf);
            }
        }
    }

    /** 解析 FCL 的 modpack.cfg（ModpackConfiguration）：name/version/type */
    private static void parseModpackCfg(File f, DetectionResult r, int conf) {
        if (f == null || !f.isFile() || f.length() > 4 * 1024 * 1024) return;
        try {
            String txt = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JSONObject jo = new JSONObject(txt);
            r.isModpack = true;
            String nm = jo.optString("name", "");
            String ver = jo.optString("version", "");
            String type = jo.optString("type", "");
            if (!nm.isEmpty()) {
                r.modpackName = nm;
                r.setName(nm, conf);
            }
            if (!ver.isEmpty()) r.modpackVersion = ver;
            if (!type.isEmpty()) r.modpackType = type;
        } catch (Exception ignored) {
        }
    }

    /** 从版本 ID / 加载器标识 / 文件名中提取版本与加载器 */
    private static void parseLoaderHint(String text, DetectionResult r, int conf) {
        if (text == null || text.isEmpty()) return;
        String low = text.toLowerCase(Locale.ROOT);
        String mc = firstMatch(low, LOADER_MC);
        if (mc.isEmpty()) mc = firstMatch(low, MC_VER);
        if (mc.isEmpty()) {
            String neoMc = firstMatch(low, NEO_MC);
            if (!neoMc.isEmpty()) mc = neoToMc(neoMc);
        }
        if (!mc.isEmpty()) r.setMc(mc, conf);

        String loader = "";
        String lv = "";
        if (low.contains("cleanroom")) {
            loader = "Cleanroom";
            String rest = low.substring(low.indexOf("cleanroom") + "cleanroom".length());
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(\\d+\\.\\d+(?:\\.\\d+)*(?:-(?:alpha|beta|rc)\\d*)?)")
                    .matcher(rest);
            if (m.find()) lv = m.group(1);
            if (mc.isEmpty()) {
                mc = "1.12.2";
                r.setMc(mc, conf);
            }
        } else if (low.contains("neoforge")) {
            loader = "NeoForge";
            java.util.regex.Matcher m = NUM_VER.matcher(low.substring(low.indexOf("neoforge")));
            if (m.find()) lv = m.group();
        } else if (low.contains("forge")) {
            loader = "Forge";
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("forge[-_]?(?:" + MC_VER.pattern() + "[-_])?(\\d+\\.\\d+(?:\\.\\d+)+)",
                            java.util.regex.Pattern.CASE_INSENSITIVE).matcher(low);
            if (m.find()) lv = m.group(1);
        } else if (low.contains("fabric")) {
            loader = "Fabric";
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("fabric[-_]?(?:loader[-_]?)?(\\d+\\.\\d+(?:\\.\\d+)+)",
                            java.util.regex.Pattern.CASE_INSENSITIVE).matcher(low);
            if (m.find()) lv = m.group(1);
            else if (low.contains("fabric-loader")) lv = firstMatch(low, NUM_VER);
        } else if (low.contains("quilt")) {
            loader = "Quilt";
            java.util.regex.Matcher m = NUM_VER.matcher(low);
            if (m.find() && !m.group().startsWith("1.")) lv = m.group();
        }
        if (!loader.isEmpty()) r.setLoader(loader, lv, conf);
    }

    private static boolean parseJsonFile(File f, DetectionResult r, int conf) {
        if (f == null || !f.isFile() || f.length() > 4 * 1024 * 1024) return false;
        try {
            String txt = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JSONObject jo = new JSONObject(txt);
            String fileName = f.getName().toLowerCase(Locale.ROOT);
            String nm = jo.optString("name", "");
            if (!nm.isEmpty()) {
                r.setName(nm, conf);
                if (fileName.equals("manifest.json") || fileName.equals("modrinth.index.json")) {
                    r.modpackName = nm;
                    r.isModpack = true;
                    if (r.modpackType.isEmpty()) {
                        r.modpackType = fileName.equals("manifest.json") ? "CurseForge" : "Modrinth";
                    }
                    String mv = jo.optString("version", "");
                    if (mv.isEmpty()) mv = jo.optString("versionId", "");
                    if (!mv.isEmpty()) r.modpackVersion = mv;
                }
            }
            if (jo.has("minecraft")) {
                JSONObject mc = jo.optJSONObject("minecraft");
                if (mc != null) {
                    String v = mc.optString("version", "");
                    if (!v.isEmpty()) r.setMc(v, conf);
                    JSONArray ml = mc.optJSONArray("modLoaders");
                    if (ml != null) for (int i = 0; i < ml.length(); i++) {
                        JSONObject o = ml.optJSONObject(i);
                        parseLoaderHint(o != null ? o.optString("id", "") : ml.optString(i), r, conf);
                    }
                }
            }
            if (jo.has("dependencies")) {
                JSONObject dep = jo.optJSONObject("dependencies");
                if (dep != null) {
                    String v = dep.optString("minecraft", "");
                    if (!v.isEmpty()) r.setMc(v, conf);
                    if (dep.has("fabric-loader")) r.setLoader("Fabric", dep.optString("fabric-loader"), conf);
                    else if (dep.has("neoforge")) r.setLoader("NeoForge", dep.optString("neoforge"), conf);
                    else if (dep.has("forge")) r.setLoader("Forge", dep.optString("forge"), conf);
                    else if (dep.has("quilt-loader")) r.setLoader("Quilt", dep.optString("quilt-loader"), conf);
                    else if (dep.has("cleanroom")) r.setLoader("Cleanroom", dep.optString("cleanroom"), conf);
                }
            }
            if (jo.has("modLoaders")) {
                JSONArray arr = jo.optJSONArray("modLoaders");
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    parseLoaderHint(arr.optString(i), r, conf);
                }
            }
            if (jo.has("components")) {
                JSONArray arr = jo.optJSONArray("components");
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    JSONObject c = arr.optJSONObject(i);
                    if (c == null) continue;
                    String uid = c.optString("uid", "").toLowerCase(Locale.ROOT);
                    String ver = c.optString("version", "");
                    if (uid.equals("net.minecraft") && !ver.isEmpty()) r.setMc(ver, conf);
                    else if (uid.equals("net.minecraftforge")) r.setLoader("Forge", ver, conf);
                    else if (uid.equals("net.neoforged")) r.setLoader("NeoForge", ver, conf);
                    else if (uid.equals("net.fabricmc.fabric-loader")) r.setLoader("Fabric", ver, conf);
                    else if (uid.equals("org.quiltmc.quilt-loader")) r.setLoader("Quilt", ver, conf);
                }
            }
            if (jo.has("inheritsFrom")) {
                String inh = jo.optString("inheritsFrom", "");
                if (!inh.isEmpty()) {
                    r.inheritedFrom = inh;
                    String mc = firstMatch(inh, MC_VER);
                    if (!mc.isEmpty()) r.setMc(mc, conf);
                }
            }
            if (jo.has("jar")) {
                String j = jo.optString("jar", "");
                if (!j.isEmpty()) r.jarId = j;
            }
            if (jo.has("minecraftVersion")) {
                String mv = jo.optString("minecraftVersion", "");
                String mc = firstMatch(mv, MC_VER);
                if (!mc.isEmpty()) r.setMc(mc, conf);
            }
            if (jo.has("id")) parseLoaderHint(jo.optString("id"), r, conf);
            if (jo.has("mainClass")) {
                String main = jo.optString("mainClass", "");
                r.mainClass = main;
                if (main.contains("cleanroommc") || main.contains("bouncepad") || main.startsWith("top.outlands")) {
                    r.setLoader("Cleanroom", "", conf);
                    r.setMc("1.12.2", conf);
                } else if (main.contains("fabricmc")) r.setLoader("Fabric", "", conf);
                else if (main.contains("quiltmc")) r.setLoader("Quilt", "", conf);
                else if (main.contains("neoforged")) r.setLoader("NeoForge", "", conf);
                else if (main.contains("modlauncher") || main.contains("minecraftforge")) r.setLoader("Forge", "", conf);
            }
            if (jo.has("libraries")) parseFclLibraries(jo.optJSONArray("libraries"), r, conf);
            if (jo.has("patches")) {
                JSONArray patches = jo.optJSONArray("patches");
                if (patches != null) for (int i = 0; i < patches.length(); i++) {
                    JSONObject pj = patches.optJSONObject(i);
                    if (pj == null) continue;
                    String pMain = pj.optString("mainClass", "");
                    String pUid = pj.optString("uid", "");
                    if ("cleanroom".equalsIgnoreCase(pUid) || pMain.contains("cleanroommc")
                            || pMain.contains("bouncepad") || pMain.startsWith("top.outlands")) {
                        r.setLoader("Cleanroom", "", conf);
                        r.setMc("1.12.2", conf);
                    }
                    if (pj.has("libraries")) {
                        parseFclLibraries(pj.optJSONArray("libraries"), r, conf);
                    }
                }
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void parseIniName(File f, DetectionResult r, int conf) {
        if (f == null || !f.isFile() || f.length() > 512 * 1024) return;
        try {
            java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                    "(?im)^\\s*(?:name|instance ?name)\\s*[=:]\\s*[\"']?([^\"'\\r\\n]+)");
            java.util.regex.Matcher m = p.matcher(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (m.find()) r.setName(m.group(1), conf);
        } catch (Exception ignored) {
        }
    }

    private static void scanLibraries(File dir, DetectionResult r, int conf, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 4) return;
        File[] a = dir.listFiles();
        if (a == null) return;
        for (File f : a) {
            if (!f.isDirectory()) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            boolean comGroup = n.equals("com");
            if (comGroup || n.contains("forge") || n.contains("neoforged") || n.contains("fabricmc")
                    || n.contains("quiltmc") || n.contains("cleanroom") || n.equals("minecraft")) {
                String hint = f.getAbsolutePath().replace(File.separator, "/").toLowerCase(Locale.ROOT);
                int idx = hint.indexOf("libraries/");
                if (idx >= 0) hint = hint.substring(idx);
                parseLoaderHint(hint, r, conf);
                File[] subs = f.listFiles();
                if (subs != null) for (File s : subs) {
                    if (s.isDirectory()) parseLoaderHint(hint + "/" + s.getName(), r, conf);
                }
            }
            scanLibraries(f, r, conf, depth + 1);
        }
    }

    /** 识别整合包名称、MC 版本、加载器、端类型与现有文件 */
    public static DetectionResult detect(File workDir) {
        DetectionResult r = new DetectionResult();
        r.setName(workDir.getName(), 1);

        // 1. 整合包元数据（最高可信度）
        parseModpackCfg(new File(workDir, "modpack.cfg"), r, 5);
        parseJsonFile(new File(workDir, "manifest.json"), r, 5);
        parseJsonFile(new File(workDir, "modrinth.index.json"), r, 5);
        parseJsonFile(new File(workDir, "mmc-pack.json"), r, 5);
        parseIniName(new File(workDir, "instance.cfg"), r, 4);
        parseIniName(new File(workDir, "instance.toml"), r, 4);
        parseJsonFile(new File(workDir, "version.json"), r, 3);

        // 2. versions/<id>/<id>.json（FCL 版本入口；库解析可信度高于文件名猜测）
        File versions = new File(workDir, "versions");
        File[] versionFiles = versions.listFiles();
        if (versionFiles != null) {
            for (File f : versionFiles) {
                if (f.isDirectory()) {
                    File canon = new File(f, f.getName() + ".json");
                    if (parseJsonFile(canon, r, 4)) r.versionJsonOk = true;
                    File[] sub = f.listFiles();
                    if (sub != null) for (File s : sub) {
                        if (s.getName().endsWith(".json") && !s.getName().equals(canon.getName())) {
                            parseJsonFile(s, r, 3);
                        } else if (s.getName().endsWith(".jar")) {
                            parseLoaderHint(s.getName(), r, 2);
                        }
                    }
                } else if (f.getName().endsWith(".json")) {
                    parseJsonFile(f, r, 4);
                } else if (f.getName().endsWith(".jar")) {
                    parseLoaderHint(f.getName(), r, 2);
                }
            }
        }

        // 3. libraries 目录中的加载器与 MC 版本（FCL 安装器的兜底依据）
        File libs = new File(workDir, "libraries");
        if (libs.isDirectory()) scanLibraries(libs, r, 2, 0);

        // 4. mods 目录：统计模组（与 FCL ModManager 一致，含 .litemod 与禁用后缀）
        File mods = new File(workDir, "mods");
        File config = new File(workDir, "config");
        File[] modFiles = mods.listFiles();
        if (modFiles != null) {
            for (File f : modFiles) {
                if (!f.isFile()) continue;
                String raw = f.getName();
                String n = raw.toLowerCase(Locale.ROOT);
                String base = n;
                boolean disabled = false;
                if (n.endsWith(".disabled")) {
                    base = n.substring(0, n.length() - 9);
                    disabled = true;
                } else if (n.endsWith(".old")) {
                    base = n.substring(0, n.length() - 4);
                    disabled = true;
                }
                boolean modFile = base.endsWith(".jar") || base.endsWith(".zip") || base.endsWith(".litemod");
                if (!modFile) continue;
                if (disabled) {
                    r.disabledModCount++;
                    r.disabledModNames.add(raw);
                    continue;
                }
                r.modCount++;
                r.modNames.add(raw);
                if (base.contains("optifine")) r.hasOptiFine = true;
                parseLoaderHint(base, r, 2);
                if (r.mcVersion.equals("未识别")) {
                    String v = firstMatch(base, MC_VER);
                    if (!v.isEmpty()) r.setMc(v, 1);
                }
            }
        }
        File[] cfg = config.listFiles();
        if (cfg != null) r.configCount = cfg.length;

        // 4.5 CleanroomRelauncher：Forge 1.12.2 实例配置了 relauncher 时实际以 Cleanroom 启动
        boolean relauncher = new File(config, "relauncher.json").isFile();
        if (!relauncher && modFiles != null) {
            for (File f : modFiles) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if ((n.contains("cleanroom") && n.contains("relauncher"))
                        || n.contains("cleanroomrelauncher")) {
                    relauncher = true;
                    break;
                }
            }
        }
        if (relauncher) {
            String selVer = "";
            File rc = new File(config, "relauncher.json");
            if (rc.isFile() && rc.length() > 0 && rc.length() < 256 * 1024) {
                java.io.FileInputStream fin = null;
                try {
                    fin = new java.io.FileInputStream(rc);
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = fin.read(buf)) > 0) bos.write(buf, 0, n);
                    JSONObject rj = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                    if (rj.has("enableRelauncher") && !rj.optBoolean("enableRelauncher", true)) {
                        relauncher = false;
                    } else {
                        selVer = rj.optString("selectedVersion", "");
                    }
                } catch (Exception ignored) {
                } finally {
                    if (fin != null) try { fin.close(); } catch (Exception ignored) { }
                }
            }
            if (relauncher) {
                r.setLoader("Cleanroom", selVer, 5);
                r.setMc("1.12.2", 5);
            }
        }

        // 5. 目录名兜底（例如 "1.20.1-forge-47.4.0"）
        if (r.mcVersion.equals("未识别") || r.loader.equals("未识别")) {
            parseLoaderHint(workDir.getName(), r, 1);
        }
        if (r.packName.isEmpty()) r.packName = workDir.getName();

        boolean hasVersionJson = versions.isDirectory();
        if (new File(workDir, "server.properties").exists()
                || new File(workDir, "eula.txt").exists()
                || (!hasVersionJson && libs.isDirectory() && !new File(workDir, "options.txt").exists())) {
            r.side = "服务端";
        } else if (r.modCount > 0 || config.isDirectory() || new File(workDir, "options.txt").exists()) {
            r.side = "客户端";
        }
        return r;
    }

    public static List<Plan.ConfigRule> applicableConfigs(Plan plan, int side, Set<String> modules) {
        List<Plan.ConfigRule> out = new ArrayList<>();
        for (Plan.ConfigRule r : plan.configs) {
            if (!r.enabled) continue;
            if (!r.side.equals("both") && !r.side.equals(sideName(side))) continue;
            if (!r.module.isEmpty() && !modules.contains(r.module)) continue;
            out.add(r);
        }
        return out;
    }

    private static String sideName(int side) {
        return side == 1 ? "server" : "client";
    }

    private static boolean contains(List<String> arr, String v) {
        for (String s : arr) if (s.equalsIgnoreCase(v)) return true;
        return false;
    }

    /** 检索文件：识别 + 配置匹配 + 冲突检测 + 诊断 */
    public static void scan(File workDir, Plan plan, int side, Set<String> modules, Callback cb) {
        cb.log(INFO, "=== 开始检索整合包文件（方案: " + plan.name + "）===");
        DetectionResult d = detect(workDir);
        cb.log(INFO, "识别结果: MC " + d.mcVersion + " / " + d.loader
                + (d.loaderVersion.isEmpty() ? "" : " " + d.loaderVersion) + " / " + d.side);
        cb.log(INFO, "MOD 文件数: " + d.modCount + "  |  配置文件数: " + d.configCount);

        List<Plan.ConfigRule> configs = applicableConfigs(plan, side, modules);
        int cfgHave = 0;
        for (Plan.ConfigRule r : configs) if (new File(workDir, r.path).exists()) cfgHave++;
        cb.log(INFO, "方案配置文件: " + cfgHave + "/" + configs.size() + " 已存在");

        List<String> conflicts = findConflicts(d, plan);
        if (conflicts.isEmpty()) cb.log(OK, "✓ 未发现方案定义的模组冲突");
        else for (String c : conflicts) cb.log(WARN, c);

        diagnose(workDir, plan, d, cb);
        cb.log(OK, "=== 检索完成 ===");
    }

    /** 按方案规则检测冲突 */
    public static List<String> findConflicts(DetectionResult d, Plan plan) {
        List<String> out = new ArrayList<>();
        for (Plan.ConflictRule c : plan.conflicts) {
            if (!Plan.matchesAny(String.join("|", d.modNames), c.keywordsA)) continue;
            if (!Plan.matchesAny(String.join("|", d.modNames), c.keywordsB)) continue;
            String tail = "disable_a".equals(c.action) ? "（策略: 禁用 A 组）"
                    : ("disable_b".equals(c.action) ? "（策略: 禁用 B 组）" : "（仅警告）");
            out.add("⚠ " + c.name + tail + (c.note.isEmpty() ? "" : " · " + c.note));
        }
        return out;
    }

    /** 按方案冲突规则将指定模组移入禁用目录（可逆，不直接删除） */
    public static Set<String> fixConflicts(File workDir, Plan plan, Callback cb) {
        Set<String> changed = new HashSet<>();
        DetectionResult d = detect(workDir);
        File mods = new File(workDir, "mods");
        File disabled = new File(workDir, "mods_disabled_by_pack_optimizer");
        for (Plan.ConflictRule c : plan.conflicts) {
            String action = c.action;
            if (!"disable_a".equals(action) && !"disable_b".equals(action)) continue;
            List<String> targetKeywords = "disable_a".equals(action) ? c.keywordsA : c.keywordsB;
            File[] files = mods.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (!f.isFile()) continue;
                if (!Plan.matchesAny(f.getName(), targetKeywords)) continue;
                disabled.mkdirs();
                File dest = new File(disabled, f.getName());
                if (dest.exists()) dest.delete();
                if (f.renameTo(dest)) {
                    changed.add("mods_disabled_by_pack_optimizer/" + dest.getName());
                    cb.log(OK, "✓ 冲突处理 [" + c.name + "]: 已禁用 " + f.getName()
                            + " → mods_disabled_by_pack_optimizer/");
                }
            }
        }
        if (changed.isEmpty()) cb.log(INFO, "无需按方案禁用冲突模组");
        return changed;
    }

    /** 整合包诊断评分与建议 */
    public static void diagnose(File workDir, Plan plan, DetectionResult d, Callback cb) {
        int score = 60;
        List<String> advice = new ArrayList<>();
        String all = String.join("|", d.modNames).toLowerCase(Locale.ROOT);
        if (all.contains("optifine")) {
            score -= 12;
            advice.add("检测到 OptiFine：在大型整合包中易与渲染优化模组冲突，建议在方案中调整渲染器规则");
        }
        if (all.contains("embeddium") || all.contains("sodium") || all.contains("oculus") || all.contains("iris")) {
            score += 15;
        } else {
            advice.add("未发现渲染优化模组：可在方案配置中启用/添加 Embeddium、Sodium 等规则");
        }
        if (!findConflicts(d, plan).isEmpty()) {
            score -= 10;
            advice.add("存在规则定义的冲突，可在主页使用「冲突修复」按方案处理");
        }
        if (d.modCount > 150) {
            score -= 5;
            advice.add("模组数超过 150：建议为 PojavLauncher/HMCL-PE 分配至少 4~6GB 内存，并添加 JVM 参数 -XX:+UseG1GC");
        }
        if ("服务端".equals(d.side)) {
            advice.add("服务端建议 view-distance=8~10、simulation-distance=5~6，并定期预生成区块");
        }
        score = Math.max(10, Math.min(99, score));
        cb.log(OK, "【整合包诊断】评分: " + score + "/100 · MOD " + d.modCount + " 个 · 配置 " + d.configCount + " 项");
        for (String a : advice) cb.log(INFO, "  · 建议: " + a);
    }

    /** 一键优化：严格按 Plan 执行 */
    public static Result optimize(File workDir, Plan plan, int side, Set<String> modules,
                                  File externalFilesDir, Callback cb) {
        Result res = new Result();
        DetectionResult d = detect(workDir);
        Plan.Settings st = plan.settings;
        cb.log(INFO, "当前方案: " + plan.name + " (v" + plan.version + ")");
        cb.log(INFO, "识别: MC " + d.mcVersion + " / " + d.loader + " / " + sideName(side));
        cb.log(INFO, "启用模块: " + String.join("、", moduleNames(modules)));

        // 0. 按方案自动处理冲突
        if (st.autoFixConflicts) {
            res.changedFiles.addAll(fixConflicts(workDir, plan, cb));
            res.disabledConflicts = res.changedFiles.size();
            d = detect(workDir);
        }

        // 1. 自动备份
        if (st.backup) {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(new Date());
            File backup = new File(externalFilesDir, "backups/backup_" + stamp + ".zip");
            try {
                ZipHelper.zipDir(workDir, backup, new HashSet<>(Arrays.asList(
                        "mods/", "config/", "options.txt", "server.properties")));
                res.backupPath = backup.getAbsolutePath();
                cb.log(OK, "✓ 已创建备份: " + backup.getName());
            } catch (Exception e) {
                cb.log(WARN, "备份未完成: " + e.getMessage());
            }
        }

        // 2. 按 ConfigRule 写入配置
        List<Plan.ConfigRule> configs = applicableConfigs(plan, side, modules);
        int done = 0;
        for (Plan.ConfigRule r : configs) {
            if (r.content == null || r.content.isEmpty()) {
                cb.log(WARN, "跳过空内容配置规则: " + r.path);
                continue;
            }
            File target = new File(workDir, r.path);
            String content = r.content.replace("${profile}", d.mcVersion + "-" + d.loader)
                    .replace("${side}", sideName(side));
            String strategy = st.overwriteConfigs ? r.strategy :
                    ("overwrite".equals(r.strategy) ? "create_only" : r.strategy);
            try {
                boolean ok = applyConfig(target, content, strategy);
                if (ok) {
                    if (target.isFile()) res.changedFiles.add(r.path);
                    cb.log(OK, "✓ 优化文件: " + r.path + " [" + strategy + "]");
                } else {
                    cb.log(INFO, "保留已有配置: " + r.path);
                }
                done++;
            } catch (Exception e) {
                cb.log(ERR, "✗ 配置失败: " + r.path + " (" + e.getMessage() + ")");
            }
        }
        res.configTotal = configs.size();
        res.configDone = done;
        cb.log(OK, "Config 文件配置完成，并成功配置 " + done + "/" + configs.size() + " 个文件。");

        diagnose(workDir, plan, detect(workDir), cb);
        res.success = true;
        res.message = "所有优化操作已完成";
        cb.log(OK, "✓ 所有优化操作已完成");
        return res;
    }

    private static boolean applyConfig(File target, String content, String strategy) throws IOException {
        if (target.exists()) {
            if ("create_only".equals(strategy)) return false;
            if ("append_if_missing".equals(strategy)) {
                String old = new String(java.nio.file.Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8);
                StringBuilder add = new StringBuilder();
                for (String line : content.split("\n")) {
                    String key = line.trim().isEmpty() || line.trim().startsWith("#") ? "" :
                            line.trim().split("[=:]", 2)[0].trim();
                    if (!key.isEmpty() && !old.contains(key)) add.append(line).append('\n');
                }
                if (add.length() == 0) return false;
                try (OutputStream os = new FileOutputStream(target, true)) {
                    os.write(add.toString().getBytes(StandardCharsets.UTF_8));
                }
                return true;
            }
        }
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        try (OutputStream os = new FileOutputStream(target)) {
            os.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return true;
    }

    /** 恢复备份 */
    public static Set<String> restore(File workDir, File backupZip, Callback cb) throws IOException {
        Set<String> changed = new HashSet<>();
        for (String prefix : Arrays.asList("mods", "mods_disabled_by_pack_optimizer", "config", "options.txt", "server.properties")) {
            ZipHelper.deleteRecursive(new File(workDir, prefix));
        }
        try (InputStream is = new java.io.FileInputStream(backupZip)) {
            ZipHelper.unzip(is, workDir);
        }
        collect(new File(workDir, "mods"), "mods/", changed);
        collect(new File(workDir, "config"), "config/", changed);
        if (new File(workDir, "options.txt").exists()) changed.add("options.txt");
        if (new File(workDir, "server.properties").exists()) changed.add("server.properties");
        cb.log(OK, "✓ 已从备份恢复: " + backupZip.getName() + " (" + changed.size() + " 个文件)");
        return changed;
    }

    private static void collect(File dir, String prefix, Set<String> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collect(f, prefix + f.getName() + "/", out);
            else out.add(prefix + f.getName());
        }
    }

    private static List<String> moduleNames(Set<String> keys) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Plan.MODULE_KEYS.length; i++) {
            if (keys.contains(Plan.MODULE_KEYS[i])) out.add(Plan.MODULE_NAMES[i]);
        }
        return out;
    }
}
