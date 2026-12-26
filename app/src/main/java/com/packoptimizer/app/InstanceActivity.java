package com.packoptimizer.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import rikka.shizuku.Shizuku;

import static com.packoptimizer.app.OptimizerEngine.ERR;
import static com.packoptimizer.app.OptimizerEngine.INFO;
import static com.packoptimizer.app.OptimizerEngine.OK;
import static com.packoptimizer.app.OptimizerEngine.WARN;

/** 自动扫描 FCL / ZL 启动器目录中的整合包实例并批量优化 */
public class InstanceActivity extends Activity implements OptimizerEngine.Callback {

    private static final int REQ_SHIZUKU = 2001;
    private static final String PREFS_NAME = "pack_optimizer_prefs";
    private static final String KEY_CUSTOM_DIRS = "custom_launcher_dirs";
    private static final String MC_DIR = ".minecraft";
    private static final String SAMPLE_MC_PATH = "/storage/emulated/0/FCL/.minecraft/";

    private volatile boolean resumeProbeRunning = false;

    @Override
    protected void onResume() {
        super.onResume();
        if (PrivilegedIO.isReady() || resumeProbeRunning) return;
        resumeProbeRunning = true;
        new Thread(() -> {
            boolean ok = PrivilegedIO.enableRoot() || PrivilegedIO.enableShizuku();
            resumeProbeRunning = false;
            if (ok) {
                uiHandler.post(() -> {
                    log(OK, "✓ 检测到 " + PrivilegedIO.modeLabel());
                    onPrivilegeReady();
                });
            }
        }, "resume-privilege").start();
    }

    private static class DirEntry {
        final String path;
        final String label;
        final CheckBox box;
        boolean available;
        boolean writable;
        DirEntry(String path, String label, CheckBox box) {
            this.path = path;
            this.label = label;
            this.box = box;
        }
    }

    private static class InstanceItem {
        String name;
        String mcVersion = "未识别";
        String loader = "未识别";
        String side = "未知";
        int modCount;
        int disabledModCount;
        String source;
        /** 实际运行/优化目录（FCL 未隔离版本指向 .minecraft 根目录） */
        String path;
        /** 版本目录（versions/<id>，普通实例与 path 相同） */
        String versionPath;
        String jarId = "";
        boolean fclVersion;
        boolean valid = true;
        boolean selected = true;
        List<String> modNames = new ArrayList<>();
        List<String> disabledModNames = new ArrayList<>();
        CheckBox box;
    }

    private final List<DirEntry> dirs = new ArrayList<>();
    private final List<InstanceItem> items = new ArrayList<>();
    private final SpannableStringBuilder logBuilder = new SpannableStringBuilder();
    private final android.os.Handler uiHandler = new android.os.Handler(Looper.getMainLooper());

    private TextView permStatusText, resultCountText, logText;
    private Button rootBtn, shizukuBtn, scanBtn, optimizeBtn, selectAllBtn, addDirBtn;
    private EditText customPathInput;
    private LinearLayout dirListContainer;
    private TableLayout resultTable;
    private static final Set<String> META_JSON = new HashSet<>(Arrays.asList(
            "manifest.json", "modrinth.index.json", "mmc-pack.json", "instance.json",
            "version.json", "options.json", "launcher_profiles.json"));

