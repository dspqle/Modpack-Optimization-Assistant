package com.packoptimizer.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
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
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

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
            if (PrivilegedIO.mode == PrivilegedIO.MODE_SHIZUKU) PrivilegedIO.detectShizukuIdentity();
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
        volatile String path;
        final String label;
        final CheckBox box;
        boolean available;
        boolean writable;
        boolean denied;
        String reason = "";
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

    private TextView permStatusText, permHintText, resultCountText, logText;
    private Button rootBtn, shizukuBtn, scanBtn, optimizeBtn, selectAllBtn, addDirBtn;
    private DirEntry zlSharedEntry;
    private EditText customPathInput;
    private LinearLayout dirListContainer;
    private TableLayout resultTable;

    private boolean busy = false;
    private boolean aiShare = false;
    private File externalFilesDir;
    private final List<String> customPaths = new ArrayList<>();
    private TextView scanCacheText;
    private Button silentScanBtn;
    private CheckBox autoSilentCheck;
    private CheckBox gpuAccelCheck;
    private SeekBar threadSeek;
    private TextView threadLabelText;
    private LinearLayout scanProgressWrap;
    private ProgressBar scanProgressBar;
    private TextView scanProgressText;
    private boolean progressPollerRunning = false;
    private SharedPreferences prefs;
    private boolean autoSilent = true;
    private boolean gpuAccel = true;
    private int maxScanThreads = 1;
    private int scanThreads = 1;
    private volatile boolean resumeAfterScanExit = false;
    private long shownCacheTs = 0L;
    private volatile long manualTaskId = 0L;

    private final ScanBus.Listener scanBusListener = new ScanBus.Listener() {
        @Override
        public void onScanStateChanged(boolean running, boolean silent) {
            uiHandler.post(() -> {
                updateSilentScanUi();
                if (running) startProgressPolling();
            });
        }

        @Override
        public void onScanFinished(RustScanner.Result result, boolean silent) {
            uiHandler.post(() -> {
                updateSilentScanUi();
                hideScanProgress();
                if (isFinishing() || isDestroyed() || result == null) return;
                if (!result.ok || result.cancelled) {
                    if (result.cancelled) {
                        log(INFO, "后台静默扫描已暂停，已完成的数据已记录；关闭本页后继续");
                    } else {
                        log(WARN, "后台静默扫描未完成: " + (result.error == null || result.error.isEmpty()
                                ? "已取消" : result.error));
                    }
                    return;
                }
                List<InstanceItem> found = buildItems(result, new ArrayList<>(dirs));
                items.clear();
                items.addAll(found);
                renderTable();
                updateCacheText(result);
                log(INFO, gpuStatusLine(result, "后台静默扫描"));
            });
        }
    };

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
        // 进入扫描页：暂停 App 后台扫描，Rust 把已完成根目录记录到断点文件
        AutoScan.setScanPageVisible(true);
        AutoScan.pauseForScanPage(this);
        aiShare = getIntent().getBooleanExtra("ai_share", false);
        if (aiShare) {
            TextView title = findViewById(R.id.instanceTitle);
            TextView subtitle = findViewById(R.id.instanceSubtitle);
            if (title != null) title.setText("AI分享日志 · 选择实例");
            if (subtitle != null) subtitle.setText("扫描并勾选要分享给 WorkBuddy 的整合包实例");
        }
        externalFilesDir = getExternalFilesDir(null);
        if (externalFilesDir == null) externalFilesDir = getFilesDir();

        permStatusText = findViewById(R.id.permStatusText);
        permHintText = findViewById(R.id.permHintText);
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
        scanCacheText = findViewById(R.id.scanCacheText);
        silentScanBtn = findViewById(R.id.silentScanBtn);
        autoSilentCheck = findViewById(R.id.autoSilentCheck);
        gpuAccelCheck = findViewById(R.id.gpuAccelCheck);
        threadSeek = findViewById(R.id.threadSeek);
        threadLabelText = findViewById(R.id.threadLabelText);
        scanProgressWrap = findViewById(R.id.scanProgressWrap);
        scanProgressBar = findViewById(R.id.scanProgressBar);
        scanProgressText = findViewById(R.id.scanProgressText);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        autoSilent = prefs.getBoolean("auto_silent_scan", true);
        gpuAccel = prefs.getBoolean("gpu_accel_search", true);
        if (gpuAccelCheck != null) {
            gpuAccelCheck.setChecked(gpuAccel);
            gpuAccelCheck.setOnCheckedChangeListener((v, checked) -> {
                gpuAccel = checked;
                prefs.edit().putBoolean("gpu_accel_search", checked).apply();
                log(INFO, checked ? "已开启 GPU 加速搜索（Vulkan 计算着色器）" : "已关闭 GPU 加速搜索（使用 CPU）");
            });
        }
        maxScanThreads = ScanTuning.maxThreads();
        scanThreads = ScanTuning.threads(this);
        if (threadSeek != null) {
            threadSeek.setMax(Math.max(0, maxScanThreads - 1));
            threadSeek.setProgress(Math.max(0, Math.min(scanThreads - 1, maxScanThreads - 1)));
            updateThreadLabel();
            threadSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    scanThreads = Math.max(1, Math.min(progress + 1, maxScanThreads));
                    updateThreadLabel();
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    ScanTuning.saveThreads(InstanceActivity.this, scanThreads);
                    log(INFO, "扫描线程数已设为 " + scanThreads + " / " + maxScanThreads
                            + (scanThreads >= maxScanThreads ? "（最大）" : ""));
                }
            });
        }
        if (autoSilentCheck != null) {
            autoSilentCheck.setChecked(autoSilent);
            autoSilentCheck.setOnCheckedChangeListener((v, checked) -> {
                autoSilent = checked;
                prefs.edit().putBoolean("auto_silent_scan", checked).apply();
            });
        }
        if (silentScanBtn != null) {
            silentScanBtn.setOnClickListener(v -> launchSilentScan(true));
        }
        updateCacheText(null);
        loadCachedResultAsync();

        dirs.add(new DirEntry(PrivilegedIO.FCL_SHARED, PrivilegedIO.LAUNCHER_LABELS[0], findViewById(R.id.dirFclShared)));
        dirs.add(new DirEntry(PrivilegedIO.FCL_PRIVATE, PrivilegedIO.LAUNCHER_LABELS[1], findViewById(R.id.dirFclPrivate)));
        dirs.add(new DirEntry(PrivilegedIO.ZL_PRIVATE, PrivilegedIO.LAUNCHER_LABELS[2], findViewById(R.id.dirZlPrivate)));
        zlSharedEntry = new DirEntry(PrivilegedIO.ZL_SHARED, PrivilegedIO.LAUNCHER_LABELS[3], findViewById(R.id.dirZlShared));
        dirs.add(zlSharedEntry);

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
        log(INFO, "扫描核心: " + (RustScanner.isAvailable()
                ? RustScanner.version() + "（Rust 多线程）"
                : "Rust 核心未加载" + (RustScanner.loadError().isEmpty()
                        ? "" : "（" + RustScanner.loadError() + "）")));
        initPrivilege();
    }

    @Override
    protected void onStart() {
        super.onStart();
        AutoScan.setScanPageVisible(true);
        ScanBus.setListener(scanBusListener);
        updateSilentScanUi();
        loadCachedResultAsync();
        if (ScanBus.isRunning() || manualTaskId != 0L) startProgressPolling();
    }

    @Override
    protected void onStop() {
        AutoScan.setScanPageVisible(false);
        ScanBus.clearListener(scanBusListener);
        uiHandler.removeCallbacks(progressPoller);
        progressPollerRunning = false;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(progressPoller);
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }
        boolean closing = isFinishing();
        if (busy && manualTaskId != 0L) {
            // 手动扫描尚未完成：关闭页面时取消，待其收尾写断点后继续后台扫描
            resumeAfterScanExit = closing;
            RustScanner.cancel(manualTaskId);
        } else if (closing) {
            // 关闭扫描页：若存在未完成的扫描记录，继续后台扫描
            AutoScan.resumeIfPending(getApplicationContext());
        }
        super.onDestroy();
    }

    private void initPrivilege() {
        new Thread(() -> {
            if (PrivilegedIO.enableRoot()) {
                log(OK, "✓ 检测到 Root 权限，已跳过 Shizuku");
                onPrivilegeReady();
            } else if (PrivilegedIO.enableShizuku()) {
                PrivilegedIO.detectShizukuIdentity();
                log(OK, "✓ 检测到 " + PrivilegedIO.modeLabel());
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
            if (permHintText != null) {
                permHintText.setText("Root 权限可直接读写 FCL / ZL 的共有目录与私有目录（Android/data）");
            }
        } else if (mode == PrivilegedIO.MODE_SHIZUKU) {
            permStatusText.setText("权限状态：" + PrivilegedIO.modeLabel());
            rootBtn.setText("获取 Root 权限");
            shizukuBtn.setEnabled(true);
            shizukuBtn.setText("Shizuku 已授权");
            if (permHintText != null) {
                if (PrivilegedIO.isShizukuRoot()) {
                    permHintText.setText("Shizuku 当前具备 Root 级执行能力，可读写 FCL / ZL 的共有目录与私有目录");
                } else {
                    permHintText.setText("Shizuku 当前为 Shell 身份：无需 Root，可直接读写 FCL / ZL 的共有目录与 Android/data 私有目录");
                }
            }
        } else {
            permStatusText.setText("权限状态：未授权（无 Root 时必须获取 Shizuku）");
            rootBtn.setText("获取 Root 权限");
            shizukuBtn.setEnabled(true);
            shizukuBtn.setText("获取 Shizuku 权限");
            if (permHintText != null) {
                permHintText.setText("优先检测 Root 权限；无 Root 时必须先授权 Shizuku 才能访问启动器私有目录与共有目录");
            }
        }
        scanBtn.setEnabled(PrivilegedIO.isReady() && !busy);
        optimizeBtn.setEnabled(PrivilegedIO.isReady() && !busy && countSelected() > 0);
        if (selectAllBtn != null) selectAllBtn.setEnabled(!busy);
        updateSilentScanUi();
    }

    private void onPrivilegeReady() {
        uiHandler.post(this::updatePermissionUi);
        refreshDirStatus(true);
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
        refreshDirStatus(false);
    }

    /**
     * 探测各启动器目录访问状态：展示存在/可读写/无权限/不存在，并在首次权限就绪时输出自检日志。
     * Shizuku 以 Shell 身份运行即可访问 Android/data 私有目录，无需 Root 或 su 提权。
     */
    private void refreshDirStatus(boolean announce) {
        uiHandler.post(() -> {
            final List<DirEntry> snapshot = new ArrayList<>(dirs);
            if (snapshot.isEmpty()) return;
            new Thread(() -> {
                boolean ready = PrivilegedIO.isReady();
                if (ready) {
                    PrivilegedIO.detectShizukuIdentity();
                    syncZlSharedPath(snapshot);
                }
                java.util.Map<String, PrivilegedIO.DirProbe> probes = null;
                if (ready) {
                    try {
                        List<String> paths = new ArrayList<>();
                        for (DirEntry de : snapshot) paths.add(de.path);
                        probes = PrivilegedIO.probeDirs(paths);
                    } catch (Throwable ignored) {
                    }
                }
                boolean privateDenied = false;
                for (DirEntry de : snapshot) {
                    PrivilegedIO.DirProbe p = probes == null ? null : probes.get(de.path);
                    if (p != null) {
                        de.available = p.available();
                        de.writable = p.writable && !p.denied;
                        de.denied = p.denied || (p.exists && !p.readable);
                        de.reason = p.reason;
                    } else {
                        de.available = false;
                        de.writable = false;
                        de.denied = false;
                        de.reason = "";
                    }
                    if (de.denied && (PrivilegedIO.FCL_PRIVATE.equals(de.path)
                            || PrivilegedIO.ZL_PRIVATE.equals(de.path))) {
                        privateDenied = true;
                    }
                    uiHandler.post(() -> updateDirLabel(de));
                }
                uiHandler.post(this::updatePermissionUi);
                if (announce) {
                    log(OK, "权限自检: " + PrivilegedIO.modeLabel());
                    for (DirEntry de : snapshot) {
                        log(INFO, "  · " + de.label + ": " + dirStatusLabel(de) + "（" + de.path + "）");
                    }
                    if (privateDenied) {
                        log(WARN, "检测到 Android/data 私有目录访问受限：Shizuku 以 Shell 身份即可访问，请确认 Shizuku 服务正常并通过无线调试或 ADB 启动");
                    } else if (ready) {
                        log(INFO, "目录访问状态已刷新");
                    }
                }
            }, "dir-status").start();
        });
    }

    /** ZL 共有目录自动探测：找到实际存在的公共 .minecraft 目录时切换路径（自定义目录已占用则跳过） */
    private void syncZlSharedPath(List<DirEntry> snapshot) {
        if (zlSharedEntry == null) return;
        String resolved = PrivilegedIO.resolveZlShared();
        if (resolved == null || resolved.equals(zlSharedEntry.path)) return;
        for (DirEntry de : snapshot) {
            if (de != zlSharedEntry && resolved.equals(de.path)) return;
        }
        zlSharedEntry.path = resolved;
        log(INFO, "✓ 已自动识别 ZL 共有目录: " + resolved);
    }

    private static String dirStatusLabel(DirEntry de) {
        if (!PrivilegedIO.isReady()) return "需授权";
        if (de.available) return de.writable ? "可读写" : "仅可读";
        if (de.denied) return de.path.contains("/Android/data/") ? "无权限（Android/data 受限）" : "无访问权限";
        return "不存在";
    }

    private void updateDirLabel(DirEntry de) {
        de.box.setText(de.label + " · " + dirStatusLabel(de) + "\n" + de.path);
    }

    private List<DirEntry> selectedDirs() {
        List<DirEntry> out = new ArrayList<>();
        for (DirEntry de : dirs) if (de.box.isChecked()) out.add(de);
        return out;
    }

    private long nextTaskId() {
        return AutoScan.nextTaskId();
    }

    /** 手动扫描：调用 Rust 多线程扫描核心，返回后刷出日志与表格 */
    private void doScan() {
        if (!PrivilegedIO.isReady()) {
            log(WARN, "请先获取 Root 或 Shizuku 权限");
            return;
        }
        if (ScanBus.isRunning()) {
            // 进入页面时已请求暂停后台扫描，这里等待其写完断点再继续
            ScanService.pauseAndWait(5000);
            if (ScanBus.isRunning()) {
                log(WARN, "后台扫描正在停止，请稍后重试");
                return;
            }
        }
        if (!RustScanner.isAvailable()) {
            String err = RustScanner.loadError();
            log(ERR, "✗ Rust 扫描核心未加载" + (err.isEmpty() ? "" : "（" + err + "）"));
            uiHandler.post(() -> resultCountText.setText("扫描结果：Rust 核心不可用"));
            return;
        }
        final List<DirEntry> targetCopy = new ArrayList<>(selectedDirs());
        if (targetCopy.isEmpty()) {
            log(WARN, "请至少勾选一个启动器目录");
            return;
        }
        final List<String> roots = new ArrayList<>();
        for (DirEntry de : targetCopy) roots.add(de.path);
        // 记录本次扫描根目录并标记未完成；Rust 会自动读取断点，从已完成的部分继续扫描
        AutoScan.markScanStarted(this, roots);
        uiHandler.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            items.clear();
            resultTable.removeAllViews();
            resultCountText.setText("扫描结果：扫描中...");
            updateOptimizeButton();
        });

        final long t0 = System.currentTimeMillis();
        final long taskId = nextTaskId();
        manualTaskId = taskId;
        uiHandler.post(() -> {
            startProgressPolling();
            updateScanProgress(taskId, false);
        });
        RustScanner.Result result;
        try {
            result = RustScanner.scan(roots, new File(getCacheDir(), "scan"), scanThreads, taskId, gpuAccel);
        } catch (Throwable t) {
            result = new RustScanner.Result();
            result.ok = false;
            result.error = String.valueOf(t.getMessage());
        }
        manualTaskId = 0L;
        uiHandler.post(this::hideScanProgress);
        if (!result.cancelled) AutoScan.markScanComplete(this);
        if (result.ok && !result.cancelled) ScanCache.save(this, result.raw);
        final RustScanner.Result res = result;
        if (!res.ok || res.cancelled) {
            if (res.cancelled) {
                log(INFO, "扫描已暂停，已完成的数据已记录；关闭本页后将自动继续扫描");
            } else {
                log(ERR, "✗ 扫描失败: " + (res.error == null || res.error.isEmpty() ? "已取消" : res.error));
            }
            uiHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                resultCountText.setText(res.cancelled ? "扫描结果：已暂停（稍后继续）" : "扫描结果：扫描失败");
                updateOptimizeButton();
            });
            maybeResumeAfterScanExit();
            return;
        }
        final List<InstanceItem> found = buildItems(res, targetCopy);
        final long cost = res.elapsedMs > 0 ? res.elapsedMs : (System.currentTimeMillis() - t0);
        for (RustScanner.RootInfo ri : res.roots) {
            String label = labelForPath(ri.path, targetCopy);
            if (ri.exists && (ri.error == null || ri.error.isEmpty())) {
                log(INFO, "▶ 扫描 " + label + ": " + ri.path);
            } else if (ri.error != null && !ri.error.isEmpty()) {
                log(WARN, "▶ " + label + " 扫描异常: " + ri.error + "（" + ri.path + "）");
            } else {
                log(WARN, "▶ " + label + " 不存在或不可访问: " + ri.path);
            }
        }
        for (RustScanner.InstanceInfo ins : res.instances) {
            String loaderLabel = ins.loader + (ins.loaderVersion == null || ins.loaderVersion.isEmpty()
                    ? "" : " " + ins.loaderVersion);
            if (!ins.valid) {
                log(WARN, "  · " + ins.name + " | 该实例无效（"
                        + (ins.invalidReason == null || ins.invalidReason.isEmpty() ? "未知原因" : ins.invalidReason) + "）");
            } else {
                log(INFO, "  · " + ins.name + " | MC " + ins.mcVersion + " | " + loaderLabel
                        + " | MOD " + ins.modCount
                        + (ins.disabledModCount > 0 ? "（禁用 " + ins.disabledModCount + "）" : "")
                        + (ins.fclVersion && !ins.jarId.isEmpty() && !ins.jarId.equals(ins.name)
                        ? " | JAR→" + ins.jarId : ""));
            }
        }
        uiHandler.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            items.clear();
            items.addAll(found);
            renderTable();
            updateCacheText(res);
            log(INFO, gpuStatusLine(res, "扫描"));
            log(OK, "✓ 扫描完成，共 " + items.size() + " 个整合包实例（耗时 " + cost
                    + " ms · " + res.threads + " 线程" + (res.threads >= maxScanThreads ? " / 最大 " + maxScanThreads : " / " + maxScanThreads) + "）");
        });
        maybeResumeAfterScanExit();
    }

    /** 若页面已在扫描过程中关闭，则取消/扫描结束后按断点续扫记录继续后台扫描 */
    private void maybeResumeAfterScanExit() {
        if (!resumeAfterScanExit) return;
        resumeAfterScanExit = false;
        AutoScan.resumeIfPending(getApplicationContext());
    }

    /** 启动后台静默扫描服务（前台低优先级通知，结果写缓存并静默刷新页面） */
    private void launchSilentScan(boolean byUser) {
        if (!PrivilegedIO.isReady()) {
            if (byUser) log(WARN, "请先获取 Root 或 Shizuku 权限");
            return;
        }
        if (busy) {
            if (byUser) Toast.makeText(this, "任务执行中，请稍候...", Toast.LENGTH_SHORT).show();
            return;
        }
        if (ScanBus.isRunning()) {
            if (byUser) Toast.makeText(this, "后台扫描进行中，请稍候...", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!RustScanner.isAvailable()) {
            if (byUser) {
                String err = RustScanner.loadError();
                log(ERR, "✗ Rust 扫描核心未加载" + (err.isEmpty() ? "" : "（" + err + "）"));
            }
            return;
        }
        List<DirEntry> targets = selectedDirs();
        if (targets.isEmpty()) {
            if (byUser) log(WARN, "请至少勾选一个启动器目录");
            return;
        }
        ArrayList<String> roots = new ArrayList<>();
        for (DirEntry de : targets) roots.add(de.path);
        long id = nextTaskId();
        Intent svc = new Intent(this, ScanService.class)
                .setAction(ScanService.ACTION_SILENT_SCAN)
                .putStringArrayListExtra(ScanService.EXTRA_ROOTS, roots)
                .putExtra(ScanService.EXTRA_TASK_ID, id);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
            if (byUser) log(INFO, "▶ 已在后台启动静默扫描（Rust 多线程，结果自动缓存）");
            updateSilentScanUi();
            startProgressPolling();
        } catch (Throwable t) {
            log(ERR, "✗ 启动后台静默扫描失败: " + t.getMessage());
        }
    }

    private void updateSilentScanUi() {
        boolean running = ScanBus.isRunning();
        if (silentScanBtn != null) {
            silentScanBtn.setEnabled(PrivilegedIO.isReady() && !busy && !running);
            silentScanBtn.setText(running ? "静默扫描中…" : "后台静默扫描");
        }
        if (autoSilentCheck != null) autoSilentCheck.setEnabled(!busy);
    }

    private void updateCacheText(RustScanner.Result r) {
        if (scanCacheText == null) return;
        String core = RustScanner.isAvailable()
                ? "Rust 多线程扫描核心 " + RustScanner.version()
                : "Rust 扫描核心未加载";
        if (r == null || r.timestampMs <= 0L) {
            scanCacheText.setText(core + " · 暂无扫描缓存");
        } else {
            shownCacheTs = r.timestampMs;
            String t = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(r.timestampMs));
            scanCacheText.setText(core + " · 缓存 " + t + " · " + r.instances.size() + " 个实例"
                    + (r.gpuUsed ? " · GPU加速" : ""));
        }
    }

    private final Runnable progressPoller = new Runnable() {
        @Override
        public void run() {
            boolean silent = ScanBus.isRunning();
            long id = silent ? ScanBus.currentTaskId() : manualTaskId;
            if (id == 0L) {
                hideScanProgress();
                progressPollerRunning = false;
                return;
            }
            updateScanProgress(id, silent);
            uiHandler.postDelayed(this, 80);
        }
    };

    private void startProgressPolling() {
        if (progressPollerRunning) return;
        progressPollerRunning = true;
        uiHandler.removeCallbacks(progressPoller);
        uiHandler.post(progressPoller);
    }

    private void updateScanProgress(long taskId, boolean silent) {
        if (scanProgressWrap == null || scanProgressBar == null || scanProgressText == null) return;
        int phase = RustScanner.progressPhase(taskId);
        int pct = RustScanner.progressPercent(taskId);
        scanProgressWrap.setVisibility(View.VISIBLE);
        String prefix = silent ? "后台静默扫描" : "扫描";
        if (phase <= 0) {
            setScanProgressBar(true, 0);
            scanProgressText.setText(prefix + "中 · 正在枚举启动器目录（只读访问）…");
        } else if (phase == 1) {
            setScanProgressBar(false, pct);
            scanProgressText.setText(prefix + "中 · GPU 预处理模组名称 " + pct + "%");
        } else if (phase == 2) {
            setScanProgressBar(false, pct);
            scanProgressText.setText(prefix + "中 · 正在识别整合包实例 " + pct + "%");
        } else if (phase == 3) {
            setScanProgressBar(false, 100);
            scanProgressText.setText(prefix + "中 · 正在生成扫描结果…");
        } else {
            setScanProgressBar(false, 100);
            scanProgressText.setText(prefix + "完成 · 100%");
        }
    }

    private void setScanProgressBar(boolean indeterminate, int pct) {
        if (scanProgressBar == null) return;
        if (scanProgressBar.isIndeterminate() != indeterminate) {
            scanProgressBar.setIndeterminate(indeterminate);
        }
        if (!indeterminate) {
            scanProgressBar.setProgress(Math.max(0, Math.min(100, pct)));
        }
    }

    private void hideScanProgress() {
        if (scanProgressWrap != null) scanProgressWrap.setVisibility(View.GONE);
        setScanProgressBar(true, 0);
    }

    private void updateThreadLabel() {
        if (threadLabelText == null) return;
        threadLabelText.setText("扫描线程数：" + scanThreads + " / " + maxScanThreads
                + (scanThreads >= maxScanThreads ? "（默认最大）" : "（已减少）"));
    }

    private static String gpuStatusLine(RustScanner.Result r, String scene) {
        if (r == null) return "GPU 加速搜索: 未执行";
        if (r.gpuUsed) {
            String kind = r.gpuKind == null || r.gpuKind.isEmpty() ? "" : " / " + r.gpuKind;
            return "GPU 加速搜索: 已启用 · " + r.gpuName + kind + "（" + r.gpuCount + " 条模组名称由 Vulkan 计算着色器并行检索）";
        }
        String tail = r.gpuError == null || r.gpuError.isEmpty() ? "已回退 CPU" : r.gpuError;
        return "GPU 加速搜索: 未启用（" + tail + "），" + scene + "使用 CPU 多线程";
    }

    private void loadCachedResultAsync() {
        new Thread(() -> {
            final RustScanner.Result cached = ScanCache.load(getApplicationContext());
            if (cached == null) return;
            uiHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (busy || ScanBus.isRunning()) return;
                if (cached.timestampMs <= shownCacheTs) return;
                List<InstanceItem> found = buildItems(cached, new ArrayList<>(dirs));
                items.clear();
                items.addAll(found);
                renderTable();
                updateCacheText(cached);
                resultCountText.setText(resultCountText.getText() + " · 上次缓存");
            });
        }, "scan-cache-load").start();
    }

    private List<InstanceItem> buildItems(RustScanner.Result r, List<DirEntry> candidates) {
        List<InstanceItem> out = new ArrayList<>();
        if (r == null || r.instances == null) return out;
        for (RustScanner.InstanceInfo ins : r.instances) {
            InstanceItem it = new InstanceItem();
            it.fclVersion = ins.fclVersion;
            it.versionPath = ins.versionPath;
            it.path = (ins.runPath == null || ins.runPath.isEmpty()) ? ins.versionPath : ins.runPath;
            String src = labelForPath(ins.versionPath, candidates);
            if ("启动器目录".equals(src)) src = labelForPath(it.path, candidates);
            it.source = src;
            it.mcVersion = (ins.mcVersion == null || ins.mcVersion.isEmpty()) ? "未识别" : ins.mcVersion;
            String loader = (ins.loader == null || ins.loader.isEmpty()) ? "未识别" : ins.loader;
            it.loader = loader + (ins.loaderVersion == null || ins.loaderVersion.isEmpty()
                    ? "" : " " + ins.loaderVersion);
            it.modCount = ins.modCount;
            it.disabledModCount = ins.disabledModCount;
            it.modNames = new ArrayList<>(ins.modNames);
            it.disabledModNames = new ArrayList<>(ins.disabledModNames);
            it.jarId = ins.jarId == null ? "" : ins.jarId;
            it.valid = ins.valid;
            it.selected = ins.valid;
            it.name = ins.name;
            out.add(it);
        }
        return out;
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
