package com.packoptimizer.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 完全可自主配置的优化方案模型。
 * 所有优化模组规则、配置文件规则、冲突规则与运行参数都由方案 JSON 驱动，
 * 可在应用内直接编辑、导入、导出，引擎不包含任何硬编码的优化清单。
 */
public class Plan {

    public static final String MOD_BOOT = "boot";
    public static final String MOD_FPS = "fps";
    public static final String MOD_TICK = "tick";
    public static final String MOD_GEN = "gen";
    public static final String MOD_NET = "net";
    public static final String MOD_RES = "res";
    public static final String MOD_INV = "inv";
    public static final String MOD_FEATURE = "feature";
    public static final String MOD_GENERAL = "general";

    public static final String[] MODULE_KEYS = {
            MOD_BOOT, MOD_FPS, MOD_TICK, MOD_GEN, MOD_NET, MOD_RES, MOD_INV, MOD_FEATURE, MOD_GENERAL
    };
    public static final String[] MODULE_NAMES = {
            "启动优化", "帧数优化", "游戏刻优化", "生成优化",
            "网络优化", "资源优化", "物品管理器优化", "特性优化", "通用优化"
    };

    public String name = "自定义方案";
    public String description = "";
    public String version = "2.0.0";
    public Settings settings = new Settings();
    public List<ModRule> mods = new ArrayList<>();
    public List<ConfigRule> configs = new ArrayList<>();
    public List<ConflictRule> conflicts = new ArrayList<>();

