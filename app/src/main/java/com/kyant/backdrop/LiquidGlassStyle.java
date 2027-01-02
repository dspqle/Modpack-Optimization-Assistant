package com.kyant.backdrop;

/**
 * 液态玻璃参数（效果结构与参数对齐 Miuix 0.9.4 IosLiquidGlassNavigationBar / Kyant0/AndroidLiquidGlass，Apache License 2.0）。
 * <p>
 * 渲染链路：vibrancy 色彩增强 → blur 高斯模糊 → 圆角矩形 SDF 折射（lens）→ 边缘高光 / 内阴影。
 * 导航栏默认值即视频中「玄戒工具箱」液态玻璃底栏的参数：
 * 整栏 blur 4dp、lens 24dp/24dp、vibrancy 1.4、表面着色 40%、高光 0.75；
 * 选中指示器静止为 10% 对比色胶囊，按下膨胀 78/56、lens 10dp/14dp + 色散 0.5 + 深度效应。
 */
public final class LiquidGlassStyle {
    /** 整栏玻璃模糊半径（dp） */
    public float blurDp = 4f;
    /** 整栏折射边缘高度（dp），0 表示不做边缘折射 */
    public float lensHeightDp = 24f;
    /** 整栏折射偏移强度（dp） */
    public float lensAmountDp = 24f;
    /** 整栏折射时是否启用色散 */
    public boolean dispersion = false;
    /** 色散强度（0~1，越接近 1 边缘彩边越明显） */
    public float dispersionStrength = 0f;
    /** 背景饱和度增强（vibrancy） */
    public float saturation = 1.4f;
    /** 玻璃表面着色的不透明度（0~1，对应 Miuix surfaceContainer alpha 0.4） */
    public float tintAlpha = 0.4f;
    /** 高光强度（0.5 * 该值 = 实际白色高光不透明度，1.5 → 0.75） */
    public float highlightAlpha = 1.5f;

    /** 选中指示器按压折射高度（dp） */
    public float indicatorLensHeightDp = 10f;
    /** 选中指示器按压折射强度（dp） */
    public float indicatorLensAmountDp = 14f;
    /** 选中指示器是否带色散 */
    public boolean indicatorDispersion = true;
    /** 选中指示器色散强度（0~1） */
    public float indicatorDispersionStrength = 0.5f;
    /** 选中指示器静止时的表面着色不透明度（暗色为白 / 浅色为黑） */
    public float indicatorTintAlpha = 0.10f;
    /** 选中指示器按下时放大倍率（56dp × 78/56 = 78dp，略高于 64dp 导航栏） */
    public float indicatorPressScale = 78f / 56f;
    /** 选中图标放大倍率（保留字段，新版按压缩放由标签整体控制） */
    public float tabIconScale = 1f;
    /** 选中文字放大倍率（保留字段） */
    public float tabTextScale = 1f;

    /** 前景色（未选中图标 / 文字） */
    public int foreground = 0xFF1B1D22;
    /** 强调色（选中图标 / 文字） */
    public int accent = 0xFF2071F5;
    /** 玻璃表面颜色（surfaceContainer） */
    public int surfaceTint = 0xFFFAFAFA;
    /** 选中指示器表面颜色（静止时按 indicatorTintAlpha 叠加；暗色白 / 浅色黑） */
    public int indicatorTint = 0xFF000000;
    /** 是否夜间模式 */
    public boolean night = false;

    /** 返回一份拷贝，避免调用方后续修改影响正在进行的绘制 */
    public LiquidGlassStyle copy() {
        LiquidGlassStyle s = new LiquidGlassStyle();
        s.blurDp = blurDp;
        s.lensHeightDp = lensHeightDp;
        s.lensAmountDp = lensAmountDp;
        s.dispersion = dispersion;
        s.dispersionStrength = dispersionStrength;
        s.saturation = saturation;
        s.tintAlpha = tintAlpha;
        s.highlightAlpha = highlightAlpha;
        s.indicatorLensHeightDp = indicatorLensHeightDp;
        s.indicatorLensAmountDp = indicatorLensAmountDp;
        s.indicatorDispersion = indicatorDispersion;
        s.indicatorDispersionStrength = indicatorDispersionStrength;
        s.indicatorTintAlpha = indicatorTintAlpha;
        s.indicatorPressScale = indicatorPressScale;
        s.tabIconScale = tabIconScale;
        s.tabTextScale = tabTextScale;
        s.foreground = foreground;
        s.accent = accent;
        s.surfaceTint = surfaceTint;
        s.indicatorTint = indicatorTint;
        s.night = night;
        return s;
    }

    /** 与设置页「导航栏玻璃风格」8 个预设一一对应；默认（0）即 Miuix 液态玻璃底栏原版参数 */
    public static LiquidGlassStyle create(int index, boolean night) {
        LiquidGlassStyle s = new LiquidGlassStyle();
        s.night = night;
        s.foreground = night ? 0xFFF4F8FF : 0xFF1B1D22;
        s.accent = night ? 0xFF6FB6FF : 0xFF2071F5;
        s.surfaceTint = night ? 0xFF121212 : 0xFFFAFAFA;
        s.indicatorTint = night ? 0xFFFFFFFF : 0xFF000000;
        switch (index) {
            case 1: // 纯净水晶
                s.blurDp = 2.5f;
                s.lensHeightDp = 24f;
                s.lensAmountDp = 26f;
                s.tintAlpha = 0.30f;
                s.saturation = 1.55f;
                s.highlightAlpha = 1.3f;
                break;
            case 2: // 柔雾磨砂
                s.blurDp = 12f;
                s.lensHeightDp = 14f;
                s.lensAmountDp = 16f;
                s.tintAlpha = 0.52f;
                s.saturation = 1.3f;
                s.highlightAlpha = 1.0f;
                break;
            case 3: // 晶莹透亮
                s.blurDp = 3f;
                s.lensHeightDp = 26f;
                s.lensAmountDp = 28f;
                s.tintAlpha = 0.28f;
                s.saturation = 1.55f;
                s.highlightAlpha = 1.6f;
                s.dispersion = true;
                s.dispersionStrength = 0.25f;
                break;
            case 4: // 海盐薄冰（默认原版参数微调）
                s.blurDp = 4f;
                s.lensHeightDp = 24f;
                s.lensAmountDp = 24f;
                s.tintAlpha = 0.38f;
                s.saturation = 1.4f;
                s.highlightAlpha = 1.5f;
                break;
            case 5: // 墨夜微光
                s.blurDp = 6f;
                s.lensHeightDp = 20f;
                s.lensAmountDp = 22f;
                s.tintAlpha = night ? 0.46f : 0.42f;
                s.saturation = 1.35f;
                s.highlightAlpha = 1.2f;
                break;
            case 6: // 纸上柔光
                s.blurDp = 12f;
                s.lensHeightDp = 14f;
                s.lensAmountDp = 16f;
                s.tintAlpha = 0.55f;
                s.saturation = 1.25f;
                s.highlightAlpha = 1.0f;
                break;
            case 7: // 棱镜高光
                s.blurDp = 3f;
                s.lensHeightDp = 28f;
                s.lensAmountDp = 30f;
                s.tintAlpha = 0.30f;
                s.saturation = 1.55f;
                s.highlightAlpha = 1.7f;
                s.dispersion = true;
                s.dispersionStrength = 0.35f;
                break;
            default: // 默认标准：Miuix IosLiquidGlassNavigationBar 原版参数
                break;
        }
        return s;
    }
}
