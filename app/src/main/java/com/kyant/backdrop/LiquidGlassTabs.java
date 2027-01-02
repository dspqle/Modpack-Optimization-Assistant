package com.kyant.backdrop;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 仿 Miuix 0.9.4 IosLiquidGlassNavigationBar（改编自 Kyant0/AndroidLiquidGlass，Apache 2.0）的底部导航胶囊。
 * <ul>
 * <li>整栏：玻璃胶囊（vibrancy + 4dp 模糊 + 24dp/24dp 折射透镜 + 边缘高光 + 40% 表面着色），
 *     按压时整栏按 {@code 1 + 16dp / width} 轻微鼓起</li>
 * <li>选中指示器：静止时为 56dp 高的 10% 对比色胶囊；按下后膨胀为 {@code 78/56 ≈ 1.393×} 的大圆球
 *     （高 78dp，略高于 64dp 导航栏），同时出现透镜折射（10dp / 14dp + 色散 0.5 + 深度效应）、
 *     高光与 8dp 内阴影，并在松手后先滑到目标栏、再以欠阻尼弹簧收回</li>
 * <li>动效：位移 / 按压 1000 刚度阻尼 1.0；缩放 X 250 刚度阻尼 0.6、Y 250 刚度阻尼 0.7；
 *     拖动速度驱动液态拉伸；按住拖拽时整栏朝手指方向轻微偏移（单轴最多 7dp，tanh 缓入，松手过冲回弹）；
 *     手指落点有可交互柔光点</li>
 * <li>支持点击选中、按住拖动切换、松手回弹；可通过 {@link MotionConfig} 关闭玻璃或动效</li>
 * </ul>
 */
public class LiquidGlassTabs extends FrameLayout {

    public interface Listener {
        void onSelect(int slot);
    }

    private static final float PRESSED_SCALE = 78f / 56f;
    private static final float ICON_PRESS_SCALE = 1.18f;
    /** 按住拖拽时整条导航栏朝手指方向偏移的最大距离（dp） */
    private static final float DRAG_OFFSET_MAX_DP = 7f;
    private static final float DRAG_OFFSET_GAIN = 0.09f;

    private final float density;
    private final LiquidGlassRenderer renderer;
    private final LiquidGlassRenderer indicatorRenderer;
    private final int touchSlop;
    private LiquidGlassStyle style = new LiquidGlassStyle();
    private LiquidGlassRenderer.Backdrop backdrop;
    private Listener listener;

    private int selected = 0;
    private float indicatorPos = 0f;
    private float pressProgress = 0f;
    private float scaleX = 1f;
    private float scaleY = 1f;
    private float spotProgress = 0f;
    private float spotX = 0f;
    private float spotY = 0f;

    // 弹簧物理：与 Miuix DampedDragAnimation 一致的参数（按动效强度整体缩放刚度）
    private final Spring posSpring = new Spring(0f);
    private final Spring pressSpring = new Spring(0f);
    private final Spring scaleXSpring = new Spring(1f);
    private final Spring scaleYSpring = new Spring(1f);
    private final Spring offsetXSpring = new Spring(0f);    // 整栏跟随手指的轻微偏移（px，缠绕式缓动）
    private final Spring offsetYSpring = new Spring(0f);
    private final Spring spotProgressSpring = new Spring(0f);
    private final Spring spotXSpring = new Spring(0f);
    private final Spring spotYSpring = new Spring(0f);

    private boolean pressed = false;
    private boolean dragging = false;
    private int downTab = -1;
    private int lastDragTab = -1;
    /** 每个栏目的固定宽度（dp），导航栏整体按内容宽度收缩，保持紧凑 */
    private static final float TAB_WIDTH_DP = 64f;
    private float downX, downY;
    private float downSpotX, downSpotY;
    private float downOffsetX, downOffsetY;
    private boolean pendingRelease = false;
    private boolean motionWasEnabled = true;

