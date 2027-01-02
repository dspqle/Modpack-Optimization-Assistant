package com.kyant.backdrop;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.CompoundButton;

/**
 * AndroidLiquidGlass（Kyant0/Backdrop）风格液态玻璃开关。
 * <ul>
 * <li>轨道：64×28dp 胶囊，颜色随开关进度在灰 / 绿之间渐变（浅色 #34C759，深色 #30D158）</li>
 * <li>滑块：40×24dp 白色胶囊，带高光、阴影、按压拉伸与速度形变，支持拖动切换</li>
 * <li>关闭「APP动效 → 开关动效」后立即切换无动画</li>
 * </ul>
 */
public class LiquidToggleView extends CompoundButton {

    private final float density;
    private final int touchSlop;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF thumbRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();
    private Shader thumbFillShader;
    private Shader thumbHighlightShader;
    private float shaderThumbW = -1f;
    private float shaderThumbH = -1f;

    private boolean initialized;
    private float fraction = 0f;
    private float press = 0f;
    private float stretchX = 1f;
    private float stretchY = 1f;

    private ValueAnimator fractionAnimator;
    private ValueAnimator pressAnimator;
    private ValueAnimator stretchAnimator;

    private boolean pressed = false;
    private boolean dragging = false;
    private float downX = 0f;
    private float downFraction = 0f;
    private float lastMoveX = 0f;

    public LiquidToggleView(Context context) {
        this(context, null);
    }

