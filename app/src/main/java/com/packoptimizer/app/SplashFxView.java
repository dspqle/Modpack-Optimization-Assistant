package com.packoptimizer.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.Random;

/**
 * 开屏动效绘制视图（连贯的交互序列）：
 * 1) 四周粒子向中心回缩，聚集成白色圆角应用图标；
 * 2) 图标下方淡入蓝色标题，同时纯黑背景渐变为深蓝径向光晕；
 * 3) 屏幕下方浮现一枚深蓝玻璃圆形箭头按钮（→，带柔和呼吸光晕与点击涟漪）；
 * 4) 点击按钮：按钮沿弧线飞向左上角并旋转 180°（→ 变 ←），同时由玻璃质感渐变为深色返回圆钮；
 *    图标与标题同步缩小并飞向顶栏（图标在左、标题在右，颜色过渡到顶栏蓝）；
 * 5) 蓝色背景淡出，底下的下一步页面（内容由模糊渐显）显现，开屏层隐藏。
 */
public class SplashFxView extends View {

    public interface Listener {
        /** 退出转场进行到中段：蓝色背景开始淡出，可揭示并淡入下一页内容 */
        void onExitReveal();

        /** 退出转场完成：可隐藏开屏层 */
        void onExitDone();

        /** 倒放转场过半：背景已完全盖住底层页面，可切回首屏状态 */
        void onReverseReveal();

        /** 倒放完成：已回到可点击的开屏静止画面 */
        void onReverseDone();
    }

    private static final int PHASE_GATHER = 0;
    private static final int PHASE_IDLE = 1;
    private static final int PHASE_EXIT = 2;
    private static final int PHASE_DONE = 3;
    private static final int PHASE_REVERSE = 4;

    private static final long EXIT_DURATION = 580;
    private static final long REVERSE_DURATION = 600;

    private static final int TITLE_COLOR = 0xFF1E52E8;
    private static final int TOP_TITLE_COLOR = 0xFF4C9AFF;

    private static final class Particle {
        float angle, dist, radius, speed;
        int color;
    }

    private final float density;
    private final float scaledDensity;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Matrix matrix = new Matrix();

    private Drawable logo;
    private String title;
    private Particle[] particles;
    private Listener listener;

    private int phase = PHASE_GATHER;
    private float gatherT, logoFade, titleT, bgT, btnT, pressT, exitT, revT;
    private long idleBaseNs;
    private long rippleStartNs;
    private float rippleX, rippleY;
    private boolean started;
    private boolean wantStart;
    private boolean btnInStarted;
    private boolean pressedTouch;
    private boolean exitRevealNotified;
    private boolean reverseRevealNotified;

    private ValueAnimator anim;
    private ValueAnimator btnAnim;
    private ValueAnimator pressAnim;

    // 关键几何参数（居中态）
    private float cx, logoCenterY, logoSize, titleBaseline, textSize, btnY, btnR;

    // 顶栏落点（由 Activity 布局完成后回传，未回传时使用估算值）
    private boolean landingSet;
    private float topIconCx, topIconCy, topIconSize;
    private float topTitleCx, topTitleBaseline, topTitleSize;

    public SplashFxView(Context context) {
        this(context, null);
    }

    public SplashFxView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        setClickable(true);
        setFocusable(true);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        textPaint.setFakeBoldText(true);
        textPaint.setTextSkewX(-0.22f);
        try {
            title = getResources().getString(R.string.onb_app_title);
        } catch (Exception e) {
            title = "";
        }
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** 设置图标/标题飞向顶栏的最终落点（窗口坐标系，与 SplashFxView 左上角对齐） */
    public void setTopLanding(float iconCx, float iconCy, float iconSize,
                              float titleCx, float titleBaseline, float titleTextSize) {
        topIconCx = iconCx;
        topIconCy = iconCy;
        topIconSize = iconSize;
        topTitleCx = titleCx;
        topTitleBaseline = titleBaseline;
        topTitleSize = titleTextSize;
        landingSet = true;
    }

    /** 启动开屏序列（需在视图完成布局后调用，内部自动等待宽度就绪） */
    public void start() {
        if (started) return;
        wantStart = true;
        if (getWidth() > 0) begin();
    }

