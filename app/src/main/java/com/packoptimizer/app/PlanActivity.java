package com.packoptimizer.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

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
import java.util.List;
import java.util.Locale;

/** 完全可自主配置的优化方案编辑器 */
public class PlanActivity extends Activity {

    private static final int REQ_IMPORT = 2001;
    private Plan plan;

    private EditText planNameEdit, jsonEdit, cfApiKeyEdit;
    private TextView planStatsText, planDescText, ruleListText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_plan);
        planNameEdit = findViewById(R.id.planNameEdit);
        jsonEdit = findViewById(R.id.jsonEdit);
        cfApiKeyEdit = findViewById(R.id.cfApiKeyEdit);
        cfApiKeyEdit.setText(CursePackStore.readApiKey(this));
        planStatsText = findViewById(R.id.planStatsText);
        planDescText = findViewById(R.id.planDescText);
        ruleListText = findViewById(R.id.ruleListText);

        plan = Plan.load(this);
        refresh();

        findViewById(R.id.savePlanBtn).setOnClickListener(v -> saveAndApply());
        findViewById(R.id.importPlanBtn).setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/zip", "application/x-zip-compressed", "application/octet-stream"});
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_IMPORT);
        });
        findViewById(R.id.exportPlanBtn).setOnClickListener(v -> exportPlan());
        findViewById(R.id.resetPlanBtn).setOnClickListener(v -> {
            plan = Plan.emptyPlan();
            PlanPackage.clear(this);
            CursePackStore.clear(this);
            DisabledMods.clearSaved(this);
            refresh();
            Toast.makeText(this, "已清空当前方案与方案压缩包（尚未保存）", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.addModBtn).setOnClickListener(v -> addModRule());
        findViewById(R.id.addConfigBtn).setOnClickListener(v -> addConfigRule());
        findViewById(R.id.addConflictBtn).setOnClickListener(v -> addConflictRule());
        findViewById(R.id.deleteRuleBtn).setOnClickListener(v -> deleteRule());
    }

    private void refresh() {
        planNameEdit.setText(plan.name);
        jsonEdit.setText(plan.toJsonString());
        planStatsText.setText("模组规则 " + plan.mods.size() + " 条 · 配置文件 " + plan.configs.size()
                + " 条 · 冲突规则 " + plan.conflicts.size() + " 条"
                + (plan.settings.cursePack ? " · CurseForge 整合包" : ""));
        planDescText.setText(plan.description);
        StringBuilder sb = new StringBuilder("【模组规则】\n");
        for (int i = 0; i < plan.mods.size(); i++) {
            Plan.ModRule r = plan.mods.get(i);
            sb.append(i + 1).append(". ").append(r.name).append(" | ")
                    .append(Plan.moduleLabel(r.module)).append(r.enabled ? "" : " [已禁用]")
                    .append("\n");
        }
        sb.append("\n【配置规则】\n");
        for (int i = 0; i < plan.configs.size(); i++) {
            Plan.ConfigRule r = plan.configs.get(i);
            sb.append(i + 1).append(". ").append(r.path).append(" | ").append(r.strategy)
                    .append(r.enabled ? "" : " [已禁用]").append("\n");
        }
        sb.append("\n【冲突规则】\n");
        for (int i = 0; i < plan.conflicts.size(); i++) {
            Plan.ConflictRule r = plan.conflicts.get(i);
            sb.append(i + 1).append(". ").append(r.name).append(" | ").append(r.action).append("\n");
        }
        ruleListText.setText(sb.toString());
    }

    private void applyJsonToPlan() {
        String name = planNameEdit.getText().toString().trim();
        try {
            plan = Plan.fromJson(jsonEdit.getText().toString());
            if (!name.isEmpty()) plan.name = name;
            refresh();
        } catch (Exception e) {
            Toast.makeText(this, "JSON 格式有误: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void saveAndApply() {
        applyJsonToPlan();
        plan.name = planNameEdit.getText().toString().trim();
        if (plan.name.isEmpty()) plan.name = "自定义方案";
        CursePackStore.saveApiKey(this, cfApiKeyEdit.getText().toString().trim());
        if (plan.mods.isEmpty() && plan.configs.isEmpty() && plan.conflicts.isEmpty()
                && !plan.settings.cursePack) {
            PlanPackage.clear(this);
            DisabledMods.clearSaved(this);
        }
        Plan.save(this, plan);
        setResult(RESULT_OK);
        Toast.makeText(this, "已保存并应用: " + plan.name, Toast.LENGTH_SHORT).show();
        finish();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_IMPORT && res == RESULT_OK && data != null && data.getData() != null) {
            importPlanFromUri(data.getData());
        }
    }

    /** 导入带授权密钥的优化方案 zip：校验 key.txt / Version.txt 后提取同级 CurseForge 整合包 zip 到私有目录 */
    private void importPlanFromUri(Uri uri) {
        final File tmp = new File(getCacheDir(), "plan_import_tmp.zip");
        final File cfTmp = new File(getCacheDir(), "cf_pack_tmp.zip");
        final String appVersion = currentAppVersion();
        Toast.makeText(this, "正在校验并导入方案...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String err = null;
            boolean needUpdate = false;
            Plan imported = null;
            String innerZip = null;
            boolean hasDisabledJson = false;
            int disabledJsonCount = 0;
            try {
                copyUriToFile(uri, tmp);
                PlanImporter.PackageResult result = PlanImporter.importPackage(tmp, appVersion, cfTmp);
                imported = result.plan;
                innerZip = result.innerZipName;
                byte[] outerDisabled = DisabledMods.readFromZip(tmp);
                if (innerZip != null) {
                    // 新流程：把同级 zip 复制到应用私有目录，并在开始优化时走 CurseForge 安装流程
                    CursePackStore.clear(this);
                    CursePackStore.saveZipFromFile(this, cfTmp);
                    PlanPackage.clear(this);
                    DisabledMods.clearSaved(this);
                    if (outerDisabled != null) {
                        DisabledMods.saveSaved(this, outerDisabled);
                        disabledJsonCount = DisabledMods.parseNames(outerDisabled).size();
                        hasDisabledJson = true;
                    }
                } else {
                    // 兼容旧清单型方案：保留外层方案 zip，清理 CurseForge 缓存
                    PlanPackage.clear(this);
                    PlanPackage.saveFromFile(this, tmp);
                    CursePackStore.clear(this);
                    DisabledMods.clearSaved(this);
                }
            } catch (PlanImporter.VersionTooLowException e) {
                needUpdate = true;
            } catch (Exception e) {
                err = e.getMessage() == null || e.getMessage().isEmpty()
                        ? PlanImporter.ERR_INVALID_ZIP : e.getMessage();
            } finally {
                if (tmp.exists()) tmp.delete();
                if (cfTmp.exists()) cfTmp.delete();
            }
            final Plan result = imported;
            final String error = err;
            final boolean update = needUpdate;
            final String inner = innerZip;
            final boolean djPresent = hasDisabledJson;
            final int djCount = disabledJsonCount;
            runOnUiThread(() -> {
                if (update) {
                    MiuixDialog.show(this, "提示", "请更新APP至最新版本", "下载链接",
                            () -> openUrl(getString(R.string.app_update_netdisk_url)));
                    return;
                }
                if (error != null) {
                    MiuixDialog.show(this, "导入失败", error, "确定", null);
                    return;
                }
                plan = result;
                refresh();
                CursePackStore.saveApiKey(this, cfApiKeyEdit.getText().toString().trim());
                Plan.save(this, plan);
                setResult(RESULT_OK);
                String msg = "已导入方案: " + plan.name + "（模组 " + plan.mods.size()
                        + " 项 / 配置 " + plan.configs.size() + " 项）";
                if (inner != null) {
                    msg += "\nCurseForge 整合包 " + inner + " 已复制到应用私有目录";
                    if (CursePackStore.readApiKey(this).isEmpty()) {
                        msg += "\n未填写 CurseForge API Key，开始优化时将自动使用 MCIM 免 Key 镜像";
                    }
                } else if (djPresent) {
                    msg += "\n检测到 disabled.json：包含 " + djCount + " 个待禁用模组，开始优化时自动执行";
                } else if (PlanPackage.exists(this)) {
                    byte[] dj = DisabledMods.readFromZip(PlanPackage.file(this));
                    if (dj != null) {
                        int cnt = DisabledMods.parseNames(dj).size();
                        msg += "\n检测到 disabled.json：包含 " + cnt + " 个待禁用模组，开始优化时自动执行";
                    }
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            });
        }, "plan-import").start();
    }

    private String currentAppVersion() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.trim().isEmpty()) {
                return pi.versionName.trim();
            }
        } catch (Exception ignored) {
        }
        return PlanImporter.CURRENT_APP_VERSION;
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyUriToFile(Uri uri, File out) throws IOException {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IOException("无法读取所选文件");
            try (OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[8192];
                int n;
                long total = 0;
                while ((n = is.read(buf)) > 0) {
                    total += n;
                    if (total > 4L * 1024 * 1024 * 1024L) throw new IOException("方案压缩包过大");
                    os.write(buf, 0, n);
                }
            }
        }
    }

    private void exportPlan() {
        applyJsonToPlan();
        File dir = new File(getExternalFilesDir(null), "exports");
        dir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(new Date());
        File out = new File(dir, "优化方案_" + stamp + ".json");
        try (OutputStream os = new FileOutputStream(out)) {
            os.write(plan.toJsonString().getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "已导出: " + out.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "导出失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private interface FormDone {
        void onDone(String[] values);
    }

    private void showForm(String title, String[] labels, String[] defaults, FormDone done) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 12, 24, 4);
        List<EditText> edits = new ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextColor(getColor(R.color.text_sub));
            tv.setTextSize(12);
            box.addView(tv);
            EditText et = new EditText(this);
            et.setText(defaults[i]);
            et.setTextSize(14);
            box.addView(et);
            edits.add(et);
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("添加", (d, w) -> {
                    String[] vals = new String[edits.size()];
                    for (int i = 0; i < edits.size(); i++) vals[i] = edits.get(i).getText().toString().trim();
                    done.onDone(vals);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        if (s.isEmpty()) return out;
        for (String p : s.split("[,，\\s]+")) if (!p.isEmpty()) out.add(p);
        return out;
    }

    private void addModRule() {
        showForm("添加优化模组规则",
                new String[]{"模组名称", "模块(boot/fps/tick/gen/net/res/inv/feature)",
                        "检测关键词(逗号分隔)", "支持版本(逗号分隔,空=不限)", "加载器(逗号分隔,空=不限)", "备注"},
                new String[]{"", "fps", "", "1.20.1,1.21.1", "forge,neoforge,fabric", ""},
                v -> {
                    if (v[0].isEmpty()) { Toast.makeText(this, "请填写模组名称", Toast.LENGTH_SHORT).show(); return; }
                    Plan.ModRule r = new Plan.ModRule();
                    r.name = v[0];
                    r.module = v[1].isEmpty() ? Plan.MOD_BOOT : v[1];
                    r.detectKeywords = split(v[2].isEmpty() ? v[0].toLowerCase(Locale.ROOT) : v[2]);
                    r.relatedIds = new ArrayList<>(r.detectKeywords);
                    r.versions = split(v[3]);
                    r.loaders = split(v[4]);
                    r.note = v[5];
                    plan.mods.add(r);
                    planNameEdit.setText(plan.name);
                    refresh();
                });
    }

    private void addConfigRule() {
        showForm("添加配置文件规则",
                new String[]{"目标路径(如 config/xxx.toml)", "文件内容", "策略(create_only/overwrite/append_if_missing)",
                        "模块(可选)", "备注"},
                new String[]{"", "", "create_only", "", ""},
                v -> {
                    if (v[0].isEmpty()) { Toast.makeText(this, "请填写目标路径", Toast.LENGTH_SHORT).show(); return; }
                    Plan.ConfigRule r = new Plan.ConfigRule();
                    r.path = v[0];
                    r.content = v[1];
                    r.strategy = v[2].isEmpty() ? "create_only" : v[2];
                    r.module = v[3];
                    r.note = v[4];
                    plan.configs.add(r);
                    refresh();
                });
    }

    private void addConflictRule() {
        showForm("添加冲突规则",
                new String[]{"规则名称", "A 组关键词(逗号分隔)", "B 组关键词(逗号分隔)",
                        "处理策略(warn/disable_a/disable_b)", "备注"},
                new String[]{"", "", "", "warn", ""},
                v -> {
                    if (v[0].isEmpty()) { Toast.makeText(this, "请填写规则名称", Toast.LENGTH_SHORT).show(); return; }
                    Plan.ConflictRule r = new Plan.ConflictRule();
                    r.name = v[0];
                    r.keywordsA = split(v[1]);
                    r.keywordsB = split(v[2]);
                    r.action = v[3].isEmpty() ? "warn" : v[3];
                    r.note = v[4];
                    plan.conflicts.add(r);
                    refresh();
                });
    }

    private void deleteRule() {
        List<String> items = new ArrayList<>();
        List<Integer> kinds = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < plan.mods.size(); i++) {
            items.add("[模组] " + plan.mods.get(i).name); kinds.add(0); indexes.add(i);
        }
        for (int i = 0; i < plan.configs.size(); i++) {
            items.add("[配置] " + plan.configs.get(i).path); kinds.add(1); indexes.add(i);
        }
        for (int i = 0; i < plan.conflicts.size(); i++) {
            items.add("[冲突] " + plan.conflicts.get(i).name); kinds.add(2); indexes.add(i);
        }
        if (items.isEmpty()) {
            Toast.makeText(this, "当前方案没有可删除的规则", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("选择要删除的规则")
                .setItems(arr, (d, which) -> {
                    int k = kinds.get(which);
                    int idx = indexes.get(which);
                    if (k == 0) plan.mods.remove(idx);
                    else if (k == 1) plan.configs.remove(idx);
                    else plan.conflicts.remove(idx);
                    refresh();
                }).setNegativeButton("取消", null).show();
    }
}
