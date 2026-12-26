package com.packoptimizer.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 首次启动引导（模仿 HyperLight 开屏流程的视觉语言）：
 * ① 欢迎使用 → ② 开始前准备 → ③ 协议与声明 → ④ 设置完成（蓝色光晕 + 彩色纸屑）。
 * 顶栏固定：返回圆钮 + 居中 logo/应用名 + 右侧步骤胶囊；下方为分段进度条。
 * 完成后写入首次完成标记，之后启动直接进入主界面。
 * 页面切换使用整页横向滑动 + 运动模糊 + 阻尼回弹动画。
 */
public class OnboardingActivity extends Activity {

    private static final String PREFS = "onboarding";
    private static final String KEY_DONE = "done_v2";
    private static final int STEP_DONE = 3;
    private static final int STEP_COUNT = 4;

    private static final float MOTION_BLUR_MAX_DP = 8.5f;
    private static final float MOTION_BLUR_FACTOR = 0.0045f;

    private FrameLayout stepHost;
    private View[] steps;
    private ImageView backBtn;
    private TextView countText;
    private android.widget.LinearLayout progressBar;
    private ConfettiView confetti;
    private View agreeRow;
    private TextView agreeText;
    private View agreeCircle;
    private View agreeCheck;
    private TextView agreeNext;
    private ValueAnimator stepAnimator;
    private ValueAnimator prepOutAnimator;
    private View splash;
    private SplashFxView splashFx;
    private View topArea;
    private ImageView topLogo;
    private TextView topTitle;
    private TextView envSub;
    private ImageView envCheck;
    private TextView permSub;
    private ImageView permCheck;
    private int permToken;
    private boolean reversing;
    private int step = 0;
    private boolean agreed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (sp.getBoolean(KEY_DONE, false)) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_onboarding);

        stepHost = findViewById(R.id.onbStepHost);
        steps = new View[]{
                null,                       // 屏 0 由开屏交互层承担
                findViewById(R.id.stepPrep),
                findViewById(R.id.stepAgreement),
                findViewById(R.id.stepDone)
        };
        backBtn = findViewById(R.id.onbBack);
        countText = findViewById(R.id.onbCount);
        progressBar = findViewById(R.id.onbProgress);
        confetti = findViewById(R.id.onbConfetti);

        envSub = findViewById(R.id.onbEnvSub);
        envCheck = findViewById(R.id.onbEnvCheck);
        permSub = findViewById(R.id.onbPermSub);
        permCheck = findViewById(R.id.onbPermCheck);
        refreshInstalledLaunchers();

        TextView doneVersion = findViewById(R.id.onbDoneVersion);
        doneVersion.setText("版本 " + readVersionName() + " · 客户端优化");

        steps[STEP_DONE].setBackground(new GlowDrawable());

        findViewById(R.id.onbPrepNext).setOnClickListener(v -> goStep(2));
        backBtn.setOnClickListener(v -> onBackStep());

        // 协议与声明
        findViewById(R.id.onbRowTerms).setOnClickListener(v -> showTerms(
                R.string.onb_terms_user, R.string.onb_terms_user_body));
        findViewById(R.id.onbRowDisclaimer).setOnClickListener(v -> showTerms(
                R.string.onb_terms_disclaimer, R.string.onb_terms_disclaimer_body));
        findViewById(R.id.onbRowPrivacy).setOnClickListener(v -> showTerms(
                R.string.onb_terms_privacy, R.string.onb_terms_privacy_body));

        agreeRow = findViewById(R.id.onbAgreeRow);
        agreeText = findViewById(R.id.onbAgreeText);
        agreeCircle = findViewById(R.id.onbAgreeCircle);
        agreeCheck = findViewById(R.id.onbAgreeCheck);
        agreeNext = findViewById(R.id.onbAgreeNext);
        agreeRow.setOnClickListener(v -> toggleAgreement());
        agreeNext.setOnClickListener(v -> {
            if (agreed) goStep(STEP_DONE);
        });

        findViewById(R.id.onbStartBtn).setOnClickListener(v -> finishOnboarding());

        updateAgreementUi();
        updateChrome();
        setupSplashFx();
    }

    /**
     * 开屏交互动画：粒子回缩成图标 → 标题淡入 → 深蓝光晕背景 → 底部浮现玻璃箭头圆钮 →
     * 点击后箭头沿弧线飞向左上角（旋转变返回箭头），图标与标题同步缩小飞入顶栏，蓝底淡出揭示下一步页面。
     */
    private void setupSplashFx() {
        splash = findViewById(R.id.onbSplash);
        splashFx = findViewById(R.id.onbSplashFx);
        topArea = findViewById(R.id.onbTopArea);

        topArea.setAlpha(0f);
        stepHost.setAlpha(0f);
        for (View v : steps) {
            if (v != null) v.setVisibility(View.GONE);
        }
        splashFx.setListener(new SplashFxView.Listener() {
            @Override
            public void onExitReveal() {
                revealNextStep();
            }

            @Override
            public void onExitDone() {
                finishSplashExit();
            }

            @Override
            public void onReverseReveal() {
                finishReverseCover();
            }

            @Override
            public void onReverseDone() {
                reversing = false;
            }
        });
        topLogo = findViewById(R.id.onbTopLogo);
        topTitle = findViewById(R.id.onbTopTitle);
        splashFx.post(this::syncTopLanding);
        splashFx.start();
    }

    /** 把顶栏图标/标题的实际落点同步给开屏层，保证正放与倒放时衔接无缝 */
    private void syncTopLanding() {
        if (splashFx == null || topLogo == null || topTitle == null) return;
        if (topLogo.getWidth() <= 0 || topTitle.getWidth() <= 0) return;
        int[] fp = new int[2];
        splashFx.getLocationInWindow(fp);
        int[] lp = new int[2];
        topLogo.getLocationInWindow(lp);
        int[] tp = new int[2];
        topTitle.getLocationInWindow(tp);
        float iconCx = lp[0] - fp[0] + topLogo.getWidth() * 0.5f;
        float iconCy = lp[1] - fp[1] + topLogo.getHeight() * 0.5f;
        float titleCx = tp[0] - fp[0] + topTitle.getWidth() * 0.5f;
        float titleBaseline = tp[1] - fp[1] + topTitle.getBaseline();
        splashFx.setTopLanding(iconCx, iconCy, topLogo.getWidth(),
                titleCx, titleBaseline, topTitle.getTextSize());
    }

    /** 开屏退出转场进入中段：底色开始淡出，切到“开始前准备”并让其内容由模糊渐显 */
    private void revealNextStep() {
        if (step != 0) return;
        step = 1;
        updateChrome();
        stepHost.animate().cancel();
        stepHost.setAlpha(1f);
        topArea.animate().cancel();
        topArea.setAlpha(1f);

        final View next = steps[1];
        for (int i = 1; i < steps.length; i++) {
            if (steps[i] != null && steps[i] != next) {
                steps[i].setVisibility(View.GONE);
                steps[i].setAlpha(1f);
                setFadeBlur(steps[i], 0f);
            }
        }
        if (next == null) return;
        next.setVisibility(View.VISIBLE);
        next.setTranslationX(0f);
        next.setTranslationY(0f);
        next.setAlpha(0f);

        if (stepAnimator != null) {
            stepAnimator.cancel();
            stepAnimator = null;
        }
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(460);
        a.setInterpolator(new DecelerateInterpolator(1.3f));
        final float maxBlur = dp(13);
        a.addUpdateListener(an -> {
            float t = (float) an.getAnimatedValue();
            next.setAlpha(smooth(t));
            float blur = maxBlur * (float) Math.pow(1f - t, 1.6);
            setFadeBlur(next, blur);
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                next.setAlpha(1f);
                setFadeBlur(next, 0f);
            }

            @Override
            public void onAnimationCancel(Animator an) {
                setFadeBlur(next, 0f);
            }
        });
        stepAnimator = a;
        a.start();
    }

    /** 开屏层退场结束：隐藏开屏，释放动画 */
    private void finishSplashExit() {
        if (splash != null) {
            splash.setVisibility(View.GONE);
            splash.setAlpha(1f);
        }
        if (splashFx != null) splashFx.stop();
    }

    /** 从“开始前准备”返回首屏：开屏层恢复为可点击的静止画面（不重播动画） */
    private void showSplashDone() {
        cancelPrepOut();
        if (stepAnimator != null) {
            stepAnimator.cancel();
            stepAnimator = null;
        }
        for (View v : steps) {
            if (v == null) continue;
            v.setVisibility(View.GONE);
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setAlpha(1f);
            setMotionBlur(v, 0f);
            setFadeBlur(v, 0f);
        }
        step = 0;
        updateChrome();
        topArea.animate().cancel();
        topArea.setAlpha(0f);
        if (backBtn != null) backBtn.setAlpha(1f);
        if (topLogo != null) topLogo.setAlpha(1f);
        if (topTitle != null) topTitle.setAlpha(1f);
        if (confetti != null) confetti.stop();
        if (splashFx != null) splashFx.showIdle();
        splash.animate().cancel();
        splash.setVisibility(View.VISIBLE);
        splash.setAlpha(1f);
    }

    /**
     * 点击“上一步”回到开屏：倒放进入时的退出转场——
     * 页面模糊淡出 → 深蓝背景回涌覆盖 → 图标标题从顶栏飞回中央放大 → 返回钮飞回底部旋回玻璃圆钮。
     */
    private void reverseToSplash() {
        if (step != 1 || reversing) return;
        if (splash == null || splashFx == null || splashFx.getWidth() <= 0) {
            showSplashDone();
            return;
        }
        reversing = true;
        if (confetti != null) confetti.stop();
        cancelPrepOut();
        if (stepAnimator != null) {
            stepAnimator.cancel();
            stepAnimator = null;
        }

        // 内页（开始前准备）模糊淡出，与蓝底回涌交叉
        final View prep = steps[1];
        if (prep != null) {
            prep.setVisibility(View.VISIBLE);
            prep.setTranslationX(0f);
            prep.setTranslationY(0f);
            prep.setAlpha(1f);
            setFadeBlur(prep, 0f);
            ValueAnimator out = ValueAnimator.ofFloat(0f, 1f);
            out.setDuration(440);
            out.setInterpolator(new AccelerateInterpolator(1.15f));
            final float maxBlur = dp(13);
            out.addUpdateListener(an -> {
                float t = (float) an.getAnimatedValue();
                prep.setAlpha(1f - smooth(t));
                setFadeBlur(prep, maxBlur * t);
            });
            prepOutAnimator = out;
            out.start();
        }

        // 顶栏的返回钮/图标/标题由开屏层接替绘制，避免重影；右侧计数与进度条随蓝底一起被盖住
        syncTopLanding();
        backBtn.setAlpha(0f);
        if (topLogo != null) topLogo.setAlpha(0f);
        if (topTitle != null) topTitle.setAlpha(0f);
        splash.animate().cancel();
        splash.setVisibility(View.VISIBLE);
        splash.setAlpha(1f);
        splashFx.reverse();
    }

    /** 倒放过半：背景已完全盖住内页，切回首屏对应的顶栏与步骤状态 */
    private void finishReverseCover() {
        cancelPrepOut();
        step = 0;
        updateChrome();
        topArea.animate().cancel();
        topArea.setAlpha(0f);
        if (backBtn != null) backBtn.setAlpha(1f);
        if (topLogo != null) topLogo.setAlpha(1f);
        if (topTitle != null) topTitle.setAlpha(1f);
        for (View v : steps) {
            if (v == null) continue;
            v.setVisibility(View.GONE);
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setAlpha(1f);
            setMotionBlur(v, 0f);
            setFadeBlur(v, 0f);
        }
    }

    private void cancelPrepOut() {
        if (prepOutAnimator != null) {
            prepOutAnimator.removeAllUpdateListeners();
            prepOutAnimator.cancel();
            prepOutAnimator = null;
        }
    }

    private void onBackStep() {
        if (reversing) return;
        if (step == 1) {
            reverseToSplash();
        } else if (step > 1) {
            goStep(step - 1);
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDestroy() {
        cancelPrepOut();
        if (splashFx != null) splashFx.stop();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshInstalledLaunchers();
        refreshPrivilegedState();
        if (confetti != null && step == STEP_DONE) confetti.start();
    }

    /** 检测是否已安装 FCL 或 Zalith Launcher，刷新“已安装启动器”准备项 */
    private void refreshInstalledLaunchers() {
        if (envSub == null) return;
        boolean fcl = isPackageInstalled("com.tungsten.fcl");
        boolean zl = isPackageInstalled("com.movtery.zalithlauncher.v2");
        boolean ok = fcl || zl;
        if (fcl && zl) {
            envSub.setText(R.string.onb_env_installed_both);
        } else if (fcl) {
            envSub.setText(R.string.onb_env_installed_fcl);
        } else if (zl) {
            envSub.setText(R.string.onb_env_installed_zl);
        } else {
            envSub.setText(R.string.onb_env_none);
        }
        envSub.setTextColor(ok ? 0xFF8E939C : 0xFFFF9F0A);
        if (envCheck != null) {
            envCheck.setImageResource(ok ? R.drawable.ic_onb_check_green : R.drawable.ic_onb_check_orange);
        }
    }

    /** 后台真实检测 Root / Shizuku 权限，刷新“Root 或 Shizuku 权限”准备项 */
    private void refreshPrivilegedState() {
        if (permSub == null) return;
        final int token = ++permToken;
        Thread t = new Thread(() -> {
            boolean root = PrivilegedIO.detectRoot();
            boolean shizuku = PrivilegedIO.shizukuGranted();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || token != permToken) return;
                boolean ok = root || shizuku;
                if (root) {
                    permSub.setText(R.string.onb_perm_root);
                } else if (shizuku) {
                    permSub.setText(R.string.onb_perm_shizuku);
                } else {
                    permSub.setText(R.string.onb_perm_none);
                }
                permSub.setTextColor(ok ? 0xFF8E939C : 0xFFFF9F0A);
                if (permCheck != null) {
                    permCheck.setImageResource(ok ? R.drawable.ic_onb_check_green : R.drawable.ic_onb_check_orange);
                }
            });
        }, "onb-perm-check");
        t.start();
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(pkg, 0);
            return info != null && info.applicationInfo != null && info.applicationInfo.enabled;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onPause() {
        if (confetti != null) confetti.stop();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (reversing) return;
        if (step > 0) {
            onBackStep();
            return;
        }
        super.onBackPressed();
    }

    private String readVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.1-beta";
        }
    }

    private void showTerms(int titleRes, int bodyRes) {
        MiuixDialog.show(this, getString(titleRes), getString(bodyRes), "确定", null);
    }

    private void toggleAgreement() {
        agreed = !agreed;
        updateAgreementUi();
    }

    private void updateAgreementUi() {
        agreeRow.setBackgroundResource(agreed ? R.drawable.onb_opt_on : R.drawable.onb_opt_off);
        agreeText.setTextColor(agreed ? 0xFF4C9AFF : 0xFFFFFFFF);
        agreeCircle.setBackgroundResource(agreed ? R.drawable.onb_circle_on : R.drawable.onb_circle_off);
        agreeCheck.setVisibility(agreed ? View.VISIBLE : View.INVISIBLE);
        agreeNext.setBackgroundResource(agreed
                ? R.drawable.onb_btn_pill : R.drawable.onb_btn_pill_disabled);
        agreeNext.setTextColor(agreed ? 0xFF4C9AFF : 0xFF5B5F66);
        agreeNext.setCompoundDrawableTintList(ColorStateList.valueOf(
                agreed ? 0xFF4C9AFF : 0xFF5B5F66));
        agreeNext.setClickable(agreed);
        agreeNext.setFocusable(agreed);
    }

    private void updateChrome() {
        backBtn.setVisibility(step > 0 ? View.VISIBLE : View.INVISIBLE);
        countText.setText((step + 1) + " / " + STEP_COUNT);
        for (int i = 0; i < progressBar.getChildCount(); i++) {
            View seg = progressBar.getChildAt(i);
            seg.setBackgroundResource(i <= step
                    ? R.drawable.onb_progress_on : R.drawable.onb_progress_off);
        }
    }

    /** 切换步骤：整页横向滑动 + 速度驱动运动模糊 + 轻微阻尼回弹 */
    private void goStep(int target) {
        if (target == step || target < 0 || target >= steps.length) return;
        if (target == 0) {
            reverseToSplash();
            return;
        }
        final int prev = step;
        step = target;
        updateChrome();

        final View old = steps[prev];
        final View next = steps[target];
        if (stepAnimator != null) {
            ValueAnimator running = stepAnimator;
            stepAnimator = null;
            running.cancel();
        }
        for (int i = 0; i < steps.length; i++) {
            if (i == prev || i == target || steps[i] == null) continue;
            steps[i].setVisibility(View.GONE);
            steps[i].setTranslationX(0f);
            setMotionBlur(steps[i], 0f);
        }
        if (old == null) {
            next.setVisibility(View.VISIBLE);
            next.setAlpha(1f);
            next.setTranslationX(0f);
            if (target == STEP_DONE) confetti.start();
            return;
        }
        next.setVisibility(View.VISIBLE);
        next.setAlpha(1f);
        next.setTranslationX(0f);
        old.setVisibility(View.VISIBLE);
        old.setTranslationX(0f);

        final float dir = target > prev ? 1f : -1f;
        final float slideW = Math.max(stepHost.getWidth(),
                getResources().getDisplayMetrics().widthPixels);
        final float inFrom = slideW * dir;
        final float outTo = -slideW * dir;
        next.setTranslationX(inFrom);
        final float density = getResources().getDisplayMetrics().density;

        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(380);
        anim.setInterpolator(new OvershootInterpolator(0.55f));
        final float[] st = {inFrom, 0f, 0f}; // 上一帧位移、平滑后模糊半径(px)、上一帧时间(ns)
        anim.addUpdateListener(a -> {
            long now = System.nanoTime();
            float t = (float) a.getAnimatedValue();
            float nx = inFrom * (1f - t);
            float dt = st[2] == 0f ? 0.016f : Math.max(0.004f, (now - st[2]) * 1e-9f);
            float speedDp = Math.abs(nx - st[0]) / density / dt;
            float blurTarget = Math.min(MOTION_BLUR_MAX_DP, speedDp * MOTION_BLUR_FACTOR) * density;
            float blur = st[1] + (blurTarget - st[1]) * 0.55f;
            st[0] = nx;
            st[1] = blur;
            st[2] = now;
            next.setTranslationX(nx);
            old.setTranslationX(outTo * t);
            setMotionBlur(next, blur);
            setMotionBlur(old, blur);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationCancel(Animator a) {
                setMotionBlur(next, 0f);
                setMotionBlur(old, 0f);
            }

            @Override
            public void onAnimationEnd(Animator a) {
                if (step != target) return;
                next.setTranslationX(0f);
                setMotionBlur(next, 0f);
                old.setVisibility(View.GONE);
                old.setTranslationX(0f);
                setMotionBlur(old, 0f);
            }
        });
        stepAnimator = anim;
        anim.start();

        if (target == STEP_DONE) confetti.start();
        else if (prev == STEP_DONE) confetti.stop();
    }

    private void finishOnboarding() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_DONE, true).apply();
        if (confetti != null) confetti.stop();
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    /**
     * 完成页蓝色光晕背景：中心位于屏幕偏上处，由亮蓝向深蓝径向渐变。
     */
    private static final class GlowDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] colors = {
                0xFF2E66C8, 0xFF1D4BA3, 0xFF123379, 0xFF0A2152, 0xFF050F28
        };
        private final float[] stops = {0f, 0.26f, 0.52f, 0.78f, 1f};

        @Override
        public void draw(Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f;
            float cy = h * 0.37f;
            float r = Math.max(w, h) * 0.86f;
            paint.setShader(new RadialGradient(cx, cy, r, colors, stops, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            paint.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }

    // ==================== 运动模糊（API 31+，低版本自动跳过） ====================

    private void setMotionBlur(View v, float radiusPx) {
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

    /** 双向模糊：用于页面由模糊渐清晰（低版本自动跳过） */
    private void setFadeBlur(View v, float radiusPx) {
        if (v == null || Build.VERSION.SDK_INT < 31) return;
        try {
            applyFadeBlurApi31(v, radiusPx);
        } catch (Throwable ignored) {
            try {
                clearMotionBlurApi31(v);
            } catch (Throwable ignored2) {
            }
        }
    }

    @android.annotation.TargetApi(31)
    private static void applyFadeBlurApi31(View v, float radiusPx) {
        if (radiusPx <= 0.35f) {
            v.setRenderEffect(null);
        } else {
            v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    radiusPx, radiusPx, android.graphics.Shader.TileMode.CLAMP));
        }
    }

    private static float smooth(float t) {
        if (t < 0f) t = 0f;
        if (t > 1f) t = 1f;
        return t * t * (3f - 2f * t);
    }
}