    private void begin() {
        if (started) return;
        started = true;
        phase = PHASE_GATHER;
        gatherT = 0f;
        logoFade = 0f;
        titleT = 0f;
        bgT = 0f;
        btnT = 0f;
        pressT = 0f;
        exitT = 0f;
        btnInStarted = false;
        pressedTouch = false;
        rippleStartNs = 0;
        cancelAnim();
        updateGeometry();
        ensureParticles();
        playGather();
    }

    /** 直接展示可点击的最终静止画面（从下一步返回首屏时使用，不重播动画） */
    public void showIdle() {
        cancelAnim();
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
        started = true;
        phase = PHASE_IDLE;
        gatherT = 1f;
        logoFade = 1f;
        titleT = 1f;
        bgT = 1f;
        btnT = 1f;
        pressT = 0f;
        exitT = 0f;
        btnInStarted = true;
        pressedTouch = false;
        rippleStartNs = 0;
        idleBaseNs = System.nanoTime();
        updateGeometry();
        invalidate();
    }

    /** 停止所有动画（页面不可见/销毁时调用） */
    public void stop() {
        cancelAnim();
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
    }

    private void cancelAnim() {
        ValueAnimator a = anim;
        anim = null;
        if (a != null) {
            a.removeAllListeners();
            a.cancel();
        }
        ValueAnimator b = btnAnim;
        btnAnim = null;
        if (b != null) {
            b.removeAllListeners();
            b.cancel();
        }
    }

    // ==================== 动画序列 ====================