    public LiquidToggleView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClickable(true);
        setFocusable(true);
        setBackground(null);
        setButtonDrawable(null);
        setWillNotDraw(false);
        initialized = true;
        fraction = isChecked() ? 1f : 0f;
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = checked != isChecked();
        super.setChecked(checked);
        if (!initialized) return;
        float target = checked ? 1f : 0f;
        if (changed || Math.abs(fraction - target) > 0.0001f) {
            if (MotionConfig.toggleMotionEnabled && isAttachedToWindow()) {
                animateFractionTo(target);
            } else {
                cancelFractionAnimator();
                fraction = target;
                invalidate();
            }
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = Math.round(64f * density);
        int desiredH = Math.round(28f * density);
        setMeasuredDimension(resolveSizeAndState(Math.max(desiredW, getSuggestedMinimumWidth()),
                widthMeasureSpec, 0), resolveSizeAndState(Math.max(desiredH, getSuggestedMinimumHeight()),
                heightMeasureSpec, 0));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        float f = Math.max(0f, Math.min(1f, fraction));
        // 轨道
        int offColor = night ? 0x5C787880 : 0x33787878;
        int onColor = night ? 0xFF30D158 : 0xFF34C759;
        int track = blendColor(offColor, onColor, f);
        float r = h * 0.5f;
        trackRect.set(0f, 0f, w, h);
        paint.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(track);
        canvas.drawRoundRect(trackRect, r, r, paint);
        // 轨道边缘轻微内阴影（底部压暗）
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 1f * density));
        paint.setColor(0x14000000);
        canvas.drawRoundRect(r / 2f, r / 2f, w - r / 2f, h - r / 2f, r, r, paint);

        // 滑块
        float pad = 2f * density;
        float thumbW = 40f * density;
        float thumbH = 24f * density;
        float travel = Math.max(0f, w - thumbW - pad * 2f);
        float cx = pad + thumbW * 0.5f + travel * f;
        float cy = h * 0.5f;
        float sx = (1f + 0.16f * press) * stretchX;
        float sy = (1f - 0.05f * press) * stretchY;
        int save = canvas.save();
        canvas.scale(sx, sy, cx, cy);
        thumbRect.set(cx - thumbW * 0.5f, cy - thumbH * 0.5f, cx + thumbW * 0.5f, cy + thumbH * 0.5f);

        // 滑块阴影
        paint.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0x24000000);
        float sh = 1.2f * density;
        canvas.drawRoundRect(thumbRect.left + sh * 0.2f, thumbRect.top + sh,
                thumbRect.right - sh * 0.2f, thumbRect.bottom + sh * 1.4f,
                thumbH * 0.5f, thumbH * 0.5f, paint);

        // 滑块本体（白色玻璃胶囊：顶部亮白 → 底部浅灰）
        ensureShaders(thumbW, thumbH);
        shaderMatrix.setTranslate(thumbRect.left, thumbRect.top);
        thumbFillShader.setLocalMatrix(shaderMatrix);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF); // 重置 paint alpha，避免上一步阴影的 alpha 调制着色器
        paint.setShader(thumbFillShader);
        canvas.drawRoundRect(thumbRect, thumbH * 0.5f, thumbH * 0.5f, paint);
        paint.setShader(null);

        // 顶部高光（对应参考项目的 Highlight）
        thumbHighlightShader.setLocalMatrix(shaderMatrix);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.8f * density));
        paint.setColor(0xFFFFFFFF);
        paint.setShader(thumbHighlightShader);
        float inset = paint.getStrokeWidth() * 0.5f;
        canvas.drawRoundRect(thumbRect.left + inset, thumbRect.top + inset,
                thumbRect.right - inset, thumbRect.bottom - inset,
                (thumbH - inset * 2f) * 0.5f, (thumbH - inset * 2f) * 0.5f, paint);
        paint.setShader(null);

        // 底部内阴影（按压时更明显）
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 1.1f * density));
        paint.setColor(Math.round((0x30 + 0x20 * press)) << 24);
        float ins2 = paint.getStrokeWidth() * 0.5f;
        canvas.drawRoundRect(thumbRect.left + ins2, thumbRect.top + ins2 + 0.6f * density,
                thumbRect.right - ins2, thumbRect.bottom - ins2,
                (thumbH - ins2 * 2f) * 0.5f, (thumbH - ins2 * 2f) * 0.5f, paint);
        canvas.restoreToCount(save);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        float x = e.getX();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelAnimators();
                pressed = true;
                dragging = false;
                downX = x;
                lastMoveX = x;
                downFraction = fraction;
                stretchX = 1f;
                stretchY = 1f;
                setPressed(true);
                if (MotionConfig.toggleMotionEnabled) animatePress(1f);
                else { press = 1f; invalidate(); }
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!pressed) return false;
                float dx = x - downX;
                if (!dragging && Math.abs(dx) > touchSlop) {
                    dragging = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    if (MotionConfig.toggleMotionEnabled) {
                        float travel = Math.max(1f, getWidth() - 44f * density);
                        fraction = Math.max(0f, Math.min(1f, downFraction + dx / travel));
                        float vx = x - lastMoveX;
                        lastMoveX = x;
                        float ax = Math.abs(vx);
                        stretchX = 1f + Math.min(0.22f, ax * 0.009f);
                        stretchY = 1f - Math.min(0.10f, ax * 0.004f);
                    } else {
                        fraction = fraction >= 0.5f ? 1f : 0f;
                    }
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (!pressed) return false;
                pressed = false;
                setPressed(false);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                boolean motion = MotionConfig.toggleMotionEnabled;
                if (motion) {
                    animatePress(0f);
                    if (dragging) animateStretch(1f, 1f);
                } else {
                    press = 0f;
                    stretchX = 1f;
                    stretchY = 1f;
                }
                if (dragging) {
                    dragging = false;
                    boolean target = fraction >= 0.5f;
                    if (target != isChecked()) {
                        setChecked(target);
                    } else if (motion) {
                        animateFractionTo(target ? 1f : 0f);
                    } else {
                        fraction = target ? 1f : 0f;
                        invalidate();
                    }
                } else {
                    performClick();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                if (!pressed) return false;
                pressed = false;
                dragging = false;
                setPressed(false);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (MotionConfig.toggleMotionEnabled) {
                    animatePress(0f);
                    animateStretch(1f, 1f);
                    animateFractionTo(isChecked() ? 1f : 0f);
                } else {
                    press = 0f;
                    stretchX = 1f;
                    stretchY = 1f;
                    fraction = isChecked() ? 1f : 0f;
                    invalidate();
                }
                return true;
            }
            default:
                return super.onTouchEvent(e);
        }
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void ensureShaders(float thumbW, float thumbH) {
        if (thumbFillShader != null && shaderThumbW == thumbW && shaderThumbH == thumbH) return;
        shaderThumbW = thumbW;
        shaderThumbH = thumbH;
        // 局部坐标：以滑块左上角为 (0,0)，通过 LocalMatrix 平移到当前滑块位置
        thumbFillShader = new LinearGradient(0f, 0f, 0f, thumbH,
                new int[]{0xFFFFFFFF, 0xFFF4F5F7, 0xFFE9EBEF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        thumbHighlightShader = new LinearGradient(0f, 0f, thumbW, thumbH,
                new int[]{0xB3FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x40FFFFFF},
                new float[]{0f, 0.4f, 0.62f, 1f}, Shader.TileMode.CLAMP);
    }

    private int blendColor(int from, int to, float f) {
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * f);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * f);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f);
        return Color.argb(a, r, g, b);
    }

    private void animateFractionTo(float target) {
        cancelFractionAnimator();
        if (!MotionConfig.toggleMotionEnabled) {
            fraction = target;
            invalidate();
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat(fraction, target);
        int level = MotionConfig.level;
        a.setDuration(level == 0 ? 300L : level == 2 ? 150L : 210L);
        // 轻盈回弹（参考 DampedDragAnimation 的弹簧手感）
        a.setInterpolator(new OvershootInterpolator(level == 2 ? 0.9f : 0.55f));
        a.addUpdateListener(anim -> {
            fraction = (float) anim.getAnimatedValue();
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                fraction = target;
                invalidate();
            }
        });
        fractionAnimator = a;
        a.start();
    }

    private void animatePress(float target) {
        cancelPressAnimator();
        ValueAnimator a = ValueAnimator.ofFloat(press, target);
        int level = MotionConfig.level;
        a.setDuration(level == 0 ? 180L : level == 2 ? 90L : 130L);
        a.setInterpolator(new DecelerateInterpolator(1.4f));
        a.addUpdateListener(anim -> {
            press = (float) anim.getAnimatedValue();
            invalidate();
        });
        pressAnimator = a;
        a.start();
    }

    private void animateStretch(float tx, float ty) {
        cancelStretchAnimator();
        float fx = stretchX, fy = stretchY;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(MotionConfig.level == 0 ? 300L : MotionConfig.level == 2 ? 160L : 220L);
        a.setInterpolator(new OvershootInterpolator(0.5f));
        a.addUpdateListener(anim -> {
            float f = (float) anim.getAnimatedValue();
            stretchX = fx + (tx - fx) * f;
            stretchY = fy + (ty - fy) * f;
            invalidate();
        });
        stretchAnimator = a;
        a.start();
    }

    private void cancelAnimators() {
        cancelFractionAnimator();
        cancelPressAnimator();
        cancelStretchAnimator();
    }

    private void cancelFractionAnimator() {
        if (fractionAnimator != null) {
            ValueAnimator a = fractionAnimator;
            fractionAnimator = null;
            a.cancel();
        }
    }

    private void cancelPressAnimator() {
        if (pressAnimator != null) {
            ValueAnimator a = pressAnimator;
            pressAnimator = null;
            a.cancel();
        }
    }

    private void cancelStretchAnimator() {
        if (stretchAnimator != null) {
            ValueAnimator a = stretchAnimator;
            stretchAnimator = null;
            a.cancel();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimators();
        super.onDetachedFromWindow();
    }
}