    private boolean busy = false;
    private boolean aiShare = false;
    private File externalFilesDir;
    private final List<String> customPaths = new ArrayList<>();

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (code, result) -> {
        if (code == REQ_SHIZUKU) {
            uiHandler.post(() -> {
                if (result == PackageManager.PERMISSION_GRANTED && PrivilegedIO.enableShizuku()) {
                    log(OK, "✓ Shizuku 授权成功");
                    onPrivilegeReady();
                } else {
                    log(ERR, "✗ Shizuku 授权被拒绝或未安装 Shizuku App");
                    updatePermissionUi();
                }
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_instance);
        aiShare = getIntent().getBooleanExtra("ai_share", false);
        if (aiShare) {
            TextView title = findViewById(R.id.instanceTitle);
            TextView subtitle = findViewById(R.id.instanceSubtitle);
            if (title != null) title.setText("AI分享日志 · 选择实例");
            if (subtitle != null) subtitle.setText("扫描并勾选要分享给豆包 AI 的整合包实例");
        }
        externalFilesDir = getExternalFilesDir(null);
        if (externalFilesDir == null) externalFilesDir = getFilesDir();

        permStatusText = findViewById(R.id.permStatusText);
        resultCountText = findViewById(R.id.resultCountText);
        logText = findViewById(R.id.instanceLogText);
        resultTable = findViewById(R.id.resultTable);
        rootBtn = findViewById(R.id.rootBtn);
        shizukuBtn = findViewById(R.id.shizukuBtn);
        scanBtn = findViewById(R.id.scanInstancesBtn);
        optimizeBtn = findViewById(R.id.optimizeSelectedBtn);
        if (aiShare) optimizeBtn.setText("AI分享 (0)");
        selectAllBtn = findViewById(R.id.selectAllBtn);
        customPathInput = findViewById(R.id.customPathInput);
        addDirBtn = findViewById(R.id.addDirBtn);
        dirListContainer = findViewById(R.id.dirListContainer);

        dirs.add(new DirEntry(PrivilegedIO.FCL_SHARED, PrivilegedIO.LAUNCHER_LABELS[0], findViewById(R.id.dirFclShared)));
        dirs.add(new DirEntry(PrivilegedIO.FCL_PRIVATE, PrivilegedIO.LAUNCHER_LABELS[1], findViewById(R.id.dirFclPrivate)));
        dirs.add(new DirEntry(PrivilegedIO.ZL_PRIVATE, PrivilegedIO.LAUNCHER_LABELS[2], findViewById(R.id.dirZlPrivate)));

        try {
            Shizuku.addRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }

        rootBtn.setOnClickListener(v -> runTask("检测 Root 权限", () -> {
            if (PrivilegedIO.enableRoot()) {
                log(OK, "✓ 已获取 Root 权限，跳过 Shizuku 授权");
                log(INFO, "请点击「扫描整合包实例」按钮开始扫描");
                uiHandler.post(() -> {
                    updatePermissionUi();
                    refreshDirStatus();
                });
            } else {
                log(WARN, "未检测到可用 Root 权限，请获取 Shizuku 授权");
                uiHandler.post(this::updatePermissionUi);
            }
        }));

        shizukuBtn.setOnClickListener(v -> {
            if (PrivilegedIO.mode == PrivilegedIO.MODE_ROOT) {
                Toast.makeText(this, "已使用 Root 权限，无需 Shizuku", Toast.LENGTH_SHORT).show();
                return;
            }
            if (PrivilegedIO.enableShizuku()) {
                log(OK, "✓ Shizuku 已授权");
                onPrivilegeReady();
                return;
            }
            if (!PrivilegedIO.shizukuBinderReady()) {
                log(WARN, "尚未连接到 Shizuku 服务：请先安装并启动 Shizuku，再返回本页重试");
                Toast.makeText(this, "请先安装并启动 Shizuku 服务", Toast.LENGTH_LONG).show();
                return;
            }
            try {
                Shizuku.requestPermission(REQ_SHIZUKU);
                log(INFO, "已向 Shizuku 发起授权请求，请在 Shizuku 中允许...");
            } catch (Throwable t) {
                log(ERR, "无法请求 Shizuku 权限：Shizuku 服务未运行，请先启动 Shizuku");
            }
        });

        for (DirEntry de : dirs) {
            de.box.setOnCheckedChangeListener((v, checked) -> updateDirLabel(de));
        }
        addDirBtn.setOnClickListener(v -> addCustomDirFromInput());
        customPathInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                addCustomDirFromInput();
                return true;
            }
            return false;
        });
        loadCustomDirs();
        scanBtn.setOnClickListener(v -> runTask("扫描启动器目录", this::doScan));
        optimizeBtn.setOnClickListener(v -> chooseInstances());
        selectAllBtn.setOnClickListener(v -> {
            boolean all = true;
            for (InstanceItem it : items) {
                if (it.valid && !it.selected) { all = false; break; }
            }
            for (InstanceItem it : items) {
                if (!it.valid) continue;
                it.selected = !all;
                if (it.box != null) it.box.setChecked(it.selected);
            }
            selectAllBtn.setText(all ? "全选" : "全不选");
            updateOptimizeButton();
        });