    private void playGather() {
        cancelAnim();
        ensureParticles();
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(1080);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.addUpdateListener(an -> {
            gatherT = (float) an.getAnimatedValue();
            titleT = 0f;
            bgT = 0f;
            btnT = 0f;
            logoFade = clamp((gatherT - 0.68f) / 0.32f);
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                if (anim != an) return;
                gatherT = 1f;
                logoFade = 1f;
                phase = PHASE_IDLE;
                startTitle();
            }
        });
        anim = a;
        a.start();
    }

    /** 标题淡入并轻微上浮 */
    private void startTitle() {
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(460);
        a.setInterpolator(new DecelerateInterpolator(1.5f));
        a.addUpdateListener(an -> {
            titleT = (float) an.getAnimatedValue();
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                if (anim != an) return;
                titleT = 1f;
                startBg();
            }
        });
        anim = a;
        a.start();
    }

    /** 黑色背景渐变为深蓝径向光晕（同时视进度让底部圆钮入场） */
    private void startBg() {
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(1200);
        a.setInterpolator(new DecelerateInterpolator(1.15f));
        a.addUpdateListener(an -> {
            bgT = (float) an.getAnimatedValue();
            if (bgT > 0.58f && !btnInStarted) startButtonIn();
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                if (anim != an) return;
                bgT = 1f;
                if (!btnInStarted) startButtonIn();
                invalidate();
            }
        });
        anim = a;
        a.start();
    }

    /** 底部玻璃箭头圆钮浮现 */
    private void startButtonIn() {
        if (btnInStarted) return;
        btnInStarted = true;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(560);
        a.setInterpolator(new DecelerateInterpolator(1.7f));
        a.addUpdateListener(an -> {
            btnT = (float) an.getAnimatedValue();
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                if (btnAnim != an) return;
                btnT = 1f;
                idleBaseNs = System.nanoTime();
                invalidate();
            }
        });
        btnAnim = a;
        a.start();
    }

    /** 点击底部圆钮：进入退出转场（按钮飞左上、图标标题飞顶栏、蓝底淡出） */
    private void startExit() {
        if (phase != PHASE_IDLE || btnT < 0.88f) return;
        cancelAnim();
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
        bgT = 1f;
        titleT = 1f;
        btnT = 1f;
        phase = PHASE_EXIT;
        exitT = 0f;
        pressT = 1f;
        pressedTouch = false;
        exitRevealNotified = false;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(EXIT_DURATION);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.addUpdateListener(an -> {
            exitT = (float) an.getAnimatedValue();
            if (!exitRevealNotified && exitT >= 0.54f) {
                exitRevealNotified = true;
                if (listener != null) listener.onExitReveal();
            }
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                if (anim != an) return;
                exitT = 1f;
                phase = PHASE_DONE;
                invalidate();
                if (listener != null) listener.onExitDone();
            }
        });
        anim = a;
        a.start();
    }

    /**
     * 从退出完成态倒放回开屏静止画面（“上一步”返回时使用）：
     * 蓝底回涌覆盖页面 → 图标与标题从顶栏飞回中央放大 → 返回钮沿弧线飞回底部旋回玻璃箭头圆钮。
     */
    public void reverse() {
        if (phase != PHASE_DONE && phase != PHASE_EXIT) return;
        cancelAnim();
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
        if (phase == PHASE_EXIT) exitT = 1f;
        gatherT = 1f;
        logoFade = 1f;
        titleT = 1f;
        bgT = 1f;
        btnT = 1f;
        pressT = 0f;
        revT = 0f;
        phase = PHASE_REVERSE;
        reverseRevealNotified = false;
        idleBaseNs = System.nanoTime();
        invalidate();
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(REVERSE_DURATION);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.addUpdateListener(an -> {
            revT = (float) an.getAnimatedValue();
            if (!reverseRevealNotified && revT >= 0.50f) {
                reverseRevealNotified = true;
                if (listener != null) listener.onReverseReveal();
            }
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                if (anim != an) return;
                revT = 1f;
                exitT = 0f;
                phase = PHASE_IDLE;
                btnT = 1f;
                btnInStarted = true;
                pressT = 0f;
                invalidate();
                if (listener != null) listener.onReverseDone();
            }
        });
        anim = a;
        a.start();
    }

    // ==================== 触摸 ====================

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (phase == PHASE_IDLE && btnT > 0.85f) {
            float x = e.getX(), y = e.getY();
            float d = (float) Math.hypot(x - cx, y - btnY);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (d <= btnR * 1.55f) {
                        pressedTouch = true;
                        rippleStartNs = System.nanoTime();
                        rippleX = x;
                        rippleY = y;
                        animatePress(1f, 110);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (pressedTouch && d > btnR * 1.85f) {
                        pressedTouch = false;
                        animatePress(0f, 170);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (pressedTouch && d <= btnR * 1.85f) {
                        startExit();
                    } else if (pressedTouch) {
                        pressedTouch = false;
                        animatePress(0f, 170);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (pressedTouch) {
                        pressedTouch = false;
                        animatePress(0f, 170);
                    }
                    return true;
                default:
                    return true;
            }
        }
        return true;
    }

    private void animatePress(float target, long duration) {
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
        ValueAnimator a = ValueAnimator.ofFloat(pressT, target);
        a.setDuration(duration);
        a.setInterpolator(new DecelerateInterpolator(1.6f));
        a.addUpdateListener(an -> {
            pressT = (float) an.getAnimatedValue();
            invalidate();
        });
        pressAnim = a;
        a.start();
    }

    // ==================== 几何与粒子 ====================

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) particles = null;
        updateGeometry();
        ensureParticles();
        if (wantStart && !started) begin();
    }

    private void updateGeometry() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        cx = w * 0.5f;
        logoSize = dp(88);
        logoCenterY = h * 0.40f;
        textSize = dp(24);
        textPaint.setTextSize(textSize);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float titleTop = logoCenterY + logoSize * 0.5f + dp(20);
        titleBaseline = titleTop - fm.ascent;
        btnR = dp(29);
        btnY = h * 0.811f;
        if (!landingSet) {
            // 估算落点：与顶栏（paddingTop 6dp + 48dp 行，logo 27dp，间距 8dp，标题 16sp）一致
            float tSize = sp(16);
            textPaint.setTextSize(tSize);
            float tw = textPaint.measureText(title == null ? "" : title);
            float rowW = dp(27) + dp(8) + tw;
            topIconCx = cx - rowW * 0.5f + dp(13.5f);
            topIconCy = dp(30);
            topIconSize = dp(27);
            topTitleCx = cx + rowW * 0.5f - tw * 0.5f;
            Paint.FontMetrics fm16 = textPaint.getFontMetrics();
            topTitleBaseline = dp(30) - (fm16.ascent + fm16.descent) * 0.5f;
            topTitleSize = tSize;
            textPaint.setTextSize(textSize);
        }
    }

    private void ensureParticles() {
        int w = getWidth(), h = getHeight();
        if (particles != null || w <= 0 || h <= 0) return;
        Random rnd = new Random(20251226L);
        int count = 170;
        float maxDist = (float) Math.hypot(w, h) * 0.56f;
        int[] colors = {0xFFFFFFFF, 0xFF4C9AFF, 0xFF9CC8FF, 0xFF7FB4FF, 0xFFD6E6FF};
        particles = new Particle[count];
        for (int i = 0; i < count; i++) {
            Particle p = new Particle();
            p.angle = (float) (rnd.nextFloat() * Math.PI * 2 - Math.PI);
            p.dist = (0.22f + 0.78f * rnd.nextFloat()) * maxDist;
            p.radius = (1.1f + rnd.nextFloat() * 2.3f) * density;
            p.speed = 0.72f + rnd.nextFloat() * 0.55f;
            p.color = colors[rnd.nextInt(colors.length)];
            particles[i] = p;
        }
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) return;
        if (phase == PHASE_DONE) return;
        updateGeometry();
        ensureParticles();

        float fade = bgFadeAlpha();
        // 纯黑底（退出转场时整体淡出，露出下层页面）
        fill.setShader(null);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.BLACK);
        fill.setAlpha((int) (255f * fade));
        canvas.drawRect(0, 0, getWidth(), getHeight(), fill);

        if (bgT > 0.002f && fade > 0.002f) drawBgGradient(canvas, bgT * fade);
        if (phase == PHASE_GATHER && particles != null) drawParticles(canvas);
        drawLogo(canvas);
        drawTitle(canvas);
        drawButton(canvas);
        drawRipple(canvas);

        fill.setAlpha(255);
        stroke.setAlpha(255);
        textPaint.setAlpha(255);

        if (phase == PHASE_IDLE || phase == PHASE_EXIT || phase == PHASE_REVERSE) postInvalidateOnAnimation();
    }

    /** 退出 / 倒放共用的进度：正放 0→1，倒放 1→0 */
    private float exitE() {
        return phase == PHASE_REVERSE ? 1f - revT : exitT;
    }

    private boolean exitDraw() {
        return phase == PHASE_EXIT || phase == PHASE_DONE || phase == PHASE_REVERSE;
    }

    private void drawBgGradient(Canvas canvas, float alpha) {
        int w = getWidth(), h = getHeight();
        // 深蓝径向光晕：中心略偏下，向四周过渡到深海军蓝
        float gcx = w * 0.52f;
        float gcy = h * 0.56f;
        float gr = (float) Math.hypot(w, h) * 0.62f;
        RadialGradient g = new RadialGradient(gcx, gcy, gr,
                new int[]{0xFF162D78, 0xFF11225F, 0xFF0C1A46, 0xFF070F2A},
                new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(g);
        fill.setAlpha((int) (255f * clamp(alpha)));
        canvas.drawRect(0, 0, w, h, fill);
        fill.setShader(null);
        fill.setAlpha(255);
    }

    /** 退出转场中整体底色的淡出系数（倒放时反向渐入） */
    private float bgFadeAlpha() {
        if (phase == PHASE_EXIT || phase == PHASE_REVERSE) {
            return 1f - smooth((exitE() - 0.52f) / 0.44f);
        }
        if (phase == PHASE_DONE) return 0f;
        return 1f;
    }

    private void drawParticles(Canvas canvas) {
        float t = clamp(gatherT);
        float e = t < 0.5f
                ? 4f * t * t * t
                : 1f - (float) Math.pow(-2f * t + 2f, 3f) / 2f;
        fill.setShader(null);
        fill.setStyle(Paint.Style.FILL);
        for (Particle p : particles) {
            float k = Math.min(1f, e * (1f + 0.25f * p.speed));
            float r = p.dist * (1f - k);
            float x = cx + (float) Math.cos(p.angle) * r;
            float y = logoCenterY + (float) Math.sin(p.angle) * r;
            float a = Math.min(1f, r / dp(38)) * 0.95f;
            if (a <= 0.01f) continue;
            float rad = p.radius * (0.4f + 0.6f * Math.min(1f, r / dp(170)));
            fill.setColor(p.color);
            fill.setAlpha((int) (255 * a));
            canvas.drawCircle(x, y, rad, fill);
        }
    }

    private void drawLogo(Canvas canvas) {
        if (logo == null) logo = getResources().getDrawable(R.drawable.ic_onb_logo, null);
        float x, y, size, alpha;
        if (exitDraw()) {
            float eL = exitLogoProgress();
            x = lerp(cx, topIconCx, eL);
            y = lerp(logoCenterY, topIconCy, eL);
            size = lerp(logoSize, topIconSize, eL);
            alpha = 1f;
        } else {
            if (logoFade <= 0.001f) return;
            x = cx;
            y = logoCenterY;
            size = logoSize * logoScale();
            alpha = clamp(logoFade);
        }
        int l = Math.round(x - size * 0.5f);
        int tp = Math.round(y - size * 0.5f);
        int r = Math.round(x + size * 0.5f);
        int b = Math.round(y + size * 0.5f);
        logo.setBounds(l, tp, r, b);
        logo.setAlpha((int) (255 * alpha));
        logo.draw(canvas);
        logo.setAlpha(255);
    }

    /** 回缩聚集成图标时的弹入缩放（仅收集阶段） */
    private float logoScale() {
        if (phase == PHASE_GATHER) {
            float k = clamp(logoFade);
            float c1 = 1.30f, c3 = c1 + 1f;
            float u = k - 1f;
            float back = 1f + c3 * u * u * u + c1 * u * u;
            return 0.64f + 0.36f * back;
        }
        return 1f;
    }

    private void drawTitle(Canvas canvas) {
        if (title == null || title.isEmpty()) return;
        float x, baseline, size, alpha;
        int color;
        if (exitDraw()) {
            float eL = exitLogoProgress();
            x = lerp(cx, topTitleCx, eL);
            baseline = lerp(titleBaseline, topTitleBaseline, eL);
            size = lerp(textSize, topTitleSize, eL);
            color = blendColor(TITLE_COLOR, TOP_TITLE_COLOR, eL);
            alpha = 1f;
        } else {
            if (titleT <= 0.001f) return;
            float e = easeOutCubic(clamp(titleT));
            x = cx;
            baseline = titleBaseline + (1f - e) * dp(10);
            size = textSize;
            color = TITLE_COLOR;
            alpha = smooth(clamp(titleT * 1.15f));
        }
        textPaint.setTextSize(size);
        textPaint.setColor(color);
        textPaint.setAlpha((int) (255 * clamp(alpha)));
        canvas.drawText(title, x, baseline, textPaint);
    }

    // ---------- 底部圆钮 / 飞行箭头 ----------

    private float exitButtonProgress() {
        float u = clamp((exitE() - 0.02f) / 0.30f);
        return 1f - (float) Math.pow(1f - u, 2.8f);
    }

    private float exitLogoProgress() {
        float u = clamp((exitE() - 0.08f) / 0.76f);
        return u * u * (3f - 2f * u);
    }

    private void drawButton(Canvas canvas) {
        if (exitDraw()) {
            float eB = exitButtonProgress();
            // 路径：先沿中线直上，随后向左上弧线滑入返回钮位置（倒放时反向飞回）
            float endX = dp(16) + dp(20);
            float endY = dp(6) + dp(24);
            float c1x = cx;
            float c1y = lerp(btnY, endY, 0.36f);
            float c2x = lerp(cx, endX, 0.07f);
            float c2y = lerp(btnY, endY, 0.82f);
            float x = cubic(cx, c1x, c2x, endX, eB);
            float y = cubic(btnY, c1y, c2y, endY, eB);
            float r = lerp(btnR, dp(20), eB);
            float rot = 180f * eB;
            // 倒放：由深色返回钮渐变为深蓝玻璃圆钮，靠近底部时呼吸光晕同步浮现
            float styleG = phase == PHASE_REVERSE ? eB : 1f;
            if (phase == PHASE_REVERSE && eB < 0.24f) {
                float k = smooth(1f - eB / 0.24f);
                float pulse = 0.5f + 0.5f * (float) Math.sin((System.nanoTime() - idleBaseNs) * 1e-9f * 2.1f);
                drawSoftGlow(canvas, x, y, r * 1.92f, 0xFF6FA0FF, (0.16f + 0.10f * pulse) * k);
            }
            drawButtonBody(canvas, x, y, r, rot, styleG, 1f);
            return;
        }
        if (btnT <= 0.001f) return;
        float e = clamp(btnT);
        float alpha = smooth(clamp(e * 1.25f));
        float scale = 0.82f + 0.18f * easeOutCubic(e);
        float press = clamp(pressT);
        float r = btnR * scale * (1f - 0.055f * press);

        // 入场初始的柔和光晕：让圆钮像由光点聚焦成型
        if (e < 0.999f) {
            float glowA = (1f - e);
            drawSoftGlow(canvas, cx, btnY, r * (2.1f - 0.9f * e), 0xFF8FB8FF, 0.42f * glowA * alpha);
        }
        // 待点击时的轻柔呼吸光晕（画在球体下方，不污染玻璃质感）
        if (e >= 0.999f && press < 0.2f) {
            float time = (System.nanoTime() - idleBaseNs) * 1e-9f;
            float pulse = 0.5f + 0.5f * (float) Math.sin(time * 2.1f);
            drawSoftGlow(canvas, cx, btnY, r * 1.92f, 0xFF6FA0FF, 0.16f + 0.10f * pulse);
        }
        drawButtonBody(canvas, cx, btnY, r, 0f, press, alpha);
    }

    /**
     * 绘制按钮主体。
     *
     * @param styleG 0=深蓝玻璃质感，1=深色返回圆钮质感
     */
    private void drawButtonBody(Canvas canvas, float x, float y, float r, float rot, float styleG, float alpha) {
        float glassA = alpha * (1f - clamp(styleG));
        float darkA = alpha * clamp(styleG);

        if (glassA > 0.004f) {
            canvas.save();
            canvas.rotate(rot, x, y);
            // 玻璃球体：左上偏亮的深蓝径向渐变
            RadialGradient body = new RadialGradient(x - r * 0.30f, y - r * 0.36f, r * 1.75f,
                    new int[]{0xFF2C4276, 0xFF20325F, 0xFF16264C, 0xFF101C3F},
                    new float[]{0f, 0.34f, 0.70f, 1f}, Shader.TileMode.CLAMP);
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(body);
            fill.setAlpha((int) (234f * glassA));
            canvas.drawCircle(x, y, r, fill);
            fill.setShader(null);

            // 边缘折射亮环：高光集中在左上
            SweepGradient sweep = new SweepGradient(x, y,
                    new int[]{0xFFDCE8FF, 0x66B9D2FF, 0x22A9C6FF, 0x66B9D2FF, 0xFFDCE8FF},
                    new float[]{0f, 0.18f, 0.48f, 0.78f, 1f});
            matrix.reset();
            matrix.setRotate(-128f, x, y);
            sweep.setLocalMatrix(matrix);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Math.max(1.2f * density, r * 0.045f));
            stroke.setShader(sweep);
            stroke.setStrokeCap(Paint.Cap.BUTT);
            stroke.setAlpha((int) (205f * glassA));
            canvas.drawCircle(x, y, r * 0.985f, stroke);
            stroke.setShader(null);

            // 内侧暗环，增强折射层次
            stroke.setStrokeWidth(r * 0.07f);
            stroke.setColor(0xFF0A1536);
            stroke.setAlpha((int) (85f * glassA));
            canvas.drawCircle(x, y, r * 0.85f, stroke);
            canvas.restore();
        }

        if (darkA > 0.004f) {
            canvas.save();
            canvas.rotate(rot, x, y);
            fill.setShader(null);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0xFF1C1D20);
            fill.setAlpha((int) (255f * darkA));
            canvas.drawCircle(x, y, r, fill);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Math.max(1.0f * density, r * 0.05f));
            stroke.setColor(0xFF2C2D31);
            stroke.setStrokeCap(Paint.Cap.BUTT);
            stroke.setAlpha((int) (255f * darkA));
            canvas.drawCircle(x, y, r, stroke);
            canvas.restore();
        }

        // 白色箭头（→；按钮旋转时随之旋转，终点指向左 ←）
        canvas.save();
        canvas.rotate(rot, x, y);
        float tail = r * 0.36f;
        float head = r * 0.34f;
        float headBack = r * 0.30f;
        path.reset();
        path.moveTo(x - tail, y);
        path.lineTo(x + tail, y);
        path.moveTo(x + tail - headBack, y - head);
        path.lineTo(x + tail, y);
        path.lineTo(x + tail - headBack, y + head);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(2.0f * density, r * 0.10f));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(0xFFFFFFFF);
        stroke.setAlpha((int) (255f * alpha));
        canvas.drawPath(path, stroke);
        canvas.restore();
    }

    private void drawSoftGlow(Canvas canvas, float x, float y, float r, int color, float alpha) {
        if (alpha <= 0.004f) return;
        int c = color & 0x00FFFFFF;
        RadialGradient g = new RadialGradient(x, y, r,
                new int[]{c | 0x66000000, c | 0x22000000, c},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(g);
        fill.setAlpha((int) (255f * clamp(alpha)));
        canvas.drawCircle(x, y, r, fill);
        fill.setShader(null);
        fill.setAlpha(255);
    }

    private void drawRipple(Canvas canvas) {
        if (phase == PHASE_IDLE) {
            if (rippleStartNs != 0) {
                long dt = System.nanoTime() - rippleStartNs;
                float p = dt / 300_000_000f;
                if (p >= 1f) {
                    rippleStartNs = 0;
                } else {
                    float e = easeOutCubic(p);
                    // 按下即时的半透明高光点
                    fill.setShader(null);
                    fill.setStyle(Paint.Style.FILL);
                    fill.setColor(0xFFFFFFFF);
                    fill.setAlpha((int) (70f * (1f - p)));
                    canvas.drawCircle(rippleX, rippleY, dp(7) + dp(6) * e, fill);
                    // 扩散涟漪环
                    stroke.setStyle(Paint.Style.STROKE);
                    stroke.setStrokeWidth(dp(1.6f));
                    stroke.setColor(0xFFBBD6FF);
                    stroke.setAlpha((int) (150f * (1f - p)));
                    canvas.drawCircle(rippleX, rippleY, dp(10) + dp(30) * e, stroke);
                }
            }
        } else if (phase == PHASE_EXIT) {
            // 起点处残留的按压缩小光点
            float p = clamp(exitT / 0.5f);
            if (p < 1f) {
                fill.setShader(null);
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(0xFF93A4C8);
                fill.setAlpha((int) (110f * (1f - p)));
                canvas.drawCircle(cx, btnY, dp(8f) * (1f - 0.4f * p), fill);
            }
        }
    }

    // ==================== 工具 ====================

    private float dp(float v) {
        return v * density;
    }

    private float sp(float v) {
        return v * scaledDensity;
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float smooth(float t) {
        t = clamp(t);
        return t * t * (3f - 2f * t);
    }

    private static float easeOutCubic(float t) {
        t = clamp(t);
        float u = 1f - t;
        return 1f - u * u * u;
    }

    /** 三次贝塞尔曲线（一维） */
    private static float cubic(float p0, float p1, float p2, float p3, float t) {
        float u = 1f - t;
        return u * u * u * p0 + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * p3;
    }

    private static int blendColor(int c1, int c2, float t) {
        t = clamp(t);
        int a = (int) Math.round(Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * t);
        int r = (int) Math.round(Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t);
        int g = (int) Math.round(Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t);
        int b = (int) Math.round(Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t);
        return Color.argb(a, r, g, b);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnim();
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
        super.onDetachedFromWindow();
    }
}