    public static class Settings {
        public int concurrency = 2;
        public boolean backup = true;
        public boolean overwriteConfigs = true;
        public boolean autoFixConflicts = false;
        /** 清单型方案：不做联网下载，直接把方案 zip 内文件解压覆盖到目标目录 */
        public boolean unpackOnly = false;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("concurrency", concurrency);
                o.put("backup", backup);
                o.put("overwriteConfigs", overwriteConfigs);
                o.put("autoFixConflicts", autoFixConflicts);
                o.put("unpackOnly", unpackOnly);
            } catch (Exception ignored) {}
            return o;
        }

        public static Settings fromJson(JSONObject o) {
            Settings s = new Settings();
            if (o == null) return s;
            s.concurrency = o.optInt("concurrency", s.concurrency);
            s.backup = o.optBoolean("backup", s.backup);
            s.overwriteConfigs = o.optBoolean("overwriteConfigs", s.overwriteConfigs);
            s.autoFixConflicts = o.optBoolean("autoFixConflicts", s.autoFixConflicts);
            s.unpackOnly = o.optBoolean("unpackOnly", s.unpackOnly);
            return s;
        }
    }

    public static class ModRule {
        public String name = "";
        public String module = MOD_BOOT;
        public String side = "both";
        public List<String> versions = new ArrayList<>();
        public List<String> loaders = new ArrayList<>();
        public List<String> detectKeywords = new ArrayList<>();
        public List<String> relatedIds = new ArrayList<>();
        public boolean enabled = true;
        public String note = "";

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("name", name);
                o.put("module", module);
                o.put("side", side);
                o.put("versions", new JSONArray(versions));
                o.put("loaders", new JSONArray(loaders));
                o.put("detectKeywords", new JSONArray(detectKeywords));
                o.put("relatedIds", new JSONArray(relatedIds));
                o.put("enabled", enabled);
                o.put("note", note);
            } catch (Exception ignored) {}
            return o;
        }

        public static ModRule fromJson(JSONObject o) {
            ModRule r = new ModRule();
            r.name = o.optString("name", "");
            r.module = o.optString("module", MOD_BOOT);
            r.side = o.optString("side", "both");
            r.versions = strList(o.optJSONArray("versions"));
            r.loaders = strList(o.optJSONArray("loaders"));
            r.detectKeywords = strList(o.optJSONArray("detectKeywords"));
            if (r.detectKeywords.isEmpty() && !r.name.isEmpty())
                r.detectKeywords.add(r.name.toLowerCase(Locale.ROOT).replace(' ', '_'));
            r.relatedIds = strList(o.optJSONArray("relatedIds"));
            if (r.relatedIds.isEmpty()) r.relatedIds = new ArrayList<>(r.detectKeywords);
            r.enabled = o.optBoolean("enabled", true);
            r.note = o.optString("note", "");
            return r;
        }

    }

    public static class ConfigRule {
        public String path = "";
        public String content = "";
        public String strategy = "create_only"; // create_only | overwrite | append_if_missing
        public String side = "both";
        public String module = "";
        public boolean enabled = true;
        public String note = "";

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("path", path);
                o.put("content", content);
                o.put("strategy", strategy);
                o.put("side", side);
                o.put("module", module);
                o.put("enabled", enabled);
                o.put("note", note);
            } catch (Exception ignored) {}
            return o;
        }

        public static ConfigRule fromJson(JSONObject o) {
            ConfigRule r = new ConfigRule();
            r.path = o.optString("path", "");
            r.content = o.optString("content", "");
            r.strategy = o.optString("strategy", "create_only");
            r.side = o.optString("side", "both");
            r.module = o.optString("module", "");
            r.enabled = o.optBoolean("enabled", true);
            r.note = o.optString("note", "");
            return r;
        }
    }

    public static class ConflictRule {
        public String name = "";
        public List<String> keywordsA = new ArrayList<>();
        public List<String> keywordsB = new ArrayList<>();
        public String action = "warn"; // warn | disable_a | disable_b
        public String note = "";

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("name", name);
                o.put("keywordsA", new JSONArray(keywordsA));
                o.put("keywordsB", new JSONArray(keywordsB));
                o.put("action", action);
                o.put("note", note);
            } catch (Exception ignored) {}
            return o;
        }

        public static ConflictRule fromJson(JSONObject o) {
            ConflictRule r = new ConflictRule();
            r.name = o.optString("name", "");
            r.keywordsA = strList(o.optJSONArray("keywordsA"));
            r.keywordsB = strList(o.optJSONArray("keywordsB"));
            r.action = o.optString("action", "warn");
            r.note = o.optString("note", "");
            return r;
        }
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", name);
            o.put("description", description);
            o.put("version", version);
            o.put("settings", settings.toJson());
            JSONArray ma = new JSONArray();
            for (ModRule r : mods) ma.put(r.toJson());
            o.put("mods", ma);
            JSONArray ca = new JSONArray();
            for (ConfigRule r : configs) ca.put(r.toJson());
            o.put("configs", ca);
            JSONArray xa = new JSONArray();
            for (ConflictRule r : conflicts) xa.put(r.toJson());
            o.put("conflicts", xa);
        } catch (Exception ignored) {}
        return o;
    }

    public String toJsonString() {
        try {
            return toJson().toString(2);
        } catch (Exception e) {
            return toJson().toString();
        }
    }

    public static Plan fromJson(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        Plan p = new Plan();
        p.name = o.optString("name", "自定义方案");
        p.description = o.optString("description", "");
        p.version = o.optString("version", "2.0.0");
        p.settings = Settings.fromJson(o.optJSONObject("settings"));
        JSONArray ma = o.optJSONArray("mods");
        if (ma != null) for (int i = 0; i < ma.length(); i++) p.mods.add(ModRule.fromJson(ma.getJSONObject(i)));
        JSONArray ca = o.optJSONArray("configs");
        if (ca != null) for (int i = 0; i < ca.length(); i++) p.configs.add(ConfigRule.fromJson(ca.getJSONObject(i)));
        JSONArray xa = o.optJSONArray("conflicts");
        if (xa != null) for (int i = 0; i < xa.length(); i++) p.conflicts.add(ConflictRule.fromJson(xa.getJSONObject(i)));
        return p;
    }

    private static List<String> strList(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) out.add(String.valueOf(a.opt(i)));
        return out;
    }

    /** 空方案：应用不再内置任何优化方案，统一由导入 zip 得到 */
    public static Plan emptyPlan() {
        Plan p = new Plan();
        p.name = "未导入优化方案";
        p.description = "请点击「下载优化方案」获取方案压缩包，再在「优化方案配置」中导入";
        p.version = "3.0.0";
        return p;
    }

    /** 读取已保存方案；升级后首次启动会清空旧版内置方案 */
    public static Plan load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("pack_optimizer_plan", Context.MODE_PRIVATE);
        if (!sp.getBoolean("cleared_builtin_plans_v3", false)) {
            sp.edit().remove("json").putBoolean("cleared_builtin_plans_v3", true).apply();
        }
        String saved = sp.getString("json", "");
        Plan p = null;
        if (!saved.isEmpty()) {
            try {
                p = fromJson(saved);
            } catch (Exception ignored) {
            }
        }
        if (p == null) p = emptyPlan();
        if (!sp.getBoolean("overwrite_default_true_v1", false)) {
            // 升级后默认允许覆盖已有配置文件
            p.settings.overwriteConfigs = true;
            sp.edit().putBoolean("overwrite_default_true_v1", true).apply();
            save(ctx, p);
        }
        return p;
    }

    public static void save(Context ctx, Plan plan) {
        ctx.getSharedPreferences("pack_optimizer_plan", Context.MODE_PRIVATE)
                .edit().putString("json", plan.toJsonString()).apply();
    }

    public static Plan defaultPlan(Context ctx) {
        return emptyPlan();
    }

    public static boolean matchesAny(String fileName, List<String> keywords) {
        String n = fileName.toLowerCase(Locale.ROOT);
        for (String k : keywords) {
            if (!k.isEmpty() && n.contains(k.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    public static String sideLabel(String side) {
        if ("client".equals(side)) return "客户端";
        if ("server".equals(side)) return "服务端";
        return "双端";
    }

    public static String moduleLabel(String module) {
        for (int i = 0; i < MODULE_KEYS.length; i++) {
            if (MODULE_KEYS[i].equals(module)) return MODULE_NAMES[i];
        }
        return module;
    }
}