        log(INFO, "整合包优化助手 · 启动器实例扫描（点击「扫描整合包实例」开始）");
        initPrivilege();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private void initPrivilege() {
        new Thread(() -> {
            if (PrivilegedIO.enableRoot()) {
                log(OK, "✓ 检测到 Root 权限，已跳过 Shizuku");
                onPrivilegeReady();
            } else if (PrivilegedIO.enableShizuku()) {
                log(OK, "✓ 检测到 Shizuku 授权");
                onPrivilegeReady();
            } else {
                log(WARN, "未检测到 Root，强制要求先获取 Shizuku 权限");
                uiHandler.post(this::updatePermissionUi);
                refreshDirStatus();
            }
        }, "init-privilege").start();
    }

    private void updatePermissionUi() {
        int mode = PrivilegedIO.mode;
        if (mode == PrivilegedIO.MODE_ROOT) {
            permStatusText.setText("权限状态：" + PrivilegedIO.modeLabel());
            rootBtn.setText("Root 已授权");
            shizukuBtn.setEnabled(false);
        } else if (mode == PrivilegedIO.MODE_SHIZUKU) {
            permStatusText.setText("权限状态：" + PrivilegedIO.modeLabel());
            rootBtn.setText("获取 Root 权限");
            shizukuBtn.setEnabled(true);
            shizukuBtn.setText("Shizuku 已授权");
        } else {
            permStatusText.setText("权限状态：未授权（无 Root 时必须获取 Shizuku）");
            rootBtn.setText("获取 Root 权限");
            shizukuBtn.setEnabled(true);
            shizukuBtn.setText("获取 Shizuku 权限");
        }
        scanBtn.setEnabled(PrivilegedIO.isReady() && !busy);
        optimizeBtn.setEnabled(PrivilegedIO.isReady() && !busy && countSelected() > 0);
        if (selectAllBtn != null) selectAllBtn.setEnabled(!busy);
    }

    private void onPrivilegeReady() {
        uiHandler.post(this::updatePermissionUi);
        refreshDirStatus();
        log(INFO, "✓ 权限就绪，请点击「扫描整合包实例」按钮开始扫描");
    }

    /** 点击「添加」：校验输入路径下是否存在 .minecraft 文件夹 */
    private void addCustomDirFromInput() {
        if (!PrivilegedIO.isReady()) {
            Toast.makeText(this, "请先获取 Root 或 Shizuku 权限后再添加自定义路径", Toast.LENGTH_SHORT).show();
            return;
        }
        String raw = customPathInput.getText() == null ? "" : customPathInput.getText().toString().trim();
        if (raw.isEmpty()) {
            showInvalidPathDialog();
            return;
        }
        if (!addDirBtn.isEnabled()) return;
        addDirBtn.setEnabled(false);
        new Thread(() -> {
            final String resolved = resolveMcDir(raw);
            uiHandler.post(() -> {
                addDirBtn.setEnabled(true);
                if (resolved == null) {
                    showInvalidPathDialog();
                    return;
                }
                registerCustomDir(resolved, true);
                customPathInput.setText("");
            });
        }, "add-custom-dir").start();
    }