    private boolean frameScheduled = false;
    private long lastFrameNanos = 0L;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            frameScheduled = false;
            float dt;
            if (lastFrameNanos == 0L) {
                dt = 1f / 60f;
            } else {
                dt = (frameTimeNanos - lastFrameNanos) / 1_000_000_000f;
            }
            lastFrameNanos = frameTimeNanos;
            dt = Math.max(0.0005f, Math.min(0.032f, dt));
            step(dt);
        }
    };

    private final RectF glassBounds = new RectF();
    private final RectF indicatorBounds = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private RadialGradient spotShader;
    private final Matrix spotMatrix = new Matrix();
    private float spotShaderRadius;

    public LiquidGlassTabs(Context context) {
        this(context, null);
    }

    public LiquidGlassTabs(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        renderer = new LiquidGlassRenderer(density);
        indicatorRenderer = new LiquidGlassRenderer(density);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        configureSprings();
        setWillNotDraw(false);
        setClipToPadding(false);
        setClipChildren(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        spotPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                if (view.getWidth() > 0 && view.getHeight() > 0) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                            view.getHeight() * 0.5f);
                }
            }
        });
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setBackdrop(LiquidGlassRenderer.Backdrop backdrop) {
        this.backdrop = backdrop;
        invalidate();
    }

    public void setGlassStyle(LiquidGlassStyle style) {
        this.style = style == null ? new LiquidGlassStyle() : style.copy();
        applyTabScales();
        invalidate();
    }

    public LiquidGlassStyle getGlassStyle() {
        return style;
    }

    /** 添加一个导航标签（等宽平分） */
    public void addTab(View label) {
        addView(label, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        int idx = indexOfChild(child);
        child.setSelected(selected == idx);
        applyTabScales();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopFrameLoop();
        renderer.release();
        indicatorRenderer.release();
        super.onDetachedFromWindow();
    }

    public void setSelectedIndex(int index) {
        int n = getChildCount();
        if (index < 0 || index >= n) return;
        boolean changed = index != selected;
        selected = index;
        for (int i = 0; i < n; i++) {
            getChildAt(i).setSelected(i == index);
        }
        if (changed) bounceLabel(index);
        boolean motion = MotionConfig.navMotionEnabled && isEnabled();
        // 按住 / 拖动期间由触摸流程控制指示器，这里只同步选中状态，避免重置动画造成卡顿
        if (pressed || dragging) {
            applyTabScales();
            invalidate();
            if (motion) startFrameLoop();
            return;
        }
        if (!motion) {
            snapTo(index);
            return;
        }
        boolean alreadyThere = Math.abs(posSpring.value - index) < 0.0005f
                && Math.abs(posSpring.target - index) < 0.0005f
                && Math.abs(offsetXSpring.value) < 0.15f
                && Math.abs(offsetYSpring.value) < 0.15f
                && pressProgress < 0.0005f && !pressed;
        if (alreadyThere) {
            snapTo(index);
            return;
        }
        // 对应 Miuix activateTab -> DampedDragAnimation.animateToValue(index)
        animateToValue(index);
    }

    /** 选中 / 滑过栏目时给图标一个弹性放大回弹（文字保持不动） */
    private void bounceLabel(int index) {
        if (!MotionConfig.navMotionEnabled) return;
        View child = index >= 0 && index < getChildCount() ? getChildAt(index) : null;
        if (child instanceof Label) {
            ((Label) child).bounceIcon();
            startFrameLoop();
        }
    }

    public int getSelectedIndex() {
        return selected;
    }

    private void configureSprings() {
        float k = MotionConfig.level == 0 ? 0.65f : MotionConfig.level == 2 ? 1.45f : 1f;
        posSpring.set(1000f * k, 1f, 0.0008f);
        pressSpring.set(1000f * k, 1f, 0.0008f);
        scaleXSpring.set(250f * k, 0.6f, 0.0008f);
        scaleYSpring.set(250f * k, 0.7f, 0.0008f);
        offsetXSpring.set(480f * k, 0.6f, 0.15f);
        offsetYSpring.set(480f * k, 0.6f, 0.15f);
        spotProgressSpring.set(300f * k, 0.5f, 0.0008f);
        spotXSpring.set(300f * k, 0.5f, 0.4f);
        spotYSpring.set(300f * k, 0.5f, 0.4f);
    }

    private void startFrameLoop() {
        if (frameScheduled) return;
        frameScheduled = true;
        lastFrameNanos = 0L;
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    private void stopFrameLoop() {
        if (!frameScheduled) return;
        frameScheduled = false;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
    }

    private float releaseThreshold() {
        return Math.max(0.02f, (tabCount() - 1) * 0.025f);
    }

    private void press() {
        pressSpring.animateTo(1f);
        scaleXSpring.animateTo(PRESSED_SCALE);
        scaleYSpring.animateTo(PRESSED_SCALE);
    }

    /** 松手后先等指示器滑到目标位置附近，再收回按压膨胀与缩放（Miuix release 延迟语义） */
    private void beginRelease() {
        pendingRelease = false;
        pressSpring.animateTo(0f);
        scaleXSpring.animateTo(1f);
        scaleYSpring.animateTo(1f);
        startFrameLoop();
    }

    private void animateToValue(float target) {
        configureSprings();
        pendingRelease = false;
        press();
        posSpring.animateTo(target);
        offsetXSpring.animateTo(0f);
        offsetYSpring.animateTo(0f);
        pendingRelease = true;
        startFrameLoop();
    }

    private void snapTo(int index) {
        stopFrameLoop();
        pendingRelease = false;
        pressed = false;
        dragging = false;
        downTab = -1;
        posSpring.snapTo(index);
        pressSpring.snapTo(0f);
        scaleXSpring.snapTo(1f);
        scaleYSpring.snapTo(1f);
        offsetXSpring.snapTo(0f);
        offsetYSpring.snapTo(0f);
        setTranslationX(0f);
        setTranslationY(0f);
        spotProgressSpring.snapTo(0f);
        indicatorPos = index;
        pressProgress = 0f;
        scaleX = 1f;
        scaleY = 1f;
        spotProgress = 0f;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof Label) ((Label) child).resetIcon();
        }
        applyTabScales();
        invalidate();
    }

    private void startSpot(float x, float y) {
        downSpotX = x;
        downSpotY = y;
        spotXSpring.snapTo(x);
        spotYSpring.snapTo(y);
        spotX = x;
        spotY = y;
        spotProgressSpring.animateTo(1f);
        startFrameLoop();
    }

    private void releaseSpot() {
        spotProgressSpring.animateTo(0f);
        spotXSpring.animateTo(downSpotX);
        spotYSpring.animateTo(downSpotY);
        startFrameLoop();
    }

    private void step(float dt) {
        if (pendingRelease && Math.abs(posSpring.value - posSpring.target) < releaseThreshold()) {
            beginRelease();
        }
        boolean active = posSpring.update(dt);
        active |= pressSpring.update(dt);
        active |= scaleXSpring.update(dt);
        active |= scaleYSpring.update(dt);
        active |= offsetXSpring.update(dt);
        active |= offsetYSpring.update(dt);
        active |= spotProgressSpring.update(dt);
        active |= spotXSpring.update(dt);
        active |= spotYSpring.update(dt);

        indicatorPos = posSpring.value;
        pressProgress = Math.max(0f, Math.min(1f, pressSpring.value));
        scaleX = scaleXSpring.value;
        scaleY = scaleYSpring.value;
        setTranslationX(offsetXSpring.value);
        setTranslationY(offsetYSpring.value);
        spotProgress = Math.max(0f, Math.min(1f, spotProgressSpring.value));
        spotX = spotXSpring.value;
        spotY = spotYSpring.value;

        if (pressSpring.target <= 0.0005f && pressProgress <= 0.0008f) {
            pressProgress = 0f;
            pressSpring.snapTo(0f);
        }
        if (spotProgressSpring.target <= 0.0005f && spotProgress <= 0.0008f) {
            spotProgress = 0f;
            spotProgressSpring.snapTo(0f);
        }
        applyTabScales();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof Label) {
                if (((Label) child).stepIcon(dt)) active = true;
            }
        }
        invalidate();
        if (active) startFrameLoop();
    }

    /** 整栏跟随手指的软偏移：位移越大越接近上限，永不越界 */
    private float softOffset(float dragPx, float maxPx) {
        return maxPx * (float) Math.tanh(dragPx * DRAG_OFFSET_GAIN / maxPx);
    }

    private void setDragOffset(float tx, float ty) {
        offsetXSpring.snapTo(tx);
        offsetYSpring.snapTo(ty);
        setTranslationX(tx);
        setTranslationY(ty);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int n = getChildCount();
        int wMode = MeasureSpec.getMode(widthMeasureSpec);
        int wSize = MeasureSpec.getSize(widthMeasureSpec);
        int targetWidth;
        if (wMode == MeasureSpec.EXACTLY) {
            targetWidth = wSize;
        } else {
            int avail = wMode == MeasureSpec.UNSPECIFIED
                    ? Math.round(360 * density) : wSize;
            int contentW = Math.round(TAB_WIDTH_DP * density) * Math.max(1, n);
            targetWidth = Math.min(avail, contentW + getPaddingLeft() + getPaddingRight());
        }
        int desiredH = Math.round(64 * density);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int hSize = MeasureSpec.getSize(heightMeasureSpec);
        int h;
        if (hMode == MeasureSpec.EXACTLY) {
            h = hSize;
        } else if (hMode == MeasureSpec.AT_MOST) {
            h = Math.min(desiredH, hSize);
        } else {
            h = desiredH;
        }
        setMeasuredDimension(targetWidth, h);

        int contentW = Math.max(0, targetWidth - getPaddingLeft() - getPaddingRight());
        int contentH = Math.max(0, h - getPaddingTop() - getPaddingBottom());
        if (n == 0) return;
        int each = contentW / n;
        for (int i = 0; i < n; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int cw = i == n - 1 ? contentW - each * (n - 1) : each;
            child.measure(MeasureSpec.makeMeasureSpec(Math.max(0, cw), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(contentH, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int n = getChildCount();
        int x = getPaddingLeft();
        for (int i = 0; i < n; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int w = child.getMeasuredWidth();
            child.layout(x, getPaddingTop(), x + w, getPaddingTop() + child.getMeasuredHeight());
            x += w;
        }
    }

    private int tabCount() {
        return getChildCount();
    }

    private float contentWidth() {
        return Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight());
    }

    private float tabWidth() {
        int n = tabCount();
        return n == 0 ? contentWidth() : contentWidth() / n;
    }

    private void drawIndicator(Canvas canvas, int w, int h) {
        int n = tabCount();
        if (n <= 0) return;
        float left = getPaddingLeft() + indicatorPos * tabWidth();
        float width = tabWidth();
        float top = getPaddingTop();
        float bottom = h - getPaddingBottom();
        if (bottom <= top) return;
        indicatorBounds.set(left, top, left + width, bottom);

        // 拖动速度驱动的液态拉伸（Miuix: v = velocity / span / 10）
        float velocity = posSpring.velocity / Math.max(1, n - 1) / 10f;
        float vx = clamp(velocity * 0.75f, -0.2f, 0.2f);
        float vy = clamp(velocity * 0.25f, -0.2f, 0.2f);
        float sx = scaleX / (1f - vx);
        float sy = scaleY * (1f - vy);
        float cx = indicatorBounds.centerX();
        float cy = indicatorBounds.centerY();
        int save = canvas.save();
        if (Math.abs(sx - 1f) > 0.0005f || Math.abs(sy - 1f) > 0.0005f) {
            canvas.scale(sx, sy, cx, cy);
        }
        indicatorRenderer.drawIndicator(canvas, indicatorBounds, style, backdrop,
                pressProgress, MotionConfig.glassEnabled);
        canvas.restoreToCount(save);
    }

    private void drawTouchSpot(Canvas canvas, int w, int h) {
        float p = spotProgress;
        if (p <= 0.01f || !MotionConfig.glassEnabled) return;
        int save = canvas.save();
        clipPath.reset();
        clipPath.addRoundRect(0f, 0f, w, h, h * 0.5f, h * 0.5f, Path.Direction.CW);
        canvas.clipPath(clipPath);
        // 整栏 6% 白色提亮 + 以手指为中心的柔光点（相当于 Miuix InteractiveHighlight 的 Plus 叠加）
        spotPaint.setShader(null);
        spotPaint.setColor(Color.WHITE);
        spotPaint.setAlpha(Math.round(255 * 0.06f * p));
        canvas.drawRect(0f, 0f, w, h, spotPaint);
        float cx = clamp(spotX, 0f, w);
        float cy = clamp(spotY, 0f, h);
        float radius = Math.max(1f, Math.min(w, h) * 1.2f);
        ensureSpotShader(radius);
        spotMatrix.setTranslate(cx, cy);
        spotShader.setLocalMatrix(spotMatrix);
        spotPaint.setShader(spotShader);
        spotPaint.setAlpha(Math.round(255 * 0.12f * p));
        canvas.drawRect(0f, 0f, w, h, spotPaint);
        spotPaint.setShader(null);
        canvas.restoreToCount(save);
    }

    private void ensureSpotShader(float radius) {
        if (spotShader == null || Math.abs(spotShaderRadius - radius) > 0.5f) {
            spotShaderRadius = radius;
            spotShader = new RadialGradient(0f, 0f, radius,
                    new int[]{0xFFFFFFFF, 0xFFFFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            super.dispatchDraw(canvas);
            return;
        }
        float barScale = 1f + (16f * density / Math.max(1f, w)) * pressProgress;
        int save = canvas.save();

        // 1) 整栏玻璃 + 手指柔光 + 图标文字（按压时整栏轻微鼓起）
        canvas.save();
        if (Math.abs(barScale - 1f) > 0.0005f) {
            canvas.scale(barScale, barScale, w * 0.5f, h * 0.5f);
        }
        glassBounds.set(0f, 0f, w, h);
        renderer.drawGlass(canvas, glassBounds, h * 0.5f, style, backdrop,
                MotionConfig.glassEnabled);
        drawTouchSpot(canvas, w, h);
        canvas.restore();

        // 2) 选中指示器，再绘制图标文字（按下时图标文字在球体玻璃之上并随按压放大）
        drawIndicator(canvas, w, h);
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    /** 刷新标签配色与按压缩放：静止时选中项为强调色，按压时球体所在项为强调色并放大 */
    private void applyTabScales() {
        boolean pressing = pressProgress > 0.001f;
        int active = Math.round(indicatorPos);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof Label) {
                boolean accent = pressing ? i == active : i == selected;
                boolean underBall = pressing && i == active;
                int color = accent ? style.accent : style.foreground;
                float alpha = accent ? 1f : 0.62f;
                float p = underBall ? Math.min(1f, pressProgress) : 0f;
                ((Label) child).applyTabState(color, alpha, p);
            }
        }
    }

    /** 供外部在配色 / 风格变化后立即刷新标签外观 */
    public void refreshTints() {
        applyTabScales();
        invalidate();
    }

    private int tabIndexAt(float x) {
        int n = tabCount();
        if (n <= 0) return -1;
        float cx = x - getPaddingLeft();
        if (cx < 0 || cx > contentWidth()) return -1;
        int idx = (int) (cx / tabWidth());
        return Math.max(0, Math.min(n - 1, idx));
    }

    private static float clamp(float v, float min, float max) {
        return v < min ? min : (v > max ? max : v);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (!isEnabled()) return true;
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        // localX/Y 为视图自身绘制坐标（用于柔光点）；x/y 补偿整栏位移后得到布局坐标（用于拖拽计算）
        float localX = e.getX();
        float localY = e.getY();
        float x = localX + getTranslationX();
        float y = localY + getTranslationY();
        boolean motion = MotionConfig.navMotionEnabled;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int n = tabCount();
                if (n <= 0) return false;
                int tab = tabIndexAt(x);
                if (tab < 0) return false;
                downTab = tab;
                downX = x;
                downY = y;
                downSpotX = localX;
                downSpotY = localY;
                // 冻结在当前偏移处，拖拽从当前位置继续，避免快速连按时跳变
                downOffsetX = getTranslationX();
                downOffsetY = getTranslationY();
                offsetXSpring.snapTo(downOffsetX);
                offsetYSpring.snapTo(downOffsetY);
                pressed = true;
                dragging = false;
                lastDragTab = selected;
                pendingRelease = false;
                setPressed(true);
                configureSprings();
                if (motion) {
                    press();
                    posSpring.animateTo(tab);
                    startSpot(localX, localY);
                    startFrameLoop();
                } else {
                    stopFrameLoop();
                    pressSpring.snapTo(1f);
                    pressProgress = 1f;
                    scaleXSpring.snapTo(PRESSED_SCALE);
                    scaleYSpring.snapTo(PRESSED_SCALE);
                    scaleX = PRESSED_SCALE;
                    scaleY = PRESSED_SCALE;
                    posSpring.snapTo(tab);
                    indicatorPos = tab;
                    applyTabScales();
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!pressed) return false;
                float dx = x - downX;
                float dy = y - downY;
                if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                    dragging = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                }
                int n = tabCount();
                float target = clamp(downTab + dx / tabWidth(), 0f, Math.max(0, n - 1));
                // 长按拖拽时整条导航栏朝手指方向轻微偏移（单轴最多 7dp，越远越钝）
                float maxOff = DRAG_OFFSET_MAX_DP * density;
                float offsetTx = clamp(downOffsetX + softOffset(dx, maxOff), -maxOff, maxOff);
                float offsetTy = clamp(downOffsetY + softOffset(dy, maxOff), -maxOff, maxOff);
                setDragOffset(offsetTx, offsetTy);
                if (motion) {
                    posSpring.animateTo(target);
                    spotXSpring.snapTo(localX);
                    spotYSpring.snapTo(localY);
                    startFrameLoop();
                } else {
                    indicatorPos = target;
                    posSpring.snapTo(target);
                    applyTabScales();
                    invalidate();
                }
                // 拖动指示框经过其它栏目时立即切换到对应页面
                if (dragging) {
                    int tab = Math.round(target);
                    if (tab != lastDragTab) {
                        lastDragTab = tab;
                        if (tab != selected) {
                            View child = getChildAt(tab);
                            if (child != null && child.hasOnClickListeners()) {
                                child.performClick();
                            } else {
                                setSelectedIndex(tab);
                                if (listener != null) listener.onSelect(tab);
                            }
                        }
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (!pressed) return false;
                pressed = false;
                setPressed(false);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                int n = tabCount();
                int target = dragging
                        ? Math.max(0, Math.min(n - 1, Math.round(posSpring.target)))
                        : downTab;
                dragging = false;
                downTab = -1;
                lastDragTab = -1;
                boolean changed = target >= 0 && target < n && target != selected;
                if (changed) {
                    // 先通知外部切页；MainActivity.selectTab 会调用 setSelectedIndex -> animateToValue
                    View child = getChildAt(target);
                    if (child != null && child.hasOnClickListeners()) {
                        child.performClick();
                    } else {
                        setSelectedIndex(target);
                        if (listener != null) listener.onSelect(target);
                    }
                }
                if (motion) {
                    // 点击当前项或外部未接管选中时，仍确保指示器滑回选中位置并在到达后收回
                    posSpring.animateTo(selected);
                    pendingRelease = true;
                    offsetXSpring.animateTo(0f);
                    offsetYSpring.animateTo(0f);
                    releaseSpot();
                    startFrameLoop();
                } else {
                    snapTo(selected);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                if (!pressed) return false;
                pressed = false;
                dragging = false;
                downTab = -1;
                lastDragTab = -1;
                setPressed(false);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (motion) {
                    posSpring.animateTo(selected);
                    pendingRelease = true;
                    offsetXSpring.animateTo(0f);
                    offsetYSpring.animateTo(0f);
                    releaseSpot();
                    startFrameLoop();
                } else {
                    snapTo(selected);
                }
                return true;
            }
            default:
                return super.onTouchEvent(e);
        }
    }

    /** 设置页「APP动效」变化后调用：立即停止动画并对齐到对应状态 */
    public void onMotionSettingsChanged() {
        boolean enabled = MotionConfig.navMotionEnabled;
        configureSprings();
        if (!enabled) {
            motionWasEnabled = false;
            snapTo(selected);
            return;
        }
        if (!motionWasEnabled) {
            // 从关闭切回开启：把弹簧对齐到当前静态字段，避免跳变
            posSpring.snapTo(indicatorPos);
            pressSpring.snapTo(pressProgress);
            scaleXSpring.snapTo(scaleX);
            scaleYSpring.snapTo(scaleY);
            offsetXSpring.snapTo(getTranslationX());
            offsetYSpring.snapTo(getTranslationY());
            spotProgressSpring.snapTo(spotProgress);
            spotXSpring.snapTo(spotX);
            spotYSpring.snapTo(spotY);
        }
        motionWasEnabled = true;
        invalidate();
    }

    /** 一维阻尼弹簧（半隐式欧拉，按 2ms 子步积分） */
    private static final class Spring {
        float value;
        float target;
        float velocity;
        float stiffness = 1000f;
        float dampingRatio = 1f;
        float epsilon = 0.0008f;

        Spring(float value) {
            this.value = value;
            this.target = value;
        }

        void set(float stiffness, float dampingRatio, float epsilon) {
            this.stiffness = stiffness;
            this.dampingRatio = dampingRatio;
            this.epsilon = epsilon;
        }

        void animateTo(float target) {
            this.target = target;
        }

        void snapTo(float value) {
            this.value = value;
            this.target = value;
            this.velocity = 0f;
        }

        boolean isActive() {
            return Math.abs(value - target) > epsilon || Math.abs(velocity) > epsilon * 10f;
        }

        boolean update(float dt) {
            if (!isActive()) {
                value = target;
                velocity = 0f;
                return false;
            }
            float damping = 2f * dampingRatio * (float) Math.sqrt(stiffness);
            int steps = Math.max(1, Math.min(16, (int) Math.ceil(dt / 0.002f)));
            float h = dt / steps;
            for (int i = 0; i < steps; i++) {
                float accel = stiffness * (target - value) - damping * velocity;
                velocity += accel * h;
                value += velocity * h;
            }
            if (Math.abs(value - target) <= epsilon && Math.abs(velocity) <= epsilon * 10f) {
                value = target;
                velocity = 0f;
                return false;
            }
            return true;
        }
    }

    /**
     * 导航标签容器：垂直排列图标与文字；文字始终不缩放，仅在按压/选中时给图标做弹性动画
     */
    public static class Label extends LinearLayout {
        private ImageView icon;
        private TextView text;
        private float pressProgress;
        private float iconPress;
        private final Spring iconSpring = new Spring(1f);
        private int lastColor = Integer.MIN_VALUE;
        private float lastAlpha = -1f;
        private float lastAppliedScale = -1f;

        public Label(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setClipChildren(false);
            setClickable(true);
            setFocusable(true);
            iconSpring.set(520f, 0.42f, 0.0006f);
        }

        @Override
        public void addView(View child, int index, ViewGroup.LayoutParams params) {
            super.addView(child, index, params);
            if (child instanceof ImageView) {
                icon = (ImageView) child;
            } else if (child instanceof TextView) {
                text = (TextView) child;
            }
            applyIcon();
        }

        /** 选中 / 滑过时图标从略小状态弹性放大回原尺寸 */
        void bounceIcon() {
            if (icon == null) return;
            iconSpring.value = 0.78f;
            iconSpring.velocity = 1.3f;
            iconSpring.target = 1f;
            applyIcon();
        }

        boolean stepIcon(float dt) {
            if (icon == null) return false;
            boolean active = iconSpring.update(dt);
            applyIcon();
            return active;
        }

        void resetIcon() {
            iconSpring.snapTo(1f);
            pressProgress = 0f;
            iconPress = 0f;
            applyIcon();
        }

        void applyTabState(int color, float alpha, float pressProgress) {
            if (color != lastColor) {
                lastColor = color;
                if (icon != null) icon.setColorFilter(color);
                if (text != null) text.setTextColor(color);
            }
            if (Math.abs(alpha - lastAlpha) > 0.001f) {
                lastAlpha = alpha;
                setAlpha(alpha);
            }
            this.pressProgress = pressProgress;
            if (Math.abs(this.iconPress - pressProgress) >= 0.0005f) {
                this.iconPress = pressProgress;
                applyIcon();
            }
        }

        private void applyIcon() {
            if (icon == null) return;
            float s = iconSpring.value * (1f + (ICON_PRESS_SCALE - 1f) * pressProgress);
            if (Math.abs(s - lastAppliedScale) < 0.0005f) return;
            lastAppliedScale = s;
            icon.setScaleX(s);
            icon.setScaleY(s);
        }
    }
}
