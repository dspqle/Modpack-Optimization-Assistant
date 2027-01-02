package com.packoptimizer.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;

import com.kyant.backdrop.LiquidGlassStyle;

/**
 * 行内展开列表控制器（「关于」页的「APP更新网盘」与主页的「下载优化方案」共用）：复刻参考视频中的锚点浮层弹出交互。
 * 点击行高亮并在行右下方弹出玻璃列表，缩放 + 轻微回弹 + 淡入；点击外部 / 返回键 / 页面滚动或切换页面时收起。
 */
public final class NetdiskExpandPopup {

    public interface StyleProvider {
        LiquidGlassStyle currentStyle();
    }

    public interface OnOptionSelected {
        void onOptionSelected(int option);
    }

    private final Activity activity;
    private final ViewGroup root;
    private final View contentRoot;
    private final View anchor;
    private final NetdiskPopupView popup;
    private final View dismissLayer;
    private final Drawable anchorOriginalBackground;
    private final Paint backdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float density;

    private StyleProvider styleProvider;
    private OnOptionSelected optionListener;
    private ValueAnimator animator;
    private Bitmap backdrop;
    private boolean open;

    public NetdiskExpandPopup(Activity activity, ViewGroup root, View contentRoot, View anchor) {
        this.activity = activity;
        this.root = root;
        this.contentRoot = contentRoot;
        this.anchor = anchor;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.anchorOriginalBackground = anchor != null ? anchor.getBackground() : null;

        dismissLayer = new View(activity);
        dismissLayer.setClickable(true);
        dismissLayer.setFocusable(false);
        dismissLayer.setBackgroundColor(0x00000000);
        dismissLayer.setOnClickListener(v -> dismiss(true));
        dismissLayer.setVisibility(View.GONE);
        root.addView(dismissLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        popup = new NetdiskPopupView(activity);
        popup.setVisibility(View.GONE);
        popup.setElevation(12f * density);
        popup.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 24f * density);
            }
        });
        popup.setAlpha(0f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(196), dp(120));
        root.addView(popup, lp);

        popup.setListener(option -> {
            dismiss(true);
            OnOptionSelected l = optionListener;
            if (l != null) l.onOptionSelected(option);
        });
    }

    public void setStyleProvider(StyleProvider provider) {
        this.styleProvider = provider;
    }

    public void setOnOptionSelected(OnOptionSelected listener) {
        this.optionListener = listener;
    }

    public boolean isShowing() {
        return open;
    }

    public void toggle() {
        if (open) dismiss(true);
        else show();
    }

    public void show() {
        if (open || anchor == null || contentRoot == null) return;
        int rootW = root.getWidth(), rootH = root.getHeight();
        int anchorW = anchor.getWidth(), anchorH = anchor.getHeight();
        if (rootW <= 0 || rootH <= 0 || anchorW <= 0 || anchorH <= 0) return;
        cancelAnimator();

        int popupW = dp(196);
        popup.measure(View.MeasureSpec.makeMeasureSpec(popupW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.max(1, rootH), View.MeasureSpec.AT_MOST));
        int popupH = Math.max(1, popup.getMeasuredHeight());

        int[] anchorLoc = new int[2], rootLoc = new int[2], contentLoc = new int[2];
        anchor.getLocationInWindow(anchorLoc);
        root.getLocationInWindow(rootLoc);
        contentRoot.getLocationInWindow(contentLoc);
        int anchorLeft = anchorLoc[0] - rootLoc[0];
        int anchorTop = anchorLoc[1] - rootLoc[1];
        int left = anchorLeft + anchorW - popupW - dp(14);
        if (left < dp(8)) left = dp(8);
        int top = anchorTop + anchorH - dp(6);
        int bottomLimit = rootH - popupH - dp(16);
        if (bottomLimit < 0) bottomLimit = 0;
        if (top > bottomLimit) top = bottomLimit;
        if (top < dp(8)) top = dp(8);

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) popup.getLayoutParams();
        lp.width = popupW;
        lp.height = popupH;
        lp.leftMargin = left;
        lp.topMargin = top;
        popup.setLayoutParams(lp);

        LiquidGlassStyle style = styleProvider != null ? styleProvider.currentStyle() : null;
        popup.applyGlassStyle(style);
        anchor.setBackgroundResource(R.drawable.bg_row_expanded);

        // 截取浮层周围的页面内容作为玻璃折射/模糊背景（一次性离屏绘制，避免每帧重采样整页）
        // 新渲染器模糊 + 折射需要约 30dp 外扩采样，这里留 44dp 余量
        int pad = (int) Math.ceil(44f * density);
        int patchW = (int) Math.ceil(popupW * 1.06f) + 2 * pad;
        int patchH = (int) Math.ceil(popupH * 1.06f) + 2 * pad;
        recycleBackdrop();
        backdrop = Bitmap.createBitmap(patchW, patchH, Bitmap.Config.ARGB_8888);
        Canvas bc = new Canvas(backdrop);
        bc.drawColor(activity.getColor(R.color.bg));
        int popupWinLeft = rootLoc[0] + left;
        int popupWinTop = rootLoc[1] + top;
        int snapLeft = popupWinLeft - (patchW - popupW) / 2;
        int snapTop = popupWinTop - (patchH - popupH) / 2;
        int save = bc.save();
        bc.translate(contentLoc[0] - snapLeft, contentLoc[1] - snapTop);
        try {
            contentRoot.draw(bc);
        } catch (Throwable ignored) {
            // 离屏采样失败时仍显示玻璃面板的纯色/高光效果
        } finally {
            bc.restoreToCount(save);
        }
        final int offsetX = snapLeft - popupWinLeft;
        final int offsetY = snapTop - popupWinTop;
        popup.setBackdrop(canvas -> {
            Bitmap snap = backdrop;
            if (snap != null && !snap.isRecycled()) {
                canvas.drawBitmap(snap, offsetX, offsetY, backdropPaint);
            }
        });

        open = true;
        dismissLayer.setVisibility(View.VISIBLE);
        popup.setVisibility(View.VISIBLE);
        popup.setPivotX(popupW - dp(8));
        popup.setPivotY(0f);
        popup.setAlpha(0f);
        popup.setScaleX(0.84f);
        popup.setScaleY(0.84f);
        final float startY = -dp(8);
        popup.setTranslationY(startY);

        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(260L);
        anim.setInterpolator(new OvershootInterpolator(0.9f));
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            float p = Math.min(1f, t);
            popup.setAlpha(Math.min(1f, p * 1.5f));
            float scale = 0.84f + 0.16f * t;
            popup.setScaleX(scale);
            popup.setScaleY(scale);
            popup.setTranslationY(startY * (1f - p));
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                if (animator != a) return;
                animator = null;
                popup.setAlpha(1f);
                popup.setScaleX(1f);
                popup.setScaleY(1f);
                popup.setTranslationY(0f);
            }
        });
        animator = anim;
        anim.start();
    }

    public void dismiss(boolean animate) {
        if (!open) {
            if (!animate) {
                cancelAnimator();
                cleanup();
            }
            return;
        }
        open = false;
        cancelAnimator();
        if (!animate) {
            cleanup();
            return;
        }
        final float up = -dp(4);
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(170L);
        anim.setInterpolator(new AccelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            popup.setAlpha(1f - t);
            float scale = 1f - 0.08f * t;
            popup.setScaleX(scale);
            popup.setScaleY(scale);
            popup.setTranslationY(up * t);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                if (animator != a) return;
                animator = null;
                cleanup();
            }
        });
        animator = anim;
        anim.start();
    }

    private void cleanup() {
        popup.setVisibility(View.GONE);
        dismissLayer.setVisibility(View.GONE);
        popup.setAlpha(1f);
        popup.setScaleX(1f);
        popup.setScaleY(1f);
        popup.setTranslationY(0f);
        recycleBackdrop();
        anchor.setBackground(anchorOriginalBackground);
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator running = animator;
            animator = null;
            running.cancel();
        }
    }

    private void recycleBackdrop() {
        popup.setBackdrop(null);
        if (backdrop != null && !backdrop.isRecycled()) backdrop.recycle();
        backdrop = null;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