    /** 自动定位用户输入路径中的 .minecraft 文件夹；未找到返回 null */
    private static String resolveMcDir(String raw) {
        String p = raw.trim();
        if (p.length() >= 2) {
            char first = p.charAt(0), last = p.charAt(p.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                p = p.substring(1, p.length() - 1).trim();
            }
        }
        p = p.replace('\\', '/');
        while (p.contains("//")) p = p.replace("//", "/");
        if (!p.startsWith("/")) return null;
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        String marker = "/" + MC_DIR;
        String lower = p.toLowerCase(Locale.ROOT);
        int idx = -1;
        int from = 0;
        while (true) {
            int i = lower.indexOf(marker, from);
            if (i < 0) break;
            int after = i + marker.length();
            if (after == lower.length() || lower.charAt(after) == '/') {
                idx = i;
                break;
            }
            from = i + 1;
        }
        String cand;
        if (idx >= 0) {
            cand = p.substring(0, idx) + marker;
        } else {
            if (p.length() <= 1 || p.length() > 200) return null;
            cand = p + marker;
        }
        if (cand.length() > 220) return null;
        return PrivilegedIO.isDir(cand) ? cand : null;
    }

    private void registerCustomDir(String path, boolean toast) {
        for (DirEntry de : dirs) {
            if (de.path.equals(path)) {
                de.box.setChecked(true);
                if (toast) Toast.makeText(this, "该目录已添加", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        CheckBox box = createCustomBox();
        DirEntry de = new DirEntry(path, customLabel(path), box);
        dirs.add(de);
        customPaths.add(path);
        dirListContainer.addView(box);
        box.setOnCheckedChangeListener((v, checked) -> updateDirLabel(de));
        box.setChecked(true);
        updateDirLabel(de);
        saveCustomDirs();
        refreshDirStatus();
        log(OK, "✓ 已添加自定义启动器目录: " + path);
        if (toast) Toast.makeText(this, "已添加自定义目录", Toast.LENGTH_SHORT).show();
    }

    private CheckBox createCustomBox() {
        CheckBox box = (CheckBox) getLayoutInflater().inflate(R.layout.item_dir_check, dirListContainer, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4 * getResources().getDisplayMetrics().density);
        box.setLayoutParams(lp);
        return box;
    }

    private void loadCustomDirs() {
        SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String saved = sp.getString(KEY_CUSTOM_DIRS, "");
        if (saved == null || saved.isEmpty()) return;
        for (String line : saved.split("\n")) {
            String path = line.trim();
            if (path.isEmpty() || !path.startsWith("/")) continue;
            boolean dup = false;
            for (DirEntry de : dirs) if (de.path.equals(path)) { dup = true; break; }
            if (dup) continue;
            CheckBox box = createCustomBox();
            DirEntry de = new DirEntry(path, customLabel(path), box);
            dirs.add(de);
            customPaths.add(path);
            dirListContainer.addView(box);
            box.setOnCheckedChangeListener((v, checked) -> updateDirLabel(de));
            box.setChecked(true);
            updateDirLabel(de);
        }
    }

    private void saveCustomDirs() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_CUSTOM_DIRS, String.join("\n", customPaths)).apply();
    }

    private static String customLabel(String mcDir) {
        File dir = new File(mcDir);
        File parent = dir.getParentFile();
        String name = parent == null ? "" : parent.getName();
        if (name.isEmpty() && parent != null) name = parent.getPath();
        if (name == null || name.isEmpty() || "/".equals(name)) name = "自定义";
        return "自定义 · " + name;
    }

    private void showInvalidPathDialog() {
        String raw = customPathInput.getText() == null ? "" : customPathInput.getText().toString().trim();
        StringBuilder msg = new StringBuilder();
        msg.append("未在该路径下识别到 .minecraft 文件夹，路径无效。\n\n");
        msg.append("请输入有效的启动器目录，例如：\n").append(SAMPLE_MC_PATH);
        if (!raw.isEmpty()) msg.append("\n\n当前输入：").append(raw);
        new AlertDialog.Builder(this)
                .setTitle("无效路径")
                .setMessage(msg.toString())
                .setPositiveButton("知道了", null)
                .show();
    }

    private void refreshDirStatus() {
        uiHandler.post(() -> {
            final List<DirEntry> snapshot = new ArrayList<>(dirs);
            if (snapshot.isEmpty()) return;
            new Thread(() -> {
                java.util.Map<String, Integer> st = null;
                try {
                    List<String> paths = new ArrayList<>();
                    for (DirEntry de : snapshot) paths.add(de.path);
                    st = PrivilegedIO.dirStatus(paths);
                } catch (Throwable ignored) {
                }
                for (DirEntry de : snapshot) {
                    Integer v = st == null ? null : st.get(de.path);
                    if (v != null) {
                        de.available = (v & 1) != 0;
                        de.writable = (v & 2) != 0;
                    } else {
                        de.available = false;
                        de.writable = false;
                    }
                    uiHandler.post(() -> updateDirLabel(de));
                }
            }, "dir-status").start();
        });
    }

    private void updateDirLabel(DirEntry de) {
        String state = !PrivilegedIO.isReady() ? "需授权"
                : (de.available ? (de.writable ? "可读写" : "仅可读") : "不存在");
        de.box.setText(de.label + " · " + state + "\n" + de.path);
    }

    private List<DirEntry> selectedDirs() {
        List<DirEntry> out = new ArrayList<>();
        for (DirEntry de : dirs) if (de.box.isChecked()) out.add(de);
        return out;
    }

    private void doScan() {
        if (!PrivilegedIO.isReady()) {
            log(WARN, "请先获取 Root 或 Shizuku 权限");
            return;
        }
        List<DirEntry> targets = selectedDirs();
        if (targets.isEmpty()) {
            log(WARN, "请至少勾选一个启动器目录");
            return;
        }
        uiHandler.post(() -> {
            items.clear();
            resultTable.removeAllViews();
            resultCountText.setText("扫描结果：扫描中...");
            updateOptimizeButton();
        });
        final File scanCache = new File(getCacheDir(), "scan");
        ZipHelper.deleteRecursive(scanCache);
        scanCache.mkdirs();

        final List<InstanceItem> found = new ArrayList<>();
        final List<DirEntry> targetCopy = new ArrayList<>(targets);
        final List<String> roots = new ArrayList<>();
        for (DirEntry de : targetCopy) roots.add(de.path);
        final long t0 = System.currentTimeMillis();
        try {
            PrivilegedIO.batchScan(roots, scanCache, new PrivilegedIO.ScanListener() {
                @Override
                public void onRoot(String root, boolean exists) {
                    String label = labelForPath(root, targetCopy);
                    if (exists) {
                        log(INFO, "▶ 扫描 " + label + ": " + root);
                    } else {
                        log(WARN, "▶ " + label + " 不存在或不可访问: " + root);
                    }
                }

                @Override
                public void onInstance(String remotePath, File mirror, List<String> jarNames,
                                       List<String> jsonNames, PrivilegedIO.InstanceMeta meta) {
                    try {
                        OptimizerEngine.DetectionResult d = OptimizerEngine.detect(mirror);
                        String realName = new File(remotePath).getName();
                        boolean fclVersion = meta != null && "V".equals(meta.type);
                        InstanceItem it = new InstanceItem();
                        it.fclVersion = fclVersion;
                        it.versionPath = remotePath;
                        String runDir = meta != null && meta.runDir != null && !meta.runDir.isEmpty()
                                ? meta.runDir : remotePath;
                        it.path = runDir;
                        it.source = labelForPath(remotePath, targetCopy);
                        if ("启动器目录".equals(it.source)) it.source = labelForPath(runDir, targetCopy);
                        it.mcVersion = d.mcVersion;
                        it.loader = d.loader + (d.loaderVersion == null || d.loaderVersion.isEmpty()
                                ? "" : " " + d.loaderVersion);
                        it.side = d.side;
                        it.modCount = d.modCount;
                        it.disabledModCount = d.disabledModCount;
                        it.modNames = new ArrayList<>(d.modNames);
                        it.disabledModNames = new ArrayList<>(d.disabledModNames);
                        it.jarId = d.jarId;
                        if (meta != null && meta.jarId != null && !meta.jarId.isEmpty()) it.jarId = meta.jarId;

                        String invalidReason = null;
                        if (fclVersion) {
                            // 按 FCL DefaultGameRepository 规则：<id>.json 可解析（或目录唯一 json），
                            // jar 由 json 的 jar 字段 / inheritsFrom 链解析到 versions/<jarId>/<jarId>.jar
                            if (!d.versionJsonOk) {
                                invalidReason = "版本 json 缺失或无法解析";
                            } else if (meta == null || meta.jarId == null || meta.jarId.isEmpty()) {
                                invalidReason = "继承版本缺失或无法解析 JAR 名称";
                            } else if (!meta.jarExists) {
                                invalidReason = "缺少 JAR 文件（versions/" + meta.jarId + "/" + meta.jarId + ".jar）";
                            }
                        } else {
                            // 普通整合包目录：保持 jar 与 json 文件名称一致校验
                            List<String> jars = new ArrayList<>();
                            for (String n : jarNames) {
                                if (n.toLowerCase(Locale.ROOT).endsWith(".jar")) jars.add(n);
                            }
                            List<String> jsons = new ArrayList<>();
                            for (String n : jsonNames) {
                                String low = n.toLowerCase(Locale.ROOT);
                                if (low.endsWith(".json") && !META_JSON.contains(low)) jsons.add(n);
                            }
                            boolean hasJar = !jars.isEmpty();
                            boolean hasJson = !jsons.isEmpty();
                            if (!hasJar || !hasJson) {
                                invalidReason = !hasJar && !hasJson ? "缺少 jar 与 json 文件"
                                        : (!hasJar ? "缺少 jar 文件" : "缺少 json 文件");
                            } else {
                                Set<String> jb = new HashSet<>();
                                for (String n : jars) jb.add(baseName(n));
                                Set<String> nb = new HashSet<>();
                                for (String n : jsons) nb.add(baseName(n));
                                if (!jb.equals(nb)) invalidReason = "jar 与 json 名称不一致";
                            }
                        }
                        it.valid = invalidReason == null;
                        it.selected = it.valid;
                        it.name = realName;
                        if (!it.valid) {
                            log(WARN, "  · " + realName + " | 该实例无效（" + invalidReason + "）");
                        } else {
                            log(INFO, "  · " + realName + " | MC " + it.mcVersion + " | "
                                    + it.loader + " | " + it.side + " | MOD " + it.modCount
                                    + (it.disabledModCount > 0 ? "（禁用 " + it.disabledModCount + "）" : "")
                                    + (fclVersion && !it.jarId.isEmpty() && !it.jarId.equals(realName)
                                    ? " | JAR→" + it.jarId : ""));
                        }
                        found.add(it);
                    } catch (Throwable t) {
                        log(WARN, "  · 跳过无法识别的实例: " + remotePath + "（" + t.getMessage() + "）");
                    }
                }
            });
        } catch (Throwable t) {
            log(ERR, "✗ 扫描失败: " + t.getMessage());
        }
        final long cost = System.currentTimeMillis() - t0;
        uiHandler.post(() -> {
            items.clear();
            items.addAll(found);
            renderTable();
            log(OK, "✓ 扫描完成，共 " + items.size() + " 个整合包实例（耗时 " + cost + " ms），请勾选后点击「选中实例」");
        });
    }

    private static String baseName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String labelForPath(String path, List<DirEntry> candidates) {
        DirEntry best = null;
        for (DirEntry de : candidates) {
            if (path.equals(de.path) || path.startsWith(de.path + "/")) {
                if (best == null || de.path.length() > best.path.length()) best = de;
            }
        }
        return best == null ? "启动器目录" : best.label;
    }

    private void renderTable() {
        resultTable.removeAllViews();
        TableRow head = new TableRow(this);
        head.setBackgroundColor(getColor(R.color.brand_light));
        String[] titles = {"选", "整合包名称", "版本", "加载器", "MOD", "来源", "路径"};
        for (String t : titles) addCell(head, t, true);
        resultTable.addView(head);

        if (items.isEmpty()) {
            TableRow empty = new TableRow(this);
            addCell(empty, "未发现整合包实例（请确认目录与授权）", false);
            resultTable.addView(empty);
        }
        int invalidCount = 0;
        for (InstanceItem it : items) {
            if (!it.valid) invalidCount++;
            TableRow row = new TableRow(this);
            CheckBox cb = new CheckBox(this);
            cb.setButtonDrawable(R.drawable.cb_miuix);
            cb.setPadding(dp(6), dp(8), dp(6), dp(8));
            cb.setChecked(it.selected);
            cb.setEnabled(it.valid);
            cb.setOnCheckedChangeListener((v, checked) -> {
                it.selected = checked;
                updateOptimizeButton();
            });
            row.addView(cb, new TableRow.LayoutParams(TableRow.LayoutParams.WRAP_CONTENT,
                    TableRow.LayoutParams.WRAP_CONTENT));
            addCell(row, it.valid ? it.name : it.name + "  该实例无效", false,
                    it.valid ? getColor(R.color.text_main) : getColor(R.color.err));
            addCell(row, it.mcVersion, false);
            addCell(row, it.loader, false);
            addCell(row, it.modCount + (it.disabledModCount > 0 ? " (+" + it.disabledModCount + "禁)" : ""), false);
            addCell(row, it.source, false);
            addCell(row, it.path, false);
            row.setOnClickListener(v -> {
                if (!it.valid) return;
                cb.setChecked(!cb.isChecked());
            });
            it.box = cb;
            resultTable.addView(row);
        }
        resultCountText.setText("扫描结果：" + items.size() + " 个实例"
                + (invalidCount > 0 ? "（含 " + invalidCount + " 个无效实例）" : ""));
        updateOptimizeButton();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void addCell(TableRow row, String text, boolean header) {
        addCell(row, text, header, header ? getColor(R.color.brand) : getColor(R.color.text_main));
    }

    private void addCell(TableRow row, String text, boolean header, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setSingleLine(true);
        tv.setPadding(10, 12, 14, 12);
        tv.setTextColor(color);
        if (header) tv.setTypeface(null, android.graphics.Typeface.BOLD);
        row.addView(tv, new TableRow.LayoutParams(TableRow.LayoutParams.WRAP_CONTENT,
                TableRow.LayoutParams.WRAP_CONTENT));
    }

    private int countSelected() {
        int n = 0;
        for (InstanceItem it : items) if (it.selected) n++;
        return n;
    }

    private void updateOptimizeButton() {
        int n = countSelected();
        optimizeBtn.setText(aiShare ? "AI分享 (" + n + ")" : "选中实例 (" + n + ")");
        optimizeBtn.setEnabled(n > 0 && PrivilegedIO.isReady() && !busy);
    }

    /** 将勾选的实例返回给功能页，由功能页统一释放优化文件 */
    private void chooseInstances() {
        if (!PrivilegedIO.isReady()) {
            log(WARN, "请先获取 Root 或 Shizuku 权限");
            Toast.makeText(this, "请先获取 Root 或 Shizuku 权限", Toast.LENGTH_SHORT).show();
            return;
        }
        List<InstanceItem> chosen = new ArrayList<>();
        for (InstanceItem it : items) if (it.selected) chosen.add(it);
        if (chosen.isEmpty()) {
            log(WARN, "请先勾选至少一个整合包实例");
            Toast.makeText(this, "请先勾选至少一个整合包实例", Toast.LENGTH_SHORT).show();
            return;
        }
        ArrayList<String> paths = new ArrayList<>();
        ArrayList<String> names = new ArrayList<>();
        ArrayList<String> sides = new ArrayList<>();
        ArrayList<String> versions = new ArrayList<>();
        ArrayList<String> loaders = new ArrayList<>();
        ArrayList<String> modCounts = new ArrayList<>();
        ArrayList<String> versionPaths = new ArrayList<>();
        ArrayList<String> disabledCounts = new ArrayList<>();
        ArrayList<String> modLists = new ArrayList<>();
        ArrayList<String> disabledModLists = new ArrayList<>();
        ArrayList<String> jarIds = new ArrayList<>();
        for (InstanceItem it : chosen) {
            paths.add(it.path);
            names.add(it.name);
            sides.add(it.side);
            versions.add(it.mcVersion);
            loaders.add(it.loader);
            modCounts.add(String.valueOf(it.modCount));
            versionPaths.add(it.versionPath == null ? it.path : it.versionPath);
            disabledCounts.add(String.valueOf(it.disabledModCount));
            modLists.add(String.join("\n", it.modNames));
            disabledModLists.add(String.join("\n", it.disabledModNames));
            jarIds.add(it.jarId == null ? "" : it.jarId);
        }
        Intent data = new Intent();
        data.putStringArrayListExtra("instance_paths", paths);
        data.putStringArrayListExtra("instance_names", names);
        data.putStringArrayListExtra("instance_sides", sides);
        data.putStringArrayListExtra("instance_versions", versions);
        data.putStringArrayListExtra("instance_loaders", loaders);
        data.putStringArrayListExtra("instance_modcounts", modCounts);
        data.putStringArrayListExtra("instance_versionpaths", versionPaths);
        data.putStringArrayListExtra("instance_disabledcounts", disabledCounts);
        data.putStringArrayListExtra("instance_modlists", modLists);
        data.putStringArrayListExtra("instance_disabledmodlists", disabledModLists);
        data.putStringArrayListExtra("instance_jarids", jarIds);
        log(OK, aiShare
                ? "✓ 已选中 " + chosen.size() + " 个实例，正在生成 AI 分享日志..."
                : "✓ 已选中 " + chosen.size() + " 个实例，正在前往功能页释放优化文件...");
        setResult(RESULT_OK, data);
        finish();
    }

    private interface Task {
        void run() throws Exception;
    }

    private void runTask(String title, Task task) {
        if (busy) {
            Toast.makeText(this, "任务执行中，请稍候...", Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        uiHandler.post(this::updatePermissionUi);
        log(INFO, "▶ " + title + "...");
        new Thread(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                log(ERR, "✗ 发生错误: " + t.getMessage());
            } finally {
                busy = false;
                uiHandler.post(() -> {
                    updatePermissionUi();
                    updateOptimizeButton();
                });
            }
        }, "instance-" + title).start();
    }

    @Override
    public void log(int level, String message) {
        final String line = "[" + new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date()) + "] " + message + "\n";
        uiHandler.post(() -> {
            int color;
            switch (level) {
                case OK: color = Color.parseColor("#4ADE80"); break;
                case WARN: color = Color.parseColor("#FBBF24"); break;
                case ERR: color = Color.parseColor("#F87171"); break;
                default: color = Color.parseColor("#CBD5E1"); break;
            }
            int start = logBuilder.length();
            logBuilder.append(line);
            logBuilder.setSpan(new ForegroundColorSpan(color), start, logBuilder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (logBuilder.length() > 30000) logBuilder.delete(0, logBuilder.length() - 20000);
            if (logText == null) return;
            logText.setText(logBuilder);
            final View sv = findViewById(R.id.instanceLogScroll);
            if (sv != null) sv.post(() -> ((android.widget.ScrollView) sv).fullScroll(View.FOCUS_DOWN));
        });
    }

    @Override
    public void progress(int current, int total) {
    }
}
