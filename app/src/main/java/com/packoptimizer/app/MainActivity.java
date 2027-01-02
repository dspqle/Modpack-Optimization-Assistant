package com.packoptimizer.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.kyant.backdrop.LiquidGlassStyle;
import com.kyant.backdrop.LiquidGlassTabs;
import com.kyant.backdrop.LiquidToggleView;
import com.kyant.backdrop.MotionConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import rikka.shizuku.Shizuku;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static com.packoptimizer.app.OptimizerEngine.ERR;
import static com.packoptimizer.app.OptimizerEngine.INFO;
import static com.packoptimizer.app.OptimizerEngine.OK;
import static com.packoptimizer.app.OptimizerEngine.WARN;

public class MainActivity extends Activity implements OptimizerEngine.Callback {

    private static final int REQ_TREE = 1001;
    private static final int REQ_ZIP = 1002;
    private static final int REQ_PLAN = 3001;
    private static final int REQ_INSTANCES = 3002;
    private static final int REQ_AI_SHARE = 3003;
    private static final int REQ_SHIZUKU = 4001;
    private TextView pathText, logText, currentPlanText;
    private CompoundButton backupSwitch, overwriteSwitch, autoFixSwitch;
    private EditText cfApiKeyEdit;
    private Button optimizeBtn, scanBtn, restoreBtn;
    private View pageHome, pageTools, pageSettings, pageAbout;
    private View contentRoot;
    private View statusCard, permBtnRow;
    private ImageView statusIcon;
    private TextView statusTitle, statusSub, statusBottom;
    private TextView deviceNameText, deviceModelText, deviceOsText, deviceAndroidText;
    private Button rootPermBtn, shizukuPermBtn;
    private View[] navItems;
    private ImageView[] navIcons;
    private TextView[] navTexts;
    private LiquidGlassTabs bottomNav;
    private NetdiskExpandPopup netdiskPopup;
    private NetdiskExpandPopup planNetdiskPopup;
    /** 导航栏玻璃风格默认值：0 = 默认标准（Miuix 原版液态玻璃参数） */
    private static final int DEFAULT_NAV_STYLE = 0;
    private final int[] navWindowPos = new int[2];
    private final int[] contentWindowPos = new int[2];
    private int permCardState = -1;
    private ValueAnimator pageAnimator;
    private Spinner navStyleSpinner;
    private int navStyleIndex = 0;
    private static final String UI_PREFS = "pack_optimizer_ui";
    private boolean privilegeChecked = false;
    private boolean autoScanAttempted = false;
    private int currentTab = -1;
    private final List<String> launcherPaths = new ArrayList<>();
    private final List<String> launcherNames = new ArrayList<>();
    private final android.os.Handler uiHandler = new android.os.Handler(Looper.getMainLooper());

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (code, result) -> {
        if (code != REQ_SHIZUKU) return;
        uiHandler.post(() -> {
            if (result == PackageManager.PERMISSION_GRANTED && PrivilegedIO.enableShizuku()) {
                log(OK, "✓ Shizuku 授权成功");
                Toast.makeText(this, "已获取 Shizuku 权限", Toast.LENGTH_SHORT).show();
                finishShizukuReady();
            } else {
                log(WARN, "✗ Shizuku 授权被拒绝或未安装 Shizuku App");
                Toast.makeText(this, "Shizuku 授权失败，请确认已安装并启动 Shizuku", Toast.LENGTH_LONG).show();
                updatePermissionCard();
            }
        });
    };

    private Plan plan;
    private Uri selectedUri;
    private boolean busy = false;
    private File workDir;
    private File externalFilesDir;
    private final SpannableStringBuilder logBuilder = new SpannableStringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        AppMotionConfig.load(this);

        externalFilesDir = getExternalFilesDir(null);
        if (externalFilesDir == null) externalFilesDir = getFilesDir();
        workDir = new File(getCacheDir(), "work");
        plan = Plan.load(this);

        pathText = findViewById(R.id.pathText);
        logText = findViewById(R.id.logText);
        currentPlanText = findViewById(R.id.currentPlanText);
        backupSwitch = findViewById(R.id.backupSwitch);
        overwriteSwitch = findViewById(R.id.overwriteSwitch);
        autoFixSwitch = findViewById(R.id.autoFixSwitch);
        optimizeBtn = findViewById(R.id.optimizeBtn);
        scanBtn = findViewById(R.id.scanBtn);
        restoreBtn = findViewById(R.id.restoreBtn);
        cfApiKeyEdit = findViewById(R.id.settingsCfApiKeyEdit);

