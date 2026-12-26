package com.packoptimizer.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import java.util.Random;

/**
 * 引导完成页的彩色纸屑动画：纸屑从上方洒落并持续循环飘落，
 * 每片带独立颜色、大小、旋转与横向摆动。
 */
public class ConfettiView extends View {

    private static final int[] COLORS = {
            0xFFFF5B8C, 0xFFFFD43B, 0xFF3DDC97, 0xFF4C9AFF,
            0xFFB57BFF, 0xFFFF8A3D, 0xFF55D6F0, 0xFFFF6B6B
    };
    private static final int COUNT = 150;

    private static final class Particle {
        float x, y, vx, vy, rot, vr, w, h;
        int color;
    }

    private final Particle[] particles = new Particle[COUNT];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rnd = new Random();
    private final float density;
    private boolean running;
    private boolean initialized;
    private long lastNs;
    private long startNs;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            invalidate();
            postOnAnimation(this);
        }
    };

    public ConfettiView(Context context) {
        this(context, null);
    }

    public ConfettiView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        for (int i = 0; i < COUNT; i++) particles[i] = new Particle();
    }

    /** 开始播放（页面可见时调用） */
    public void start() {
        if (running) return;
        running = true;
        lastNs = 0;
        startNs = System.nanoTime();
        if (getWidth() > 0 && getHeight() > 0) resetParticles();
        postOnAnimation(tick);
    }

    /** 停止播放并清空已绘制内容 */
    public void stop() {
        if (!running) return;
        running = false;
        removeCallbacks(tick);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            initialized = true;
            resetParticles();
        }
    }

    private void resetParticles() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        for (Particle p : particles) {
            p.x = rnd.nextFloat() * w;
            // 初始一波集中在屏幕上方，模拟喷射展开
            p.y = (-0.25f + rnd.nextFloat() * 0.55f) * h;
            p.vx = (rnd.nextFloat() * 2f - 1f) * 160f * density;
            p.vy = (60f + rnd.nextFloat() * 290f) * density;
            p.rot = rnd.nextFloat() * 360f;
            p.vr = (rnd.nextFloat() * 2f - 1f) * 320f;
            p.w = (6f + rnd.nextFloat() * 6f) * density;
            p.h = (2.6f + rnd.nextFloat() * 3.2f) * density;
            p.color = COLORS[rnd.nextInt(COLORS.length)];
        }
    }

    private void respawnTop(Particle p) {
        int w = getWidth();
        if (w <= 0) return;
        p.x = rnd.nextFloat() * w;
        p.y = -24f * density;
        p.vx = (rnd.nextFloat() * 2f - 1f) * 120f * density;
        p.vy = (120f + rnd.nextFloat() * 240f) * density;
        p.rot = rnd.nextFloat() * 360f;
        p.vr = (rnd.nextFloat() * 2f - 1f) * 320f;
        p.w = (6f + rnd.nextFloat() * 6f) * density;
        p.h = (2.6f + rnd.nextFloat() * 3.2f) * density;
        p.color = COLORS[rnd.nextInt(COLORS.length)];
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!running || getWidth() <= 0 || getHeight() <= 0) return;
        if (!initialized) {
            initialized = true;
            resetParticles();
        }
        long now = System.nanoTime();
        if (lastNs == 0) lastNs = now;
        float dt = Math.min(0.034f, (now - lastNs) * 1e-9f);
        lastNs = now;
        if (dt <= 0) return;
        float elapsed = (now - startNs) * 1e-9f;
        int h = getHeight();
        float dp = density;
        for (Particle p : particles) {
            p.vy += 205f * dp * dt;
            p.vx *= Math.max(0f, 1f - 0.16f * dt);
            // 左右摆动 + 下落
            float sway = (float) Math.sin(elapsed * 2.6f + p.rot * 0.05f) * 26f * dp;
            p.x += (p.vx + sway) * dt;
            p.y += p.vy * dt;
            p.rot += p.vr * dt;
            if (p.y > h + 26f * dp) respawnTop(p);
            if (p.x < -20f * dp) p.x = getWidth() + 10f * dp;
            else if (p.x > getWidth() + 20f * dp) p.x = -10f * dp;
            paint.setColor(p.color);
            canvas.save();
            canvas.translate(p.x, p.y);
            canvas.rotate(p.rot);
            // 纸片翻转的视觉效果（宽度随翻转轻微变化）
            float flip = 0.35f + 0.65f * Math.abs((float) Math.cos(elapsed * 3.2f + p.rot * 0.06f));
            canvas.scale(flip, 1f);
            canvas.drawRect(-p.w * 0.5f, -p.h * 0.5f, p.w * 0.5f, p.h * 0.5f, paint);
            canvas.restore();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }
}
