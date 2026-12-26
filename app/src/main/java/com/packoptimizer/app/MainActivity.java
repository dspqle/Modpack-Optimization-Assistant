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
import android.provider.Settings;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.qyin.liquidglass.GlassStyle;
import com.qyin.liquidglass.GlassTabs;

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
    private Switch backupSwitch, overwriteSwitch, autoFixSwitch;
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
    private GlassTabs bottomNav;
    /** 导航栏玻璃风格默认值：4 = 海盐薄冰 */
    private static final int DEFAULT_NAV_STYLE = 4;
    private ValueAnimator navOffsetAnimator;
    private float navDragStartRawX, navDragStartRawY;
    private float navTouchSlop;
    private boolean navDragging;
    private Bitmap navBackdropBitmap;
    private Canvas navBackdropCanvas;
    private int navBackdropLeft, navBackdropTop;
    private final Paint navBackdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final int[] navWindowPos = new int[2];
    private final int[] contentWindowPos = new int[2];
    private boolean navBackdropDirty = true;
    private boolean navBackdropCapturePosted = false;
    private ValueAnimator pageAnimator;
    private Spinner navStyleSpinner;
    private int navStyleIndex = 0;
    private static final String UI_PREFS = "pack_optimizer_ui";
    private boolean privilegeChecked = false;
    private int currentTab = -1;
    private final List<String> launcherPaths = new ArrayList<>();
    private final List<String> launcherNames = new ArrayList<>();
    private final List<String> launcherSides = new ArrayList<>();
    private final android.os.Handler uiHandler = new android.os.Handler(Looper.getMainLooper());

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (code, result) -> {
        if (code != REQ_SHIZUKU) return;
        uiHandler.post(() -> {
            if (result == PackageManager.PERMISSION_GRANTED && PrivilegedIO.enableShizuku()) {
                log(OK, "✓ Shizuku 授权成功");
                Toast.makeText(this, "已获取 Shizuku 权限", Toast.LENGTH_SHORT).show();
            } else {
                log(WARN, "✗ Shizuku 授权被拒绝或未安装 Shizuku App");
                Toast.makeText(this, "Shizuku 授权失败，请确认已安装并启动 Shizuku", Toast.LENGTH_LONG).show();
            }
            updatePermissionCard();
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
        if (navStyleIndex < 0 || navStyleIndex >= NavGlassStyles.NAMES.length) {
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
            log(OK, "✓ 高级设置已保存到当前方案");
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
                OptimizerEngine.scan(workDir, plan, readSide(), readModules(), this)));
        optimizeBtn.setOnClickListener(v -> runTask("开始优化", this::doOptimize));
        findViewById(R.id.fixBtn).setOnClickListener(v -> runTask("冲突修复", this::doFixConflicts));
        restoreBtn.setOnClickListener(v -> runTask("恢复备份", this::doRestore));

        findViewById(R.id.clearLogBtn).setOnClickListener(v -> {
            logBuilder.clear();
            logText.setText("");
        });
        findViewById(R.id.exportLogBtn).setOnClickListener(v -> shareLog(false));
        findViewById(R.id.shareLogBtn).setOnClickListener(v -> shareLog(true));

        findViewById(R.id.downloadPlanBtn).setOnClickListener(v -> openUrl(getString(R.string.download_plan_url)));
        findViewById(R.id.officialBtn).setOnClickListener(v -> openUrl("https://b23.tv/wbQIyt2"));
        findViewById(R.id.appUpdateBtn).setOnClickListener(v -> openUrl(getString(R.string.app_update_netdisk_url)));
        findViewById(R.id.refLiquidGlass).setOnClickListener(v -> openUrl(getString(R.string.about_ref_liquid_glass_url)));
        findViewById(R.id.refMiuix).setOnClickListener(v -> openUrl(getString(R.string.about_ref_miuix_url)));
        findViewById(R.id.refVideo).setOnClickListener(v -> openUrl(getString(R.string.about_ref_video_url)));

        log(INFO, "整合包优化助手 v2.4 已就绪 · 自动优化整合包，规则完全自主配置");
        log(INFO, "当前方案: " + plan.name + "（模组规则 " + plan.mods.size()
                + " / 配置规则 " + plan.configs.size() + " / 冲突规则 " + plan.conflicts.size() + "）");
        log(INFO, "选择整合包目录或 .zip 压缩包开始。");
        checkPrivilegeAsync(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!PrivilegedIO.isReady()) checkPrivilegeAsync(true);
        else updatePermissionCard();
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
        // 背景采样：页面内容变化时先离屏拍一份快照；胶囊重绘时只贴这张稳定快照，
        // 不在导航栏绘制回调里递归整页重绘，避免每帧重采样造成闪黑或掉帧。
        bottomNav.setBackdrop(canvas -> {
            Bitmap snap = navBackdropBitmap;
            if (snap == null) return;
            bottomNav.getLocationInWindow(navWindowPos);
            canvas.drawBitmap(snap, navBackdropLeft - navWindowPos[0],
                    navBackdropTop - navWindowPos[1], navBackdropPaint);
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
            GlassTabs.Label label = new GlassTabs.Label(this);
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
        navTouchSlop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        // 长按拖动导航键时，整个导航胶囊向手指方向弹性小幅偏移，松手回弹原位；
        // 拖拽移动到其他栏目位置时立即正常切换页面。
        bottomNav.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelNavOffsetAnimator();
                    navDragStartRawX = e.getRawX();
                    navDragStartRawY = e.getRawY();
                    navDragging = false;
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - navDragStartRawX;
                    float dy = e.getRawY() - navDragStartRawY;
                    applyNavDragOffset(dx, dy);
                    if (!navDragging && Math.hypot(dx, dy) > navTouchSlop) navDragging = true;
                    if (navDragging) {
                        int target = nearestNavItem(e.getRawX());
                        if (target >= 0 && target != currentTab) selectTab(target);
                    }
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    navDragging = false;
                    settleNavOffset();
                    break;
                default:
                    break;
            }
            return false;
        });
        applyNavStyle();
        selectTab(0);
    }

    /** 查找手指横向位置最近的导航栏目（用于拖拽移动过程中切换页面） */
    private int nearestNavItem(float rawX) {
        if (navItems == null) return -1;
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        int[] loc = new int[2];
        for (int i = 0; i < navItems.length; i++) {
            View item = navItems[i];
            if (item == null || item.getWidth() <= 0) continue;
            item.getLocationOnScreen(loc);
            float cx = loc[0] + item.getWidth() * 0.5f;
            float d = Math.abs(rawX - cx);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    /** 拖动导航栏时向手指方向小幅偏移（最大约 7dp，tanh 阻尼逐渐饱和） */
    private void applyNavDragOffset(float dxPx, float dyPx) {
        if (bottomNav == null) return;
        float max = 7f * getResources().getDisplayMetrics().density;
        float tx = max * (float) Math.tanh(dxPx * 0.09f / max);
        float ty = max * (float) Math.tanh(dyPx * 0.09f / max);
        bottomNav.setTranslationX(tx);
        bottomNav.setTranslationY(ty);
    }

    private void cancelNavOffsetAnimator() {
        if (navOffsetAnimator != null) {
            ValueAnimator running = navOffsetAnimator;
            navOffsetAnimator = null;
            running.cancel();
        }
    }

    /** 松手后导航栏带轻微回弹回到原位 */
    private void settleNavOffset() {
        if (bottomNav == null) return;
        final float fromX = bottomNav.getTranslationX();
        final float fromY = bottomNav.getTranslationY();
        cancelNavOffsetAnimator();
        if (Math.abs(fromX) < 0.5f && Math.abs(fromY) < 0.5f) {
            bottomNav.setTranslationX(0f);
            bottomNav.setTranslationY(0f);
            return;
        }
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(300);
        anim.setInterpolator(new OvershootInterpolator(0.85f));
        anim.addUpdateListener(a -> {
            if (bottomNav == null) return;
            float remain = 1f - (float) a.getAnimatedValue();
            bottomNav.setTranslationX(fromX * remain);
            bottomNav.setTranslationY(fromY * remain);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                if (bottomNav != null) {
                    bottomNav.setTranslationX(0f);
                    bottomNav.setTranslationY(0f);
                }
            }
        });
        navOffsetAnimator = anim;
        anim.start();
    }

    /** 应用液态玻璃导航栏风格（8 款预设，随深浅色自动适配前景色） */
    private void applyNavStyle() {
        if (bottomNav == null) return;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        GlassStyle style = NavGlassStyles.create(navStyleIndex, night);
        bottomNav.setGlassStyle(style);
        for (int i = 0; i < navItems.length; i++) {
            if (navIcons[i] != null) navIcons[i].setColorFilter(style.foreground);
            if (navTexts[i] != null) navTexts[i].setTextColor(style.foreground);
            if (navItems[i] != null) navItems[i].setAlpha(i == currentTab ? 1f : 0.62f);
        }
        bottomNav.invalidate();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private final Runnable navBackdropCaptureTask = new Runnable() {
        @Override
        public void run() {
            navBackdropCapturePosted = false;
            if (!navBackdropDirty) return;
            refreshNavBackdropNow();
        }
    };

    /** 标记背景变化，并在下一帧动画阶段（布局/绘制之前）刷新快照，再让胶囊重绘 */
    private void invalidateNavGlass() {
        navBackdropDirty = true;
        if (contentRoot == null || bottomNav == null) return;
        if (!navBackdropCapturePosted) {
            navBackdropCapturePosted = true;
            contentRoot.postOnAnimation(navBackdropCaptureTask);
        }
    }

    /** 立即把当前页面内容离屏绘制为快照（仅在 UI 线程、绘制流程之外调用），并触发胶囊重绘 */
    private void refreshNavBackdropNow() {
        if (bottomNav == null || contentRoot == null) return;
        int nw = bottomNav.getWidth(), nh = bottomNav.getHeight();
        if (nw <= 0 || nh <= 0) return;
        bottomNav.getLocationInWindow(navWindowPos);
        contentRoot.getLocationInWindow(contentWindowPos);
        float density = getResources().getDisplayMetrics().density;
        // 覆盖玻璃折射/高光采样所需范围（与 GlassLens 内部补丁尺寸对应）
        int marginX = (int) Math.ceil(nw * 0.35f + 34 * density);
        int marginY = (int) Math.ceil(nh * 0.35f + 34 * density);
        int left = navWindowPos[0] - marginX;
        int top = navWindowPos[1] - marginY;
        int bw = nw + marginX * 2;
        int bh = nh + marginY * 2;
        if (bw <= 0 || bh <= 0) return;
        if (navBackdropBitmap == null || navBackdropBitmap.getWidth() != bw
                || navBackdropBitmap.getHeight() != bh) {
            navBackdropBitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            navBackdropCanvas = new Canvas(navBackdropBitmap);
        }
        navBackdropLeft = left;
        navBackdropTop = top;
        navBackdropCanvas.drawColor(getColor(R.color.bg));
        int save = navBackdropCanvas.save();
        navBackdropCanvas.translate(contentWindowPos[0] - left, contentWindowPos[1] - top);
        try {
            contentRoot.draw(navBackdropCanvas);
        } finally {
            navBackdropCanvas.restoreToCount(save);
        }
        navBackdropDirty = false;
        if (bottomNav != null) bottomNav.invalidate();
    }

    private void selectTab(int index) {
        View[] pages = {pageHome, pageTools, pageSettings, pageAbout};
        if (index == currentTab) return;
        int prev = currentTab;
        currentTab = index;
        if (bottomNav != null) bottomNav.setSelectedIndex(index);
        for (int i = 0; i < navItems.length; i++) {
            if (navItems[i] != null) navItems[i].setAlpha(i == index ? 1f : 0.62f);
        }
        if (pageAnimator != null) {
            ValueAnimator running = pageAnimator;
            pageAnimator = null;
            running.cancel();
        }
        // 清理与本次切换无关的页面
        for (int i = 0; i < pages.length; i++) {
            if (i == index || i == prev) continue;
            View p = pages[i];
            p.setVisibility(View.GONE);
            p.setAlpha(1f);
            p.setTranslationX(0f);
            p.setTranslationY(0f);
        }
        final View target = pages[index];
        target.setTranslationY(0f);
        target.setTranslationX(0f);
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
        anim.addUpdateListener(a -> {
            long now = System.nanoTime();
            float t = (float) a.getAnimatedValue();
            float tx = inFrom * (1f - t);
            float dt = st[2] == 0f ? 0.016f : Math.max(0.004f, (now - st[2]) * 1e-9f);
            float speedDp = Math.abs(tx - st[0]) / density / dt;
            float blurTarget = Math.min(MOTION_BLUR_MAX_DP, speedDp * MOTION_BLUR_FACTOR) * density;
            float blur = st[1] + (blurTarget - st[1]) * 0.55f;
            st[0] = tx;
            st[1] = blur;
            st[2] = now;
            target.setTranslationX(tx);
            applyMotionBlur(target, blur);
            if (old != null) {
                old.setTranslationX(outTo * t);
                applyMotionBlur(old, blur);
            }
            refreshNavBackdropNow();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationCancel(Animator a) {
                applyMotionBlur(target, 0f);
                if (old != null) applyMotionBlur(old, 0f);
            }

            @Override
            public void onAnimationEnd(Animator a) {
                if (currentTab != index) return;
                target.setAlpha(1f);
                target.setTranslationX(0f);
                applyMotionBlur(target, 0f);
                if (old != null) {
                    old.setVisibility(View.GONE);
                    old.setAlpha(1f);
                    old.setTranslationX(0f);
                    applyMotionBlur(old, 0f);
                }
                refreshNavBackdropNow();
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
    private static final float MOTION_BLUR_MAX_DP = 8.5f;
    private static final float MOTION_BLUR_FACTOR = 0.0045f;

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
            updatePermissionCard();
            return;
        }
        new Thread(() -> {
            boolean ok = PrivilegedIO.enableRoot() || PrivilegedIO.enableShizuku();
            uiHandler.post(() -> {
                updatePermissionCard();
                if (ok) log(OK, "✓ 检测到 " + PrivilegedIO.modeLabel());
            });
        }, "privilege-check").start();
    }

    private void updatePermissionCard() {
        boolean root = PrivilegedIO.mode == PrivilegedIO.MODE_ROOT;
        boolean shizuku = PrivilegedIO.mode == PrivilegedIO.MODE_SHIZUKU && PrivilegedIO.isReady();
        if (root || shizuku) {
            statusCard.setBackgroundResource(R.drawable.bg_status_ok);
            statusTitle.setText(root ? R.string.perm_root : R.string.perm_shizuku);
            statusSub.setText("权限已就绪 · 可访问启动器私有目录");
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
                } else {
                    log(WARN, "未检测到可用 Root 权限，请尝试获取 Shizuku 权限");
                    Toast.makeText(this, "未检测到 Root 权限，请尝试获取 Shizuku 权限", Toast.LENGTH_LONG).show();
                }
                updatePermissionCard();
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
            updatePermissionCard();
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
        deviceNameText.setText(name);
        deviceModelText.setText(Build.MODEL);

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
        deviceOsText.setText(osLabel);
        deviceAndroidText.setText("Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
        invalidateNavGlass();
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
    }

    private void saveSettingsToPlan() {
        Plan.Settings s = plan.settings;
        s.backup = backupSwitch.isChecked();
        s.overwriteConfigs = overwriteSwitch.isChecked();
        s.autoFixConflicts = autoFixSwitch.isChecked();
        Plan.save(this, plan);
    }

    private void refreshPlanSummary() {
        if (plan.mods.isEmpty() && plan.configs.isEmpty() && plan.conflicts.isEmpty()) {
            currentPlanText.setText("当前未导入优化方案 · 请先点击上方「下载优化方案」获取方案压缩包，再到「优化方案配置」中导入 zip");
        } else {
            currentPlanText.setText("当前方案: " + plan.name + "  ·  模组 " + plan.mods.size()
                    + " 条 / 配置 " + plan.configs.size() + " 条 / 冲突 " + plan.conflicts.size() + " 条");
        }
        invalidateNavGlass();
    }

    private int readSide() {
        // 优化端类型仅保留客户端
        return 0;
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
                ArrayList<String> sides = data.getStringArrayListExtra("instance_sides");
                if (paths != null && !paths.isEmpty()) {
                    launcherPaths.clear();
                    launcherNames.clear();
                    launcherSides.clear();
                    launcherPaths.addAll(paths);
                    if (names != null) launcherNames.addAll(names);
                    if (sides != null) launcherSides.addAll(sides);
                    selectedUri = null;
                                String title = launcherNames.isEmpty() ? new File(paths.get(0)).getName() : launcherNames.get(0);
                    String show = launcherPaths.size() == 1 ? "[启动器实例] " + title
                            : "[启动器实例] 已选中 " + launcherPaths.size() + " 个：" + title + " 等";
                    pathText.setText(show);
                    pathText.setTextColor(getColor(R.color.text_main));
                    selectTab(1);
                    log(OK, "✓ 已选中 " + launcherPaths.size() + " 个启动器实例，开始释放优化文件...");
                    runTask("释放优化文件", this::doOptimizeLauncherInstances);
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
        launcherSides.clear();
        runTask("载入整合包", () -> {
            String name = ZipHelper.loadToWorkDir(this, uri, workDir);
            uiHandler.post(() -> {
                pathText.setText((req == REQ_TREE ? "📁 " : "📦 ") + name);
                pathText.setTextColor(getColor(R.color.text_main));
            });
            OptimizerEngine.DetectionResult d = OptimizerEngine.detect(workDir);
            log(OK, "✓ 已载入: " + name);
            log(INFO, "识别: MC " + d.mcVersion + " / " + d.loader + " / " + d.side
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
                workDir, plan, readSide(), readModules(), externalFilesDir, this);
        if (!r.success) return;
        Set<String> changed = new HashSet<>(r.changedFiles);
        releasePlanFiles(changed);
        writeBack(changed, "优化完成");
    }

    /** 清单型方案：直接把方案 zip 中全部文件解压覆盖到目标目录（实例根目录或整合包 overrides/） */
    private void unpackPlanToWorkDir() {
        if (!PlanPackage.exists(this)) {
            log(WARN, "未找到已导入的方案压缩包，请到「优化方案配置」中重新导入方案 zip");
            return;
        }
        Set<String> changed = new HashSet<>();
        releasePlanFiles(changed);
        if (changed.isEmpty()) {
            log(WARN, "方案压缩包内没有可释放的文件");
            return;
        }
        try {
            OptimizerEngine.DetectionResult d = OptimizerEngine.detect(workDir);
            OptimizerEngine.diagnose(workDir, plan, d, this);
        } catch (Throwable ignored) {
        }
        writeBack(changed, "优化完成");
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
                if (unpackOnly) {
                    Set<String> released = PlanPackage.releaseToWorkDir(this, local, "");
                    changed.addAll(released);
                    log(OK, "✓ 已解压方案压缩包内 " + released.size()
                            + " 个文件到实例目录（同名文件已替换）");
                } else {
                    int side = 0; // 优化端类型仅保留客户端
                    OptimizerEngine.Result r = OptimizerEngine.optimize(
                            local, plan, side, allModules, externalFilesDir, this);
                    if (!r.success) {
                        fail++;
                        log(ERR, "✗ 处理失败: " + name + " · " + r.message);
                        continue;
                    }
                    changed.addAll(r.changedFiles);
                    if (PlanPackage.exists(this)) {
                        Set<String> released = PlanPackage.releaseToWorkDir(this, local, "");
                        changed.addAll(released);
                        log(OK, "✓ 已解压方案压缩包内 " + released.size()
                                + " 个文件到实例目录（同名文件已替换）");
                    } else {
                        log(WARN, "未找到已导入的方案压缩包，跳过文件释放；请重新导入方案 zip");
                    }
                }
                if (changed.isEmpty()) {
                    log(WARN, "方案压缩包内没有可释放的文件: " + name);
                    continue;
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

    private boolean isSelectedPackZip() {
        if (selectedUri == null) return false;
        String nm = ZipHelper.displayName(this, selectedUri).toLowerCase(Locale.ROOT);
        return nm.endsWith(".zip") || nm.endsWith(".mrpack");
    }

    /** 将导入的方案 zip 内全部文件解压到目标：实例目录释放到根目录，整合包 zip 释放到 overrides/，重复文件直接替换 */
    private void releasePlanFiles(Set<String> changed) {
        if (!PlanPackage.exists(this)) {
            log(WARN, "未找到已导入的方案压缩包，跳过文件释放；请在「优化方案配置」中重新导入方案 zip");
            return;
        }
        boolean packZip = isSelectedPackZip();
        String prefix = packZip ? "overrides/" : "";
        try {
            if (packZip) ZipHelper.deleteRecursive(new File(workDir, "overrides"));
            Set<String> released = PlanPackage.releaseToWorkDir(this, workDir, prefix);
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
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(new Date());
        if (selectedUri == null) return;
        try {
            String nm = ZipHelper.displayName(this, selectedUri).toLowerCase(Locale.ROOT);
            if (nm.endsWith(".zip") || nm.endsWith(".mrpack")) {
                File out = new File(externalFilesDir, "exports/整合包优化" + label + "_" + stamp + ".zip");
                ZipHelper.zipDir(workDir, out, null);
                log(OK, "✓ 已导出整合包: " + out.getAbsolutePath());
            } else {
                ZipHelper.writeBackToTree(this, selectedUri, workDir, changed);
                log(OK, "✓ 已写回原目录，变更 " + changed.size() + " 个文件");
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

    /** AI 分享日志：整理实例信息与运行日志并复制，随后打开豆包网页端 */
    private static final java.util.regex.Pattern AI_TOKEN_PATTERN =
            java.util.regex.Pattern.compile("--accessToken(?:\\s+|\\s*=\\s*)\\S+");
    private static final java.util.regex.Pattern AI_HS_ERR_PATTERN =
            java.util.regex.Pattern.compile("(?m)^\\s*#?\\s*(.*hs_err_pid\\d+\\.log.*)\\s*$");

    /** 对齐 FCL LogSharingUtils：脱敏 --accessToken 后的令牌 */
    private String maskSecrets(String s) {
        if (s == null) return "";
        return AI_TOKEN_PATTERN.matcher(s).replaceAll("--accessToken ***");
    }

    private String remoteText(String path, int maxBytes) {
        if (!PrivilegedIO.isReady()) return "";
        try {
            String t = PrivilegedIO.readText(path, maxBytes);
            return t == null ? "" : t;
        } catch (Throwable t) {
            return "";
        }
    }

    private String remoteTailMasked(String path, int maxBytes) {
        if (!PrivilegedIO.isReady()) return "";
        try {
            String t = PrivilegedIO.readTail(path, maxBytes);
            if (t == null) return "";
            return maskSecrets(t).replace("\r\n", "\n").trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String extraAt(ArrayList<String> arr, int i, String def) {
        return arr != null && i < arr.size() && arr.get(i) != null ? arr.get(i) : def;
    }

    private static String abbreviate(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…（已截断，共 " + t.length() + " 字）";
    }

    private static String indentLines(String s, String prefix) {
        if (s == null || s.isEmpty()) return "";
        String[] lines = s.split("\n", -1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) b.append('\n');
            b.append(prefix).append(lines[i]);
        }
        return b.toString();
    }

    /** 从日志中解析 JVM 崩溃 hs_err_pid*.log 路径（同 FCL findFatalErrorLogPath） */
    private static String findHsErrPath(String text) {
        if (text == null || text.isEmpty()) return "";
        java.util.regex.Matcher m = AI_HS_ERR_PATTERN.matcher(text);
        while (m.find()) {
            String p = m.group(1);
            if (p == null) continue;
            int i = p.indexOf("hs_err_pid");
            if (i >= 0) {
                String path = p.substring(i).trim();
                int sp = path.indexOf(' ');
                if (sp > 0) path = path.substring(0, sp);
                return path;
            }
        }
        return "";
    }

    private void handleAiShareLog(Intent data) {
        ArrayList<String> paths = data.getStringArrayListExtra("instance_paths");
        if (paths == null || paths.isEmpty()) return;
        final String appLogSnapshot = logBuilder.toString();
        Toast.makeText(this, "正在收集实例信息与游戏日志...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final String text = buildAiShareLog(data, paths, appLogSnapshot);
            uiHandler.post(() -> {
                if (isFinishing()) return;
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("整合包优化助手 · AI日志", text));
                } catch (Throwable ignored) {
                }
                log(OK, "✓ 已复制 AI 分享日志（" + paths.size() + " 个实例），正在内置网页中打开豆包...");
                Toast.makeText(this, "日志已复制到剪贴板，粘贴给豆包即可分析", Toast.LENGTH_LONG).show();
                Intent web = new Intent(this, WebViewActivity.class);
                web.putExtra(WebViewActivity.EXTRA_URL, getString(R.string.ai_share_doubao_url));
                web.putExtra(WebViewActivity.EXTRA_TITLE, "豆包 AI");
                startActivity(web);
            });
        }, "ai-share-log").start();
    }

    private String buildAiShareLog(Intent data, ArrayList<String> paths, String appLogSnapshot) {
        ArrayList<String> names = data.getStringArrayListExtra("instance_names");
        ArrayList<String> sides = data.getStringArrayListExtra("instance_sides");
        ArrayList<String> versions = data.getStringArrayListExtra("instance_versions");
        ArrayList<String> loaders = data.getStringArrayListExtra("instance_loaders");
        ArrayList<String> modCounts = data.getStringArrayListExtra("instance_modcounts");
        ArrayList<String> versionPaths = data.getStringArrayListExtra("instance_versionpaths");
        ArrayList<String> disabledCounts = data.getStringArrayListExtra("instance_disabledcounts");
        ArrayList<String> modLists = data.getStringArrayListExtra("instance_modlists");
        ArrayList<String> disabledModLists = data.getStringArrayListExtra("instance_disabledmodlists");
        ArrayList<String> jarIds = data.getStringArrayListExtra("instance_jarids");
        StringBuilder sb = new StringBuilder();
        sb.append("【整合包优化助手 · AI 诊断日志】\n");
        sb.append("时间: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date())).append('\n');
        sb.append("应用版本: ").append(getString(R.string.version_tag)).append('\n');
        sb.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("当前方案: ").append(plan.name).append("（模组规则 ").append(plan.mods.size())
                .append(" / 配置规则 ").append(plan.configs.size())
                .append(" / 冲突规则 ").append(plan.conflicts.size()).append("）\n");
        sb.append("\n已选整合包实例（").append(paths.size()).append(" 个）:\n");
        for (int i = 0; i < paths.size(); i++) {
            String runPath = paths.get(i);
            String versionPath = extraAt(versionPaths, i, runPath);
            String name = extraAt(names, i, new File(runPath).getName());
            String ver = extraAt(versions, i, "未识别");
            String loader = extraAt(loaders, i, "未识别");
            String side = extraAt(sides, i, "未知");
            String mods = extraAt(modCounts, i, "0");
            String disabled = extraAt(disabledCounts, i, "0");
            String jarId = extraAt(jarIds, i, "");
            sb.append(i + 1).append(". ").append(name).append('\n');
            sb.append("   MC ").append(ver).append(" / 加载器 ").append(loader)
                    .append(" / 端 ").append(side).append(" / MOD ").append(mods).append(" 个")
                    .append("（禁用 ").append(disabled).append(" 个）");
            if (!jarId.isEmpty()) sb.append(" / JAR ").append(jarId).append(".jar");
            sb.append('\n');
            sb.append("   运行路径: ").append(runPath).append('\n');
            if (!versionPath.equals(runPath)) sb.append("   版本目录: ").append(versionPath).append('\n');
            appendFclInstanceDiagnostics(sb, runPath, versionPath,
                    extraAt(modLists, i, ""), extraAt(disabledModLists, i, ""));
        }

        // FCL 启动器最新游戏日志（FCLPath.LATEST_GAME_LOG）
        String fclLog = remoteTailMasked(PrivilegedIO.FCL_LATEST_GAME_LOG, 2400);
        if (!fclLog.isEmpty()) {
            sb.append("\nFCL 启动器日志 FCL/log/latest_game.log（末尾）:\n");
            sb.append(indentLines(fclLog, "   ")).append('\n');
            String hs = findHsErrPath(fclLog);
            if (!hs.isEmpty() && PrivilegedIO.exists(hs)) {
                String hsText = remoteTailMasked(hs, 1800);
                if (!hsText.isEmpty()) {
                    sb.append("\nJVM 崩溃日志 ").append(hs).append("（末尾）:\n");
                    sb.append(indentLines(hsText, "   ")).append('\n');
                }
            }
        }

        sb.append("\n优化助手运行日志（末尾）:\n");
        String logs = appLogSnapshot == null ? "" : appLogSnapshot;
        if (logs.isEmpty()) {
            logs = "（暂无运行日志）";
        } else if (logs.length() > 6000) {
            logs = "...(已截断)\n" + logs.substring(logs.length() - 6000);
        }
        sb.append(logs);
        if (!logs.endsWith("\n")) sb.append('\n');
        sb.append("\n请根据以上信息分析整合包与优化过程中可能存在的问题，并给出具体的排查步骤与解决建议。\n");
        if (sb.length() > 60000) {
            return sb.substring(0, 60000) + "\n...(日志过长已截断)\n";
        }
        return sb.toString();
    }

    /** 按 FCL 源码补充实例诊断：modpack.cfg、fclversion.cfg、版本 JSON 继承链、游戏日志与崩溃报告 */
    private void appendFclInstanceDiagnostics(StringBuilder sb, String runPath, String versionPath,
                                              String modList, String disabledList) {
        if (!PrivilegedIO.isReady()) return;
        String metaDir = (versionPath != null && !versionPath.isEmpty()) ? versionPath : runPath;
        appendModpackMeta(sb, metaDir);
        appendFclVersionSetting(sb, metaDir);
        appendVersionJsonChain(sb, metaDir);
        if (modList != null && !modList.isEmpty()) {
            sb.append("   已启用模组: ").append(abbreviate(modList.replace('\n', '、'), 3500)).append('\n');
        }
        if (disabledList != null && !disabledList.isEmpty()) {
            sb.append("   已禁用模组: ").append(abbreviate(disabledList.replace('\n', '、'), 1500)).append('\n');
        }
        String latest = remoteTailMasked(runPath + "/logs/latest.log", 3200);
        if (latest.isEmpty()) latest = remoteTailMasked(runPath + "/logs/debug.log", 2200);
        String fml = remoteTailMasked(runPath + "/logs/fml-client-latest.log", 1500);
        String crashName = PrivilegedIO.latestFile(runPath + "/crash-reports");
        String crash = crashName.isEmpty() ? ""
                : remoteTailMasked(runPath + "/crash-reports/" + crashName, 2800);
        if (!latest.isEmpty()) {
            sb.append("   游戏日志 logs/latest.log（末尾）:\n");
            sb.append(indentLines(latest, "     ")).append('\n');
        }
        if (!fml.isEmpty()) {
            sb.append("   游戏日志 logs/fml-client-latest.log（末尾）:\n");
            sb.append(indentLines(fml, "     ")).append('\n');
        }
        if (!crash.isEmpty()) {
            sb.append("   崩溃报告 crash-reports/").append(crashName).append("（末尾）:\n");
            sb.append(indentLines(crash, "     ")).append('\n');
        }
        String hs = findHsErrPath(latest + "\n" + fml + "\n" + crash);
        if (!hs.isEmpty() && PrivilegedIO.exists(hs)) {
            String hsText = remoteTailMasked(hs, 1800);
            if (!hsText.isEmpty()) {
                sb.append("   JVM 崩溃日志 ").append(hs).append("（末尾）:\n");
                sb.append(indentLines(hsText, "     ")).append('\n');
            }
        }
    }

    private void appendModpackMeta(StringBuilder sb, String dir) {
        String cfg = remoteText(dir + "/modpack.cfg", 256 * 1024);
        if (!cfg.isEmpty()) {
            try {
                JSONObject jo = new JSONObject(cfg);
                String nm = jo.optString("name", "");
                String ver = jo.optString("version", "");
                String type = jo.optString("type", "");
                StringBuilder line = new StringBuilder();
                if (!nm.isEmpty()) line.append("名称 ").append(nm);
                if (!ver.isEmpty()) {
                    if (line.length() > 0) line.append(" / ");
                    line.append("版本 ").append(ver);
                }
                if (!type.isEmpty()) {
                    if (line.length() > 0) line.append(" / ");
                    line.append("来源 ").append(type);
                }
                if (line.length() > 0) sb.append("   整合包元数据(modpack.cfg): ").append(line).append('\n');
                JSONObject manifest = jo.optJSONObject("manifest");
                if (manifest != null) {
                    String mn = manifest.optString("name", "");
                    String mv = manifest.optString("version", "");
                    if (!mn.isEmpty() || !mv.isEmpty()) {
                        sb.append("   整合包清单: ").append(mn)
                                .append(mv.isEmpty() ? "" : " " + mv).append('\n');
                    }
                }
                return;
            } catch (Throwable ignored) {
            }
        }
        String man = remoteText(dir + "/manifest.json", 256 * 1024);
        String mri = remoteText(dir + "/modrinth.index.json", 256 * 1024);
        String[][] pairs = {{man, "manifest.json"}, {mri, "modrinth.index.json"}};
        for (String[] pair : pairs) {
            if (pair[0].isEmpty()) continue;
            try {
                JSONObject jo = new JSONObject(pair[0]);
                String nm = jo.optString("name", "");
                String ver = jo.optString("version", "");
                if (ver.isEmpty()) ver = jo.optString("versionId", "");
                if (!nm.isEmpty() || !ver.isEmpty()) {
                    sb.append("   整合包元数据(").append(pair[1]).append("): ").append(nm)
                            .append(ver.isEmpty() ? "" : " / " + ver).append('\n');
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void appendFclVersionSetting(StringBuilder sb, String dir) {
        String cfg = remoteText(dir + "/fclversion.cfg", 128 * 1024);
        if (cfg.isEmpty()) return;
        try {
            JSONObject jo = new JSONObject(cfg);
            StringBuilder line = new StringBuilder();
            if (jo.has("isolateGameDir")) line.append("isolateGameDir=").append(jo.optBoolean("isolateGameDir"));
            String[] keys = {"renderer", "graphicsBackend", "java", "javaArgs", "maxMemory", "autoMemory", "gameDir"};
            for (String k : keys) {
                if (!jo.has(k)) continue;
                String v = jo.optString(k, "");
                if (v.isEmpty()) continue;
                if (line.length() > 0) line.append(" / ");
                line.append(k).append("=").append(abbreviate(maskSecrets(v), 160));
            }
            if (line.length() > 0) {
                sb.append("   FCL 版本设置(fclversion.cfg): ").append(line).append('\n');
            }
        } catch (Throwable ignored) {
        }
    }

    private void appendVersionJsonChain(StringBuilder sb, String versionDir) {
        String id = new File(versionDir).getName();
        String jsonPath = versionDir + "/" + id + ".json";
        String txt = remoteText(jsonPath, 512 * 1024);
        String jsonName = id + ".json";
        if (txt.isEmpty() && versionDir.contains("/versions/")) {
            try {
                List<String> names = PrivilegedIO.listDir(versionDir);
                for (String n : names) {
                    String low = n.toLowerCase(Locale.ROOT);
                    if (!low.endsWith(".json")) continue;
                    if (low.equals("manifest.json") || low.equals("modrinth.index.json")
                            || low.equals("mmc-pack.json") || low.equals("launcher_profiles.json")) continue;
                    jsonPath = versionDir + "/" + n;
                    break;
                }
                txt = remoteText(jsonPath, 512 * 1024);
                jsonName = new File(jsonPath).getName();
            } catch (Throwable ignored) {
            }
        }
        if (txt.isEmpty()) return;
        JSONObject jo;
        try {
            jo = new JSONObject(txt);
        } catch (Throwable t) {
            return;
        }
        String versionsBase = null;
        int vi = versionDir.lastIndexOf("/versions/");
        if (vi > 0) versionsBase = versionDir.substring(0, vi) + "/versions";
        StringBuilder chain = new StringBuilder();
        java.util.LinkedHashSet<String> libs = new java.util.LinkedHashSet<>();
        String curId = id;
        JSONObject cur = jo;
        for (int depth = 0; depth < 8 && cur != null; depth++) {
            if (chain.length() > 0) chain.append(" → ");
            chain.append(curId);
            collectLoaderLibs(cur.optJSONArray("libraries"), libs);
            String inh = cur.optString("inheritsFrom", "");
            if (inh.isEmpty() || versionsBase == null) break;
            String nt = remoteText(versionsBase + "/" + inh + "/" + inh + ".json", 512 * 1024);
            if (nt.isEmpty()) {
                chain.append(" → ").append(inh).append("(json缺失)");
                break;
            }
            try {
                cur = new JSONObject(nt);
                curId = inh;
            } catch (Throwable t) {
                break;
            }
        }
        sb.append("   版本解析: ").append(jsonName).append("；继承链: ").append(chain);
        String jar = jo.optString("jar", "");
        if (!jar.isEmpty()) sb.append("；jar字段=").append(jar);
        String main = jo.optString("mainClass", "");
        if (!main.isEmpty()) sb.append("；mainClass=").append(main);
        sb.append('\n');
        if (!libs.isEmpty()) {
            sb.append("   加载器库: ").append(abbreviate(String.join(", ", libs), 1200)).append('\n');
        }
    }

    private static void collectLoaderLibs(JSONArray libs, Set<String> out) {
        if (libs == null) return;
        for (int i = 0; i < libs.length() && out.size() < 12; i++) {
            JSONObject o = libs.optJSONObject(i);
            if (o == null) continue;
            String n = o.optString("name", "");
            if (n.isEmpty()) continue;
            String low = n.toLowerCase(Locale.ROOT);
            if (low.contains("fabric-loader") || low.contains("minecraftforge")
                    || low.contains("neoforged") || low.contains("quilt-loader")
                    || low.contains("optifine")) {
                out.add(n);
            }
        }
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