        contentRoot = findViewById(R.id.contentRoot);
        pageHome = findViewById(R.id.pageHome);
        pageTools = findViewById(R.id.pageTools);
        pageSettings = findViewById(R.id.pageSettings);
        pageAbout = findViewById(R.id.pageAbout);
        statusCard = findViewById(R.id.statusCard);
        permBtnRow = findViewById(R.id.permBtnRow);
        statusIcon = findViewById(R.id.statusIcon);
        statusTitle = findViewById(R.id.statusTitle);
        statusSub = findViewById(R.id.statusSub);
        statusBottom = findViewById(R.id.statusBottom);
        rootPermBtn = findViewById(R.id.rootPermBtn);
        shizukuPermBtn = findViewById(R.id.shizukuPermBtn);
        deviceNameText = findViewById(R.id.deviceNameText);
        deviceModelText = findViewById(R.id.deviceModelText);
        deviceOsText = findViewById(R.id.deviceOsText);
        deviceAndroidText = findViewById(R.id.deviceAndroidText);
        navStyleSpinner = findViewById(R.id.navStyleSpinner);
        navStyleIndex = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getInt("nav_style", DEFAULT_NAV_STYLE);
        int navStyleCount = getResources().getStringArray(R.array.nav_style_options).length;
        if (navStyleIndex < 0 || navStyleIndex >= navStyleCount) {
            navStyleIndex = DEFAULT_NAV_STYLE;
        }
        navStyleSpinner.setSelection(navStyleIndex, false);
        navStyleSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == navStyleIndex) return;
                navStyleIndex = position;
                getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit().putInt("nav_style", position).apply();
                applyNavStyle();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        setupBottomNav();
        populateDeviceInfo();
        updatePermissionCard();
        initMotionSettings();

        try {
            Shizuku.addRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }

        findViewById(R.id.refreshBtn).setOnClickListener(v -> {
            populateDeviceInfo();
            checkPrivilegeAsync(true);
        });
        rootPermBtn.setOnClickListener(v -> requestRoot());
        shizukuPermBtn.setOnClickListener(v -> requestShizuku());
        findViewById(R.id.saveSettingsBtn).setOnClickListener(v -> {
            saveSettingsToPlan();
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show();
            log(OK, "✓ 高级设置与 CurseForge API Key 已保存");
        });
        findViewById(R.id.donateBtn).setOnClickListener(v ->
                Toast.makeText(this, "感谢支持！捐赠入口即将开放", Toast.LENGTH_SHORT).show());

        syncPlanToUi();
        refreshPlanSummary();

        findViewById(R.id.selectFolderBtn).setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_TREE);
        });

        findViewById(R.id.selectZipBtn).setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/zip", "application/x-zip-compressed", "application/octet-stream"});
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_ZIP);
        });

        findViewById(R.id.launcherScanBtn).setOnClickListener(v ->
                startActivityForResult(new Intent(this, InstanceActivity.class), REQ_INSTANCES));

        findViewById(R.id.aiShareBtn).setOnClickListener(v -> {
            Intent i = new Intent(this, InstanceActivity.class);
            i.putExtra("ai_share", true);
            startActivityForResult(i, REQ_AI_SHARE);
        });

        View.OnClickListener planLauncher = v -> startActivityForResult(new Intent(this, PlanActivity.class), REQ_PLAN);
        findViewById(R.id.planBtn).setOnClickListener(planLauncher);

        scanBtn.setOnClickListener(v -> runTask("检索文件", () ->
                OptimizerEngine.scan(workDir, plan, readModules(), this)));
        optimizeBtn.setOnClickListener(v -> MiuixDialog.show(this,
                getString(R.string.optimize_warning_title),
                getString(R.string.optimize_warning_message),
                getString(R.string.optimize_warning_continue),
                () -> runTask("开始优化", this::doOptimize)));
        findViewById(R.id.fixBtn).setOnClickListener(v -> runTask("冲突修复", this::doFixConflicts));
        restoreBtn.setOnClickListener(v -> runTask("恢复备份", this::doRestore));

        findViewById(R.id.clearLogBtn).setOnClickListener(v -> {
            logBuilder.clear();
            logText.setText("");
        });
        findViewById(R.id.exportLogBtn).setOnClickListener(v -> shareLog(false));
        findViewById(R.id.shareLogBtn).setOnClickListener(v -> shareLog(true));

        findViewById(R.id.officialBtn).setOnClickListener(v -> openUrl("https://b23.tv/wbQIyt2"));
        findViewById(R.id.githubRepoBtn).setOnClickListener(v -> openUrl(getString(R.string.about_github_repo_url)));
        View rootContainer = findViewById(R.id.rootContainer);
        View appUpdateBtn = findViewById(R.id.appUpdateBtn);
        View downloadPlanBtn = findViewById(R.id.downloadPlanBtn);
        if (rootContainer instanceof ViewGroup && appUpdateBtn != null) {
            netdiskPopup = new NetdiskExpandPopup(this, (ViewGroup) rootContainer, contentRoot, appUpdateBtn);
            netdiskPopup.setStyleProvider(this::currentLiquidStyle);
            netdiskPopup.setOnOptionSelected(option -> {
                if (option == NetdiskPopupView.OPTION_BAIDU) {
                    openUrl(getString(R.string.app_update_netdisk_url));
                } else if (option == NetdiskPopupView.OPTION_QUARK) {
                    openUrl(getString(R.string.app_update_netdisk_url_quark));
                }
            });
            appUpdateBtn.setOnClickListener(v -> {
                if (planNetdiskPopup != null && planNetdiskPopup.isShowing()) planNetdiskPopup.dismiss(true);
                if (netdiskPopup != null) netdiskPopup.toggle();
            });
        }
        if (rootContainer instanceof ViewGroup && downloadPlanBtn != null) {
            planNetdiskPopup = new NetdiskExpandPopup(this, (ViewGroup) rootContainer, contentRoot, downloadPlanBtn);
            planNetdiskPopup.setStyleProvider(this::currentLiquidStyle);
            planNetdiskPopup.setOnOptionSelected(option -> {
                if (option == NetdiskPopupView.OPTION_BAIDU) {
                    openUrl(getString(R.string.download_plan_url_baidu));
                } else if (option == NetdiskPopupView.OPTION_QUARK) {
                    openUrl(getString(R.string.download_plan_url_quark));
                }
            });
            downloadPlanBtn.setOnClickListener(v -> {
                if (netdiskPopup != null && netdiskPopup.isShowing()) netdiskPopup.dismiss(true);
                if (planNetdiskPopup != null) planNetdiskPopup.toggle();
            });
        }
        if (pageAbout instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) pageAbout).setOnScrollChangeListener(
                    (v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                        if (netdiskPopup != null && netdiskPopup.isShowing()) netdiskPopup.dismiss(false);
                    });
        }
        if (pageHome instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) pageHome).setOnScrollChangeListener(
                    (v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                        if (planNetdiskPopup != null && planNetdiskPopup.isShowing()) {
                            planNetdiskPopup.dismiss(false);
                        }
                    });
        }
        findViewById(R.id.checkUpdateBtn).setOnClickListener(v -> UpdateChecker.checkManually(this));
        findViewById(R.id.settingsCfKeyLink).setOnClickListener(v -> openUrl(getString(R.string.cf_api_key_console_url)));
        findViewById(R.id.refLiquidGlass).setOnClickListener(v -> openUrl(getString(R.string.about_ref_liquid_glass_url)));
        findViewById(R.id.refMiuix).setOnClickListener(v -> openUrl(getString(R.string.about_ref_miuix_url)));
        findViewById(R.id.refVideo).setOnClickListener(v -> openUrl(getString(R.string.about_ref_video_url)));

        log(INFO, "整合包优化助手 v" + appVersionName() + " 已就绪 · 自动优化整合包，规则完全自主配置");
        log(INFO, "当前方案: " + plan.name + "（模组规则 " + plan.mods.size()
                + " / 配置规则 " + plan.configs.size() + " / 冲突规则 " + plan.conflicts.size() + "）");
        log(INFO, "选择整合包目录或 .zip 压缩包开始。");
        checkPrivilegeAsync(false);
        if (savedInstanceState == null) UpdateChecker.checkOnLaunch(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!PrivilegedIO.isReady()) {
            checkPrivilegeAsync(true);
        } else {
            // 首次进入 App 启动后台扫描；从扫描页返回则继续未完成的断点扫描
            if (!autoScanAttempted) {
                autoScanAttempted = true;
                AutoScan.startBackgroundOnAppEntry(this);
            } else {
                AutoScan.resumeIfPending(this);
            }
            updatePermissionCard();
        }
    }

    /** 权限就绪后的统一入口：首次进入 App 触发后台扫描，否则尝试续扫 */
    private void onPrivilegeReadyForAutoScan() {
        updatePermissionCard();
        if (!autoScanAttempted) {
            autoScanAttempted = true;
            AutoScan.startBackgroundOnAppEntry(this);
        } else {
            AutoScan.resumeIfPending(this);
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // 用户离开 App（回桌面/切换应用）后，下次回到 App 视为重新进入，触发后台扫描
        autoScanAttempted = false;
    }

    @Override
    protected void onPause() {
        if (netdiskPopup != null) netdiskPopup.dismiss(false);
        if (planNetdiskPopup != null) planNetdiskPopup.dismiss(false);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (planNetdiskPopup != null && planNetdiskPopup.isShowing()) {
            planNetdiskPopup.dismiss(true);
            return;
        }
        if (netdiskPopup != null && netdiskPopup.isShowing()) {
            netdiskPopup.dismiss(true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    // ==================== 底部导航 ====================

    private void setupBottomNav() {
        bottomNav = findViewById(R.id.bottomNav);
        bottomNav.removeAllViews();
        // 导航栏（含按压放大的指示器与图标文字）始终置顶绘制
        bottomNav.bringToFront();
        // 实时背景：每次绘制胶囊时直接把当前页面内容画进采样画布（contentRoot 与导航栏同级，
        // 不会递归到导航栏自身），滚动了多少、页面滑到哪一帧，玻璃折射/模糊就是哪一帧。
        bottomNav.setBackdrop(canvas -> {
            if (contentRoot == null) return;
            bottomNav.getLocationInWindow(navWindowPos);
            contentRoot.getLocationInWindow(contentWindowPos);
            canvas.save();
            canvas.translate(contentWindowPos[0] - navWindowPos[0],
                    contentWindowPos[1] - navWindowPos[1]);
            contentRoot.draw(canvas);
            canvas.restore();
        });
        // 背景变化来源：页面滚动、布局变化，以及各处的显式刷新
        if (contentRoot != null) {
            contentRoot.getViewTreeObserver().addOnScrollChangedListener(() -> invalidateNavGlass());
            contentRoot.getViewTreeObserver().addOnGlobalLayoutListener(() -> invalidateNavGlass());
        }
        int[] iconIds = {R.drawable.ic_home, R.drawable.ic_sliders, R.drawable.ic_settings, R.drawable.ic_info};
        int[] labelIds = {R.string.nav_home, R.string.nav_tools, R.string.nav_settings, R.string.nav_about};
        navItems = new View[4];
        navIcons = new ImageView[4];
        navTexts = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final int index = i;
            LiquidGlassTabs.Label label = new LiquidGlassTabs.Label(this);
            label.setClickable(true);
            label.setFocusable(true);
            label.setContentDescription(getString(labelIds[i]));
            ImageView icon = new ImageView(this);
            icon.setLayoutParams(new LinearLayout.LayoutParams(dp(21), dp(21)));
            icon.setImageResource(iconIds[i]);
            icon.setContentDescription(null);
            TextView text = new TextView(this);
            text.setText(labelIds[i]);
            text.setTextSize(10);
            text.setIncludeFontPadding(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            text.setLayoutParams(lp);
            label.addView(icon);
            label.addView(text);
            label.setOnClickListener(v -> selectTab(index));
            bottomNav.addTab(label);
            navItems[i] = label;
            navIcons[i] = icon;
            navTexts[i] = text;
        }
        bottomNav.setListener(this::selectTab);
        applyNavStyle();
        bottomNav.setSelectedIndex(0);
        selectTab(0);
    }

    /** 设置页「APP动效」开关 / 强度：即时生效并持久化 */
    private void initMotionSettings() {
        LiquidToggleView glass = findViewById(R.id.glassEffectSwitch);
        LiquidToggleView nav = findViewById(R.id.navMotionSwitch);
        LiquidToggleView toggle = findViewById(R.id.toggleMotionSwitch);
        LiquidToggleView page = findViewById(R.id.pageMotionSwitch);
        Spinner level = findViewById(R.id.motionLevelSpinner);
        if (glass != null) glass.setChecked(MotionConfig.glassEnabled);
        if (nav != null) nav.setChecked(MotionConfig.navMotionEnabled);
        if (toggle != null) toggle.setChecked(MotionConfig.toggleMotionEnabled);
        if (page != null) page.setChecked(MotionConfig.pageMotionEnabled);
        if (glass != null) {
            glass.setOnCheckedChangeListener((v, checked) -> {
                MotionConfig.glassEnabled = checked;
                AppMotionConfig.save(this);
                if (bottomNav != null) bottomNav.onMotionSettingsChanged();
                refreshToggleAppearance();
            });
        }
        if (nav != null) {
            nav.setOnCheckedChangeListener((v, checked) -> {
                MotionConfig.navMotionEnabled = checked;
                AppMotionConfig.save(this);
                if (bottomNav != null) bottomNav.onMotionSettingsChanged();
            });
        }
        if (toggle != null) {
            toggle.setOnCheckedChangeListener((v, checked) -> {
                MotionConfig.toggleMotionEnabled = checked;
                AppMotionConfig.save(this);
                refreshToggleAppearance();
            });
        }
        if (page != null) {
            page.setOnCheckedChangeListener((v, checked) -> {
                MotionConfig.pageMotionEnabled = checked;
                AppMotionConfig.save(this);
                refreshToggleAppearance();
            });
        }
        if (level != null) {
            level.setSelection(MotionConfig.level, false);
            level.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    if (position == MotionConfig.level) return;
                    MotionConfig.level = position;
                    AppMotionConfig.save(MainActivity.this);
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
        }
    }

    /** 配置变化后刷新页面内所有液态玻璃开关 */
    private void refreshToggleAppearance() {
        View root = findViewById(android.R.id.content);
        refreshToggleRecursive(root);
    }

    private void refreshToggleRecursive(View v) {
        if (v == null) return;
        if (v instanceof LiquidToggleView) {
            v.invalidate();
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) refreshToggleRecursive(g.getChildAt(i));
        }
    }

    /** 应用液态玻璃导航栏风格（8 款预设，随深浅色自动适配前景色） */
    private LiquidGlassStyle currentLiquidStyle() {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        return LiquidGlassStyle.create(navStyleIndex, night);
    }

    private void applyNavStyle() {
        if (bottomNav == null) return;
        LiquidGlassStyle style = currentLiquidStyle();
        bottomNav.setGlassStyle(style);
        applyNavItemTints();
        bottomNav.invalidate();
    }

    /** 导航项配色：选中项用强调色（蓝），未选中项用前景色并降到 62% 透明度（对应玄戒工具箱底栏） */
    private void applyNavItemTints() {
        if (bottomNav != null) bottomNav.refreshTints();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 读取当前安装包的 versionName，取不到时回退到与构建配置同步的兜底版本 */
    private String appVersionName() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (v != null && !v.trim().isEmpty()) return v.trim();
        } catch (Exception ignored) {
        }
        return PlanImporter.CURRENT_APP_VERSION;
    }

    /** 页面滚动、布局变化或转场逐帧触发：立即重绘导航栏以实时渲染背景玻璃 */
    private void invalidateNavGlass() {
        if (bottomNav != null) bottomNav.invalidate();
    }

    private void selectTab(int index) {
        View[] pages = {pageHome, pageTools, pageSettings, pageAbout};
        if (index == currentTab) return;
        if (netdiskPopup != null) netdiskPopup.dismiss(false);
        if (planNetdiskPopup != null) planNetdiskPopup.dismiss(false);
        int prev = currentTab;
        currentTab = index;
        if (bottomNav != null) bottomNav.setSelectedIndex(index);
        applyNavItemTints();
        if (pageAnimator != null) {
            ValueAnimator running = pageAnimator;
            pageAnimator = null;
            running.cancel();
        }
        // 清理与本次切换无关的页面；使用 INVISIBLE 保留已测量布局，之后切换无需重新 measure/layout
        for (int i = 0; i < pages.length; i++) {
            if (i == index || i == prev) continue;
            View p = pages[i];
            p.setVisibility(View.INVISIBLE);
            p.setAlpha(1f);
            p.setTranslationX(0f);
            p.setTranslationY(0f);
        }
        final View target = pages[index];
        target.setTranslationY(0f);
        target.setTranslationX(0f);
        if (!MotionConfig.pageMotionEnabled) {
            for (int i = 0; i < pages.length; i++) {
                View p = pages[i];
                p.setVisibility(i == index ? View.VISIBLE : View.INVISIBLE);
                p.setAlpha(1f);
                p.setTranslationX(0f);
                p.setTranslationY(0f);
                applyMotionBlur(p, 0f);
            }
            if (index == 0) updatePermissionCard();
            if (index == 3) populateDeviceInfo();
            invalidateNavGlass();
            return;
        }
        // 模仿 HyperLight 页面转场：整页并排横向滑动（旧页向反方向滑出）+ 速度驱动运动模糊 + 轻微阻尼回弹；
        // 全部在 UI 线程逐帧更新，并同步刷新玻璃背景快照，避免动画结束时跳变闪烁。
        final View old = (prev >= 0 && prev < pages.length) ? pages[prev] : null;
        if (old != null) {
            old.setVisibility(View.VISIBLE);
            old.setAlpha(1f);
            old.setTranslationX(0f);
            old.setTranslationY(0f);
        }
        final float dir = old == null ? 1f : (index > prev ? 1f : -1f);
        final float density = getResources().getDisplayMetrics().density;
        final float slideW = Math.max(contentRoot != null ? contentRoot.getWidth() : 0,
                getResources().getDisplayMetrics().widthPixels);
        final float inFrom = old == null ? dp(24) : slideW * dir;
        final float outTo = old == null ? 0f : -slideW * dir;
        target.setVisibility(View.VISIBLE);
        target.setAlpha(1f);
        target.setTranslationX(inFrom);
        final long duration = old == null ? 320L : 420L;
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(duration);
        anim.setInterpolator(new OvershootInterpolator(old == null ? 0.45f : 0.55f));
        final float[] st = {inFrom, 0f, 0f}; // 上一帧位移、平滑后模糊半径(px)、上一帧时间(ns)
        final float[] targetBlurApplied = {Float.NaN};
        final float[] oldBlurApplied = {Float.NaN};
        final int[] slowFrames = {0};
        final boolean[] blurAllowed = {true};
        anim.addUpdateListener(a -> {
            long now = System.nanoTime();
            float t = (float) a.getAnimatedValue();
            float tx = inFrom * (1f - t);
            float dt = st[2] == 0f ? 0.016f : Math.max(0.004f, (now - st[2]) * 1e-9f);
            if (st[2] != 0f) {
                // 连续掉帧时关闭整页模糊，把 GPU 让给页面滑动本身
                if (dt > 0.026f) {
                    if (++slowFrames[0] >= 2) blurAllowed[0] = false;
                } else if (slowFrames[0] > 0) {
                    slowFrames[0]--;
                }
            }
            float speedDp = Math.abs(tx - st[0]) / density / dt;
            float blurTarget = blurAllowed[0]
                    ? Math.min(MOTION_BLUR_MAX_DP, speedDp * MOTION_BLUR_FACTOR) * density : 0f;
            float blur = st[1] + (blurTarget - st[1]) * 0.55f;
            if (blur < 0.35f) blur = 0f;
            st[0] = tx;
            st[1] = blur;
            st[2] = now;
            target.setTranslationX(tx);
            applyMotionBlurQuantized(target, blur, targetBlurApplied);
            if (old != null) {
                old.setTranslationX(outTo * t);
                applyMotionBlurQuantized(old, blur, oldBlurApplied);
            }
            invalidateNavGlass();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationCancel(Animator a) {
                applyMotionBlur(target, 0f);
                if (old != null) applyMotionBlur(old, 0f);
            }

            @Override
            public void onAnimationEnd(Animator a) {
                if (pageAnimator == a) pageAnimator = null;
                if (currentTab != index) return;
                target.setAlpha(1f);
                target.setTranslationX(0f);
                applyMotionBlur(target, 0f);
                if (old != null) {
                    old.setVisibility(View.INVISIBLE);
                    old.setAlpha(1f);
                    old.setTranslationX(0f);
                    applyMotionBlur(old, 0f);
                }
                invalidateNavGlass();
            }
        });
        pageAnimator = anim;
        anim.start();
        if (index == 0) updatePermissionCard();
        if (index == 3) populateDeviceInfo();
        invalidateNavGlass();
    }

    // ==================== 页面转场运动模糊 ====================

    /** 单帧水平运动模糊强度：限制最大模糊半径并随帧速度变化（API 31+ 生效，更低版本仅滑动） */
    private static final float MOTION_BLUR_MAX_DP = 6.0f;
    private static final float MOTION_BLUR_FACTOR = 0.0038f;

    /** 仅在模糊半径变化明显时重建 RenderEffect，减少逐帧分配与无效重设 */
    private void applyMotionBlurQuantized(View v, float radiusPx, float[] applied) {
        if (v == null) return;
        if (radiusPx <= 0.35f) {
            if (!Float.isNaN(applied[0])) {
                applyMotionBlur(v, 0f);
                applied[0] = Float.NaN;
            }
        } else if (Float.isNaN(applied[0]) || Math.abs(applied[0] - radiusPx) >= 0.75f) {
            applyMotionBlur(v, radiusPx);
            applied[0] = radiusPx;
        }
    }

    private void applyMotionBlur(View v, float radiusPx) {
        if (v == null || Build.VERSION.SDK_INT < 31) return;
        try {
            applyMotionBlurApi31(v, radiusPx);
        } catch (Throwable ignored) {
            try {
                clearMotionBlurApi31(v);
            } catch (Throwable ignored2) {
            }
        }
    }

    @android.annotation.TargetApi(31)
    private static void applyMotionBlurApi31(View v, float radiusPx) {
        if (radiusPx <= 0.35f) {
            v.setRenderEffect(null);
        } else {
            v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    radiusPx, 0.01f, android.graphics.Shader.TileMode.CLAMP));
        }
    }

    @android.annotation.TargetApi(31)
    private static void clearMotionBlurApi31(View v) {
        v.setRenderEffect(null);
    }

    // ==================== 主页：权限状态卡片 ====================

    private void checkPrivilegeAsync(boolean force) {
        if (!force && privilegeChecked) {
            updatePermissionCard();
            return;
        }
        privilegeChecked = true;
        if (PrivilegedIO.isReady()) {
            onPrivilegeReadyForAutoScan();
            return;
        }
        new Thread(() -> {
            boolean ok = PrivilegedIO.enableRoot() || PrivilegedIO.enableShizuku();
            if (PrivilegedIO.mode == PrivilegedIO.MODE_SHIZUKU) {
                PrivilegedIO.detectShizukuIdentity();
            }
            if (ok) PrivilegedIO.resolveZlShared();
            uiHandler.post(() -> {
                if (ok) {
                    log(OK, "✓ 检测到 " + PrivilegedIO.modeLabel());
                    onPrivilegeReadyForAutoScan();
                } else {
                    updatePermissionCard();
                }
            });
        }, "privilege-check").start();
    }

    /** Shizuku 就绪后：后台探测运行身份与 ZL 共有目录，再启动后台扫描并刷新权限卡片 */
    private void finishShizukuReady() {
        new Thread(() -> {
            PrivilegedIO.detectShizukuIdentity();
            PrivilegedIO.resolveZlShared();
            uiHandler.post(this::onPrivilegeReadyForAutoScan);
        }, "shizuku-ready").start();
    }

    private void updatePermissionCard() {
        boolean root = PrivilegedIO.mode == PrivilegedIO.MODE_ROOT;
        boolean shizuku = PrivilegedIO.mode == PrivilegedIO.MODE_SHIZUKU && PrivilegedIO.isReady();
        boolean shizukuRoot = shizuku && PrivilegedIO.isShizukuRoot();
        int state = root ? 1 : (shizuku ? (shizukuRoot ? 3 : 2) : 0);
        if (state == permCardState) return;
        permCardState = state;
        if (root || shizuku) {
            statusCard.setBackgroundResource(R.drawable.bg_status_ok);
            statusTitle.setText(root ? R.string.perm_root : R.string.perm_shizuku);
            if (root) {
                statusSub.setText("权限已就绪 · Root 身份可访问启动器私有与共有目录");
            } else if (shizukuRoot) {
                statusSub.setText("权限已就绪 · Shizuku 已具备 Root 级访问能力");
            } else {
                statusSub.setText("权限已就绪 · Shizuku 可直接访问启动器私有与共有目录");
            }
            statusBottom.setText(R.string.app_name);
            statusIcon.setImageResource(R.drawable.ic_check_circle);
            statusIcon.setColorFilter(getColor(R.color.status_ok_accent));
            permBtnRow.setVisibility(View.GONE);
        } else {
            statusCard.setBackgroundResource(R.drawable.bg_status_bad);
            statusTitle.setText(R.string.perm_denied);
            statusSub.setText("请先获取 Root 或 Shizuku 权限");
            statusBottom.setText(R.string.app_name);
            statusIcon.setImageResource(R.drawable.ic_alert_circle);
            statusIcon.setColorFilter(getColor(R.color.status_bad_accent));
            permBtnRow.setVisibility(View.VISIBLE);
        }
        invalidateNavGlass();
    }

    private void requestRoot() {
        rootPermBtn.setEnabled(false);
        shizukuPermBtn.setEnabled(false);
        new Thread(() -> {
            boolean ok = PrivilegedIO.enableRoot();
            uiHandler.post(() -> {
                rootPermBtn.setEnabled(true);
                shizukuPermBtn.setEnabled(true);
                if (ok) {
                    log(OK, "✓ 已获取 Root 权限（已跳过 Shizuku 授权）");
                    Toast.makeText(this, "已获取 Root 权限", Toast.LENGTH_SHORT).show();
                    onPrivilegeReadyForAutoScan();
                } else {
                    log(WARN, "未检测到可用 Root 权限，请尝试获取 Shizuku 权限");
                    Toast.makeText(this, "未检测到 Root 权限，请尝试获取 Shizuku 权限", Toast.LENGTH_LONG).show();
                    updatePermissionCard();
                }
            });
        }, "root-request").start();
    }

    private void requestShizuku() {
        if (PrivilegedIO.mode == PrivilegedIO.MODE_ROOT) {
            Toast.makeText(this, "已使用 Root 权限，无需 Shizuku", Toast.LENGTH_SHORT).show();
            updatePermissionCard();
            return;
        }
        if (PrivilegedIO.enableShizuku()) {
            log(OK, "✓ Shizuku 已授权");
            finishShizukuReady();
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
            Toast.makeText(this, "请在 Shizuku 中允许授权", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            log(ERR, "无法请求 Shizuku 权限：Shizuku 服务未运行，请先启动 Shizuku");
            Toast.makeText(this, "无法请求 Shizuku 权限，请先启动 Shizuku", Toast.LENGTH_LONG).show();
        }
    }

    private void populateDeviceInfo() {
        String name = "";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                name = Settings.Global.getString(getContentResolver(), Settings.Global.DEVICE_NAME);
            }
        } catch (Throwable ignored) {
        }
        if (name == null || name.trim().isEmpty()) {
            name = Build.MANUFACTURER + " " + Build.MODEL;
        }
        setTextIfChanged(deviceNameText, name);
        setTextIfChanged(deviceModelText, Build.MODEL);

        String os = getProp("ro.mi.os.version.incremental");
        if (os == null || os.trim().isEmpty()) os = getProp("ro.miui.ui.version.name");
        String osLabel;
        if (os != null && !os.trim().isEmpty()) {
            String brand = getProp("ro.product.marketname");
            boolean xiaomi = Build.MANUFACTURER != null
                    && Build.MANUFACTURER.toLowerCase(Locale.ROOT).contains("xiaomi");
            osLabel = (xiaomi ? "HyperOS " : "系统 ") + os.trim();
        } else {
            osLabel = Build.DISPLAY;
        }
        setTextIfChanged(deviceOsText, osLabel);
        setTextIfChanged(deviceAndroidText, "Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
        invalidateNavGlass();
    }

    private static void setTextIfChanged(TextView tv, CharSequence text) {
        if (tv == null) return;
        CharSequence cur = tv.getText();
        if (cur != null && cur.toString().equals(text.toString())) return;
        tv.setText(text);
    }

    private static String getProp(String key) {
        try {
            Class<?> clazz = Class.forName("android.os.SystemProperties");
            Object v = clazz.getMethod("get", String.class).invoke(null, key);
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable t) {
            return "";
        }
    }

    private void syncPlanToUi() {
        Plan.Settings s = plan.settings;
        backupSwitch.setChecked(s.backup);
        overwriteSwitch.setChecked(s.overwriteConfigs);
        autoFixSwitch.setChecked(s.autoFixConflicts);
        if (cfApiKeyEdit != null) cfApiKeyEdit.setText(CursePackStore.readApiKey(this));
    }

    private void saveSettingsToPlan() {
        Plan.Settings s = plan.settings;
        s.backup = backupSwitch.isChecked();
        s.overwriteConfigs = overwriteSwitch.isChecked();
        s.autoFixConflicts = autoFixSwitch.isChecked();
        if (cfApiKeyEdit != null) {
            CursePackStore.saveApiKey(this, cfApiKeyEdit.getText().toString().trim());
        }
        Plan.save(this, plan);
    }

    private void refreshPlanSummary() {
        if (plan.settings.cursePack || CursePackStore.exists(this)) {
            currentPlanText.setText("当前方案: " + plan.name
                    + " · CurseForge 整合包模式 · 点击「开始优化」下载模组并释放 overrides");
        } else if (plan.mods.isEmpty() && plan.configs.isEmpty() && plan.conflicts.isEmpty()) {
            currentPlanText.setText("当前未导入优化方案 · 请先点击上方「下载优化方案」获取方案压缩包，再到「优化方案配置」中导入 zip");
        } else {
            currentPlanText.setText("当前方案: " + plan.name + "  ·  模组 " + plan.mods.size()
                    + " 条 / 配置 " + plan.configs.size() + " 条 / 冲突 " + plan.conflicts.size() + " 条");
        }
        invalidateNavGlass();
    }

    private Set<String> readModules() {
        // 优化模块勾选区已移除；所有模块默认启用，具体生效规则由方案 JSON 自主配置
        return new HashSet<>(Arrays.asList(Plan.MODULE_KEYS));
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_INSTANCES) {
            if (res == RESULT_OK && data != null) {
                ArrayList<String> paths = data.getStringArrayListExtra("instance_paths");
                ArrayList<String> names = data.getStringArrayListExtra("instance_names");
                if (paths != null && !paths.isEmpty()) {
                    launcherPaths.clear();
                    launcherNames.clear();
                    launcherPaths.addAll(paths);
                    if (names != null) launcherNames.addAll(names);
                    selectedUri = null;
                                String title = launcherNames.isEmpty() ? new File(paths.get(0)).getName() : launcherNames.get(0);
                    String show = launcherPaths.size() == 1 ? "[启动器实例] " + title
                            : "[启动器实例] 已选中 " + launcherPaths.size() + " 个：" + title + " 等";
                    pathText.setText(show);
                    pathText.setTextColor(getColor(R.color.text_main));
                    selectTab(1);
                    log(OK, "✓ 已选中 " + launcherPaths.size() + " 个启动器实例，请点击「开始优化」执行安装/释放");
                    Toast.makeText(this, "已选中实例，请点击「开始优化」执行", Toast.LENGTH_SHORT).show();
                }
            }
            return;
        }
        if (req == REQ_AI_SHARE) {
            if (res == RESULT_OK && data != null) handleAiShareLog(data);
            return;
        }
        if (req == REQ_PLAN) {
            plan = Plan.load(this);
            syncPlanToUi();
            refreshPlanSummary();
            log(OK, "✓ 已应用方案: " + plan.name + "（模组 " + plan.mods.size()
                    + " / 配置 " + plan.configs.size() + " / 冲突 " + plan.conflicts.size() + "）");
            return;
        }
        if (res != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        selectedUri = uri;
        launcherPaths.clear();
        launcherNames.clear();
        runTask("载入整合包", () -> {
            String name = ZipHelper.loadToWorkDir(this, uri, workDir);
            uiHandler.post(() -> {
                pathText.setText((req == REQ_TREE ? "📁 " : "📦 ") + name);
                pathText.setTextColor(getColor(R.color.text_main));
            });
            OptimizerEngine.DetectionResult d = OptimizerEngine.detect(workDir);
            log(OK, "✓ 已载入: " + name);
            log(INFO, "识别: MC " + d.mcVersion + " / " + d.loader
                    + " · MOD " + d.modCount + " 个 · 配置 " + d.configCount + " 个");
        });
    }

    private boolean requirePack() {
        if (selectedUri == null) {
            log(WARN, "请先选择整合包文件夹或压缩包");
            return false;
        }
        return true;
    }

    private void doOptimize() {
        if (!launcherPaths.isEmpty()) {
            doOptimizeLauncherInstances();
            return;
        }
        if (!requirePack()) return;
        if (isCursePackMode()) {
            installCursePackToPack();
            return;
        }
        if (!plan.settings.unpackOnly && plan.mods.isEmpty() && plan.configs.isEmpty() && plan.conflicts.isEmpty()) {
            log(WARN, "当前未导入优化方案，请先下载方案压缩包并在「优化方案配置」中导入");
            return;
        }
        saveSettingsToPlan();
        // 清单型方案：直接把方案 zip 内文件解压覆盖到目标目录
        if (plan.settings.unpackOnly) {
            unpackPlanToWorkDir();
            return;
        }
        OptimizerEngine.Result r = OptimizerEngine.optimize(
                workDir, plan, readModules(), externalFilesDir, this);
        if (!r.success) return;
        Set<String> changed = new HashSet<>(r.changedFiles);
        Set<String> removed = new HashSet<>();
        releasePlanFiles(changed, removed);
        writeBack(changed, "优化完成", removed);
    }

    /** 清单型方案：直接把方案 zip 中全部文件解压覆盖到目标目录（实例根目录或整合包 overrides/） */
    private void unpackPlanToWorkDir() {
        if (!PlanPackage.exists(this)) {
            log(WARN, "未找到已导入的方案压缩包，请到「优化方案配置」中重新导入方案 zip");
            return;
        }
        Set<String> changed = new HashSet<>();
        Set<String> removed = new HashSet<>();
        releasePlanFiles(changed, removed);
        if (changed.isEmpty() && removed.isEmpty()) {
            log(WARN, "方案压缩包内没有可释放的文件");
            return;
        }
        try {
            OptimizerEngine.DetectionResult d = OptimizerEngine.detect(workDir);
            OptimizerEngine.diagnose(workDir, plan, d, this);
        } catch (Throwable ignored) {
        }
        writeBack(changed, "优化完成", removed);
    }

    /** 在功能页处理扫描页选中的启动器实例：把方案 zip 内全部文件解压到实例目录覆盖同名文件后写回 */
    private void doOptimizeLauncherInstances() {
        if (!PrivilegedIO.isReady()) {
            log(WARN, "未获取 Root 或 Shizuku 权限，无法访问启动器实例目录");
            return;
        }
        if (launcherPaths.isEmpty()) {
            log(WARN, "未选中任何启动器实例，请先到「扫描启动器整合包」中选中实例");
            return;
        }
        plan = Plan.load(this);
        if (isCursePackMode()) {
            installCursePackToInstances();
            return;
        }
        if (plan.mods.isEmpty() && plan.configs.isEmpty() && plan.conflicts.isEmpty()) {
            log(WARN, "当前未导入优化方案，请先下载方案压缩包并在「优化方案配置」中导入");
            return;
        }
        boolean unpackOnly = plan.settings.unpackOnly;
        if (unpackOnly && !PlanPackage.exists(this)) {
            log(WARN, "未找到已导入的方案压缩包，请到「优化方案配置」中重新导入方案 zip");
            return;
        }
        Set<String> allModules = new HashSet<>(Arrays.asList(Plan.MODULE_KEYS));
        File workRoot = new File(getCacheDir(), "instances");
        int ok = 0, fail = 0;
        int idx = 0;
        Set<String> processedPaths = new HashSet<>();
        for (int i = 0; i < launcherPaths.size(); i++) {
            String path = launcherPaths.get(i);
            if (!processedPaths.add(path)) {
                log(WARN, "跳过重复实例目录: " + path + "（多个未隔离版本共用 .minecraft 根目录）");
                continue;
            }
            String name = i < launcherNames.size() ? launcherNames.get(i) : new File(path).getName();
            log(INFO, "▶ 开始处理: " + name + " (" + path + ")");
            try {
                File local = new File(workRoot, "work_" + (idx++));
                ZipHelper.deleteRecursive(local);
                PrivilegedIO.copyDirToLocal(path, local);
                Set<String> changed = new HashSet<>();
                Set<String> removed = new HashSet<>();
                if (unpackOnly) {
                    Set<String> released = PlanPackage.releaseToWorkDir(this, local, "", this, removed);
                    changed.addAll(released);
                    log(OK, "✓ 已解压方案压缩包内 " + released.size()
                            + " 个文件到实例目录（同名文件已替换）");
                } else {
                    OptimizerEngine.Result r = OptimizerEngine.optimize(
                            local, plan, allModules, externalFilesDir, this);
                    if (!r.success) {
                        fail++;
                        log(ERR, "✗ 处理失败: " + name + " · " + r.message);
                        continue;
                    }
                    changed.addAll(r.changedFiles);
                    if (PlanPackage.exists(this)) {
                        Set<String> released = PlanPackage.releaseToWorkDir(this, local, "", this, removed);
                        changed.addAll(released);
                        log(OK, "✓ 已解压方案压缩包内 " + released.size()
                                + " 个文件到实例目录（同名文件已替换）");
                    } else {
                        log(WARN, "未找到已导入的方案压缩包，跳过文件释放；请重新导入方案 zip");
                    }
                }
                if (changed.isEmpty() && removed.isEmpty()) {
                    log(WARN, "方案压缩包内没有可释放的文件: " + name);
                    continue;
                }
                if (!removed.isEmpty()) {
                    PrivilegedIO.removeRemoteFiles(path, removed);
                    log(OK, "✓ 已清理被禁用模组的原文件 " + removed.size() + " 个");
                }
                PrivilegedIO.syncFilesToRemote(local, path, changed);
                ok++;
                log(OK, "✓ 已写回实例: " + name + "（变更 " + changed.size() + " 个文件）");
            } catch (Throwable t) {
                fail++;
                log(ERR, "✗ 处理失败: " + name + " · " + t.getMessage());
            }
        }
        log(OK, "=== 启动器实例释放完成：成功 " + ok + " / 失败 " + fail + " ===");
    }

    private boolean isCursePackMode() {
        return plan != null && (plan.settings.cursePack || CursePackStore.exists(this));
    }

    /** 解析 manifest 并通过 CurseForge API 下载附加文件到私有目录；失败时返回 null */
    private CurseForgeInstaller.PreparedPack prepareCursePack() {
        if (!CursePackStore.exists(this)) {
            log(WARN, "未找到已导入的 CurseForge 整合包，请在「优化方案配置」中重新导入方案 zip");
            return null;
        }
        String apiKey = CursePackStore.readApiKey(this);
        try {
            return CurseForgeInstaller.prepare(this, CursePackStore.zipFile(this), apiKey, this::log);
        } catch (Throwable t) {
            String m = t.getMessage();
            log(ERR, "✗ CurseForge 整合包处理失败: " + (m == null ? t.getClass().getSimpleName() : m));
            return null;
        }
    }

    /** 开始优化：把 CurseForge 整合包的 overrides 与下载的模组 / 资源包 / 光影安装到所选启动器实例 */
    private void installCursePackToInstances() {
        CurseForgeInstaller.PreparedPack pack = prepareCursePack();
        if (pack == null) return;
        File workRoot = new File(getCacheDir(), "cf_install");
        ZipHelper.deleteRecursive(workRoot);
        workRoot.mkdirs();
        int ok = 0, fail = 0, idx = 0;
        Set<String> processedPaths = new HashSet<>();
        for (int i = 0; i < launcherPaths.size(); i++) {
            String path = launcherPaths.get(i);
            if (!processedPaths.add(path)) {
                log(WARN, "跳过重复实例目录: " + path + "（多个未隔离版本共用 .minecraft 根目录）");
                continue;
            }
            String name = i < launcherNames.size() ? launcherNames.get(i) : new File(path).getName();
            log(INFO, "▶ 安装整合包到实例: " + name + " (" + path + ")");
            try {
                File local = new File(workRoot, "work_" + (idx++));
                ZipHelper.deleteRecursive(local);
                Set<String> changed = new HashSet<>();
                Set<String> removed = new HashSet<>();
                CurseForgeInstaller.stageInto(pack, local, changed, this::log);
                DisabledMods.Result dj = DisabledMods.applyForCurse(
                        this, local, CursePackStore.zipFile(this), this);
                for (DisabledMods.Rename rn : dj.renames) {
                    changed.add(rn.newRel);
                    removed.add(rn.oldRel);
                }
                if (changed.isEmpty() && removed.isEmpty()) {
                    log(WARN, "没有可写入实例的文件: " + name);
                    fail++;
                    continue;
                }
                if (!removed.isEmpty()) {
                    PrivilegedIO.removeRemoteFiles(path, removed);
                    log(OK, "✓ 已清理被禁用模组的原文件 " + removed.size() + " 个");
                }
                PrivilegedIO.syncFilesToRemote(local, path, changed);
                ok++;
                log(OK, "✓ 已安装到实例: " + name + "（写入 " + changed.size() + " 个文件）");
            } catch (Throwable t) {
                fail++;
                String m = t.getMessage();
                log(ERR, "✗ 安装失败: " + name + " · " + (m == null ? t.getClass().getSimpleName() : m));
            }
        }
        log(OK, "=== CurseForge 整合包安装完成：成功 " + ok + " / 失败 " + fail + " ===");
    }

    /** 开始优化：目标为已载入的整合包目录/zip 时，同样按 CurseForge 流程释放 overrides 与模组 */
    private void installCursePackToPack() {
        CurseForgeInstaller.PreparedPack pack = prepareCursePack();
        if (pack == null) return;
        try {
            Set<String> changed = new HashSet<>();
            Set<String> removed = new HashSet<>();
            CurseForgeInstaller.stageInto(pack, workDir, changed, this::log);
            DisabledMods.Result dj = DisabledMods.applyForCurse(
                    this, workDir, CursePackStore.zipFile(this), this);
            for (DisabledMods.Rename rn : dj.renames) {
                changed.add(rn.newRel);
                removed.add(rn.oldRel);
            }
            if (changed.isEmpty() && removed.isEmpty()) {
                log(WARN, "没有可写入整合包的文件");
                return;
            }
            writeBack(changed, "整合包安装", removed);
        } catch (Throwable t) {
            String m = t.getMessage();
            log(ERR, "✗ 写入整合包失败: " + (m == null ? t.getClass().getSimpleName() : m));
        }
    }

    private boolean isSelectedPackZip() {
        if (selectedUri == null) return false;
        String nm = ZipHelper.displayName(this, selectedUri).toLowerCase(Locale.ROOT);
        return nm.endsWith(".zip") || nm.endsWith(".mrpack");
    }

    /** 将导入的方案 zip 内全部文件解压到目标：实例目录释放到根目录，整合包 zip 释放到 overrides/，重复文件直接替换 */
    private void releasePlanFiles(Set<String> changed, Set<String> removed) {
        if (!PlanPackage.exists(this)) {
            log(WARN, "未找到已导入的方案压缩包，跳过文件释放；请在「优化方案配置」中重新导入方案 zip");
            return;
        }
        boolean packZip = isSelectedPackZip();
        String prefix = packZip ? "overrides/" : "";
        try {
            if (packZip) ZipHelper.deleteRecursive(new File(workDir, "overrides"));
            Set<String> released = PlanPackage.releaseToWorkDir(this, workDir, prefix, this, removed);
            changed.addAll(released);
            if (packZip) {
                log(OK, "✓ 已解压方案压缩包内 " + released.size()
                        + " 个文件到整合包 overrides/ 文件夹（同名文件已替换）");
            } else {
                log(OK, "✓ 已解压方案压缩包内 " + released.size()
                        + " 个文件到实例目录（同名文件已替换）");
            }
        } catch (Exception e) {
            log(ERR, "✗ 解压方案压缩包文件失败: " + e.getMessage());
        }
    }

    private void doFixConflicts() {
        if (!requirePack()) return;
        Set<String> changed = OptimizerEngine.fixConflicts(workDir, plan, this);
        if (!changed.isEmpty()) writeBack(changed, "冲突处理");
    }

    private void doRestore() {
        File[] backups = new File(externalFilesDir, "backups").listFiles();
        if (backups == null || backups.length == 0) {
            log(WARN, "未找到备份，请先执行一次带自动备份的优化");
            return;
        }
        File latest = null;
        for (File f : backups) {
            if (f.isFile() && f.getName().endsWith(".zip")
                    && (latest == null || f.lastModified() > latest.lastModified())) latest = f;
        }
        if (latest == null) {
            log(WARN, "未找到备份文件");
            return;
        }
        try {
            Set<String> changed = OptimizerEngine.restore(workDir, latest, this);
            if (selectedUri != null
                    && !ZipHelper.displayName(this, selectedUri).toLowerCase(Locale.ROOT).endsWith(".zip")) {
                ZipHelper.writeBackToTree(this, selectedUri, workDir, changed);
                log(OK, "✓ 已恢复备份并写回原目录");
            }
        } catch (Exception e) {
            log(ERR, "恢复失败: " + e.getMessage());
        }
    }

    private void writeBack(Set<String> changed, String label) {
        writeBack(changed, label, new HashSet<>());
    }

    private void writeBack(Set<String> changed, String label, Set<String> removed) {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(new Date());
        if (selectedUri == null) return;
        try {
            String nm = ZipHelper.displayName(this, selectedUri).toLowerCase(Locale.ROOT);
            if (nm.endsWith(".zip") || nm.endsWith(".mrpack")) {
                File out = new File(externalFilesDir, "exports/整合包优化" + label + "_" + stamp + ".zip");
                ZipHelper.zipDir(workDir, out, null);
                log(OK, "✓ 已导出整合包: " + out.getAbsolutePath());
            } else {
                if (removed != null && !removed.isEmpty()) {
                    ZipHelper.deleteFromTree(this, selectedUri, removed);
                }
                ZipHelper.writeBackToTree(this, selectedUri, workDir, changed);
                log(OK, "✓ 已写回原目录，变更 " + changed.size() + " 个文件"
                        + (removed != null && !removed.isEmpty() ? "（清理旧文件 " + removed.size() + " 个）" : ""));
            }
        } catch (Exception e) {
            log(ERR, "写回失败: " + e.getMessage());
            log(WARN, "优化结果保留在应用工作目录，可检查目录授权后重试。");
        }
    }

    private File exportLogFile() {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(new Date());
        File out = new File(externalFilesDir, "exports/优化日志_" + stamp + ".txt");
        try {
            File p = out.getParentFile();
            if (p != null) p.mkdirs();
            try (OutputStream os = new FileOutputStream(out)) {
                os.write(logBuilder.toString().getBytes("UTF-8"));
            }
        } catch (Exception e) {
            log(ERR, "日志保存失败: " + e.getMessage());
            return null;
        }
        return out;
    }

    private void shareLog(boolean share) {
        File f = exportLogFile();
        if (f == null) return;
        if (!share) {
            Toast.makeText(this, "日志已保存: " + f.getName(), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, "整合包优化助手日志");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "分享优化日志"));
        } catch (Exception e) {
            Toast.makeText(this, "分享失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /** AI 分享日志：优先检索 crash-reports，其次 logs，上传 mclo.gs 后把链接复制到剪贴板 */
    private static final java.util.regex.Pattern AI_TOKEN_PATTERN =
            java.util.regex.Pattern.compile("--accessToken(?:\\s+|\\s*=\\s*)\\S+");
    private static final int AI_SHARE_LOG_BYTES = 480 * 1024;

    /** 对齐 FCL LogSharingUtils：脱敏 --accessToken 后的令牌 */
    private String maskSecrets(String s) {
        if (s == null) return "";
        return AI_TOKEN_PATTERN.matcher(s).replaceAll("--accessToken ***");
    }

    private static final class ShareLog {
        final String path;
        final String label;
        final boolean tail;

        ShareLog(String path, String label, boolean tail) {
            this.path = path;
            this.label = label;
            this.tail = tail;
        }
    }

    private void handleAiShareLog(Intent data) {
        ArrayList<String> paths = data.getStringArrayListExtra("instance_paths");
        if (paths == null || paths.isEmpty()) return;
        final ArrayList<String> names = data.getStringArrayListExtra("instance_names");
        Toast.makeText(this, R.string.ai_share_uploading, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            ArrayList<String> links = new ArrayList<>();
            int missing = 0;
            int failed = 0;
            String lastError = "";
            for (int i = 0; i < paths.size(); i++) {
                String runPath = paths.get(i);
                String name = extraAt(names, i, new File(runPath).getName());
                ShareLog chosen = null;
                String content = "";
                for (ShareLog cand : shareLogCandidates(runPath)) {
                    String txt = readShareLogContent(cand);
                    if (!txt.isEmpty()) {
                        chosen = cand;
                        content = txt;
                        break;
                    }
                }
                if (chosen == null) {
                    missing++;
                    continue;
                }
                try {
                    MclogsUploader.Result res = MclogsUploader.upload(content);
                    links.add(paths.size() == 1 ? res.url
                            : name + "（" + chosen.label + "）: " + res.url);
                } catch (Throwable t) {
                    failed++;
                    String m = t.getMessage();
                    lastError = (m == null || m.trim().isEmpty())
                            ? t.getClass().getSimpleName() : m.trim();
                }
            }
            final String linkText = String.join("\n", links);
            final int missCount = missing;
            final int failCount = failed;
            final String errorText = lastError;
            uiHandler.post(() -> {
                if (isFinishing()) return;
                if (linkText.isEmpty()) {
                    String msg = failCount > 0
                            ? getString(R.string.ai_share_upload_failed, errorText)
                            : getString(R.string.ai_share_no_log);
                    log(ERR, "✗ AI 分享日志失败：" + msg);
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                    return;
                }
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("mclo.gs 日志链接", linkText));
                    }
                } catch (Throwable ignored) {
                }
                log(OK, "✓ 已上传 mclo.gs 并将链接复制到剪贴板：" + linkText.replace("\n", " | "));
                if (missCount > 0 || failCount > 0) {
                    Toast.makeText(this, R.string.ai_share_partial, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, R.string.ai_share_uploaded, Toast.LENGTH_LONG).show();
                }
                Intent web = new Intent(this, WebViewActivity.class);
                web.putExtra(WebViewActivity.EXTRA_URL, getString(R.string.ai_share_workbuddy_url));
                web.putExtra(WebViewActivity.EXTRA_TITLE, "WorkBuddy");
                startActivity(web);
            });
        }, "ai-share-log").start();
    }

    /** 按优先级收集候选日志：crash-reports 最新文件 → logs 常用日志 → logs 最新文件 */
    private List<ShareLog> shareLogCandidates(String runPath) {
        List<ShareLog> out = new ArrayList<>();
        if (!PrivilegedIO.isReady() || runPath == null || runPath.isEmpty()) return out;
        String crashDir = runPath + "/crash-reports";
        String crashName = PrivilegedIO.latestFile(crashDir);
        if (!crashName.isEmpty()) {
            out.add(new ShareLog(crashDir + "/" + crashName,
                    "crash-reports/" + crashName, false));
        }
        String logsDir = runPath + "/logs";
        String[] preferred = {"latest.log", "debug.log", "fml-client-latest.log"};
        for (String n : preferred) {
            String p = logsDir + "/" + n;
            if (PrivilegedIO.exists(p)) out.add(new ShareLog(p, "logs/" + n, true));
        }
        String newest = PrivilegedIO.latestFile(logsDir);
        if (!newest.isEmpty()) {
            String p = logsDir + "/" + newest;
            boolean duplicated = false;
            for (ShareLog s : out) {
                if (s.path.equals(p)) {
                    duplicated = true;
                    break;
                }
            }
            if (!duplicated) out.add(new ShareLog(p, "logs/" + newest, true));
        }
        return out;
    }

    /** 读取候选日志：崩溃报告取前部，logs 取末尾约 480KB，并脱敏 accessToken */
    private String readShareLogContent(ShareLog src) {
        if (!PrivilegedIO.isReady() || src == null) return "";
        try {
            if (PrivilegedIO.isDir(src.path)) return "";
            String t = src.tail
                    ? PrivilegedIO.readTail(src.path, AI_SHARE_LOG_BYTES)
                    : PrivilegedIO.readText(src.path, AI_SHARE_LOG_BYTES);
            if (t == null) return "";
            if (t.startsWith("head:") || t.startsWith("tail:") || t.startsWith("ls:")) return "";
            t = maskSecrets(t.replace("\r\n", "\n").replace('\r', '\n'));
            return t.trim().isEmpty() ? "" : t;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String extraAt(ArrayList<String> arr, int i, String def) {
        return arr != null && i < arr.size() && arr.get(i) != null ? arr.get(i) : def;
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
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
        setButtonsEnabled(false);
        log(INFO, "▶ " + title + "...");
        new Thread(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                log(ERR, "✗ 发生错误: " + t.getMessage());
            } finally {
                busy = false;
                uiHandler.post(() -> setButtonsEnabled(true));
            }
        }, "pack-optimizer-" + title).start();
    }

    private void setButtonsEnabled(boolean enabled) {
        optimizeBtn.setEnabled(enabled);
        scanBtn.setEnabled(enabled);
        restoreBtn.setEnabled(enabled);
        optimizeBtn.setText(enabled ? getString(R.string.start_optimize) : "优化中...");
    }

    @Override
    public void log(int level, String message) {
        uiHandler.post(() -> {
            String line = "[" + new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date()) + "] " + message + "\n";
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
            logText.setText(logBuilder);
            final android.widget.ScrollView sv = findViewById(R.id.logScroll);
            sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
            invalidateNavGlass();
        });
    }

    @Override
    public void progress(int current, int total) {
        // 日志中已输出 [n/N] 进度
    }
}
