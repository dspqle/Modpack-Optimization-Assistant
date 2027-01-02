package com.packoptimizer.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.LayoutInflater;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.kyant.backdrop.LiquidGlassRenderer;
import com.kyant.backdrop.LiquidGlassStyle;
import com.kyant.backdrop.MotionConfig;

/**
 * 网盘下载展开后的悬浮列表视图：使用统一的 AndroidLiquidGlass 渲染器
 * （模糊 + 圆角 SDF 折射 + 边缘高光）绘制玻璃面板，内部由布局文件提供「百度网盘」「夸克网盘」两行，
 * 供「APP更新网盘」与「下载优化方案」选择下载渠道。
 */
public final class NetdiskPopupView extends FrameLayout {

    public static final int OPTION_BAIDU = 0;
    public static final int OPTION_QUARK = 1;

    public interface Listener {
        void onOptionSelected(int option);
    }

    private static final float CORNER_RADIUS_DP = 24f;

    private final float density;
    private final LiquidGlassRenderer renderer;
    private final RectF glassBounds = new RectF();
    private final TextView baiduLabel, quarkLabel;
    private final ImageView baiduOpen, quarkOpen;
    private LiquidGlassStyle style;
    private LiquidGlassRenderer.Backdrop backdrop;
    private Listener listener;

    public NetdiskPopupView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        style = LiquidGlassStyle.create(0, night);
        renderer = new LiquidGlassRenderer(density);
        setWillNotDraw(false);
        setClipChildren(false);
        LayoutInflater.from(context).inflate(R.layout.view_netdisk_popup, this, true);
        baiduLabel = findViewById(R.id.netdiskBaiduLabel);
        quarkLabel = findViewById(R.id.netdiskQuarkLabel);
        baiduOpen = findViewById(R.id.netdiskBaiduOpen);
        quarkOpen = findViewById(R.id.netdiskQuarkOpen);
        findViewById(R.id.netdiskBaiduRow).setOnClickListener(v -> dispatch(OPTION_BAIDU));
        findViewById(R.id.netdiskQuarkRow).setOnClickListener(v -> dispatch(OPTION_QUARK));
        applyLabelColors();
    }

    private void dispatch(int option) {
        Listener l = listener;
        if (l != null) l.onOptionSelected(option);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** 复用当前导航栏的玻璃风格，并针对浮层提高模糊与着色以保证可读性 */
    public void applyGlassStyle(LiquidGlassStyle base) {
        LiquidGlassStyle s = base == null ? new LiquidGlassStyle() : base.copy();
        s.blurDp = Math.max(s.blurDp, 12f);
        s.lensHeightDp = Math.max(s.lensHeightDp, 20f);
        s.lensAmountDp = Math.max(s.lensAmountDp, 20f);
        s.tintAlpha = Math.max(s.tintAlpha, 0.55f);
        s.highlightAlpha = Math.max(s.highlightAlpha, 0.9f);
        style = s;
        applyLabelColors();
        invalidate();
    }

    private void applyLabelColors() {
        int fg = style.foreground;
        baiduLabel.setTextColor(fg);
        quarkLabel.setTextColor(fg);
        baiduOpen.setColorFilter(fg);
        quarkOpen.setColorFilter(fg);
    }

    public void setBackdrop(LiquidGlassRenderer.Backdrop backdrop) {
        this.backdrop = backdrop;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        glassBounds.set(0f, 0f, w, h);
        renderer.drawGlass(canvas, glassBounds, CORNER_RADIUS_DP, style, backdrop,
                MotionConfig.glassEnabled);
    }

    @Override
    protected void onDetachedFromWindow() {
        renderer.release();
        super.onDetachedFromWindow();
    }
}
