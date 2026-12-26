package com.packoptimizer.app;

import com.qyin.liquidglass.GlassStyle;

/**
 * 导航栏液态玻璃风格预设（参考 Qyin Liquid Glass 3.0 的八款推荐风格）。
 * 玻璃渲染与镜片交互由 com.qyin.liquidglass.GlassTabs 提供（MIT License, Copyright (c) 2026 Qyin24）。
 */
public final class NavGlassStyles {

    public static final String[] NAMES = {
            "青音标准", "纯净水晶", "柔雾磨砂", "晶莹透亮",
            "海盐薄冰", "墨夜微光", "纸上柔光", "棱镜高光"
    };

    private NavGlassStyles() {}

    public static GlassStyle create(int index, boolean night) {
        GlassStyle s = new GlassStyle();
        // 基础：平滑放大、常驻玻璃、自动画质
        s.tabMode = GlassStyle.TabMode.SMOOTH;
        s.tabIconScale = 1.18f;
        s.tabTextScale = 1.08f;
        s.tabMask = true;
        s.tabAccent = true;
        s.highlight = true;
        s.glint = true;
        s.ambient = true;
        s.appearance = GlassStyle.Appearance.PERSISTENT;
        // 固定高画质：保证始终进行实时背景采样与 AGSL 折射渲染，不因降级退化为纯色
        s.quality = GlassStyle.Quality.HIGH;
        s.reflection = GlassStyle.Reflection.SOFT;
        s.opacity = 1.05f;
        s.clarity = 0f;
        s.material = -1f;
        s.frost = 1f;
        s.shine = 1f;
        s.foreground = night ? 0xFFF4F8FF : 0xFF1B1D22;
        s.accent = night ? 0xFF6FB6FF : 0xFF2071F5;

        switch (index) {
            case 1: // 纯净水晶
                s.material = 0f;
                s.opacity = 0.60f;
                s.clarity = 0.68f;
                s.frost = 0f;
                s.reflection = GlassStyle.Reflection.SUBTLE;
                s.shine = 1.18f;
                s.tabIconScale = 1.22f;
                s.tabTextScale = 1.10f;
                break;
            case 2: // 柔雾磨砂
                s.material = 1f;
                s.opacity = 1.40f;
                s.clarity = 0f;
                s.frost = 1.36f;
                s.reflection = GlassStyle.Reflection.SOFT;
                s.shine = 0.65f;
                break;
            case 3: // 晶莹透亮
                s.material = 0.12f;
                s.opacity = 0.78f;
                s.clarity = 0.55f;
                s.frost = 0.38f;
                s.reflection = GlassStyle.Reflection.CRYSTAL;
                s.shine = 1.12f;
                s.tabMode = GlassStyle.TabMode.LENS;
                break;
            case 4: // 海盐薄冰
                s.material = 0.26f;
                s.opacity = 0.68f;
                s.clarity = 0.52f;
                s.frost = 0.60f;
                s.reflection = GlassStyle.Reflection.SOFT;
                s.shine = 0.92f;
                break;
            case 5: // 墨夜微光
                s.material = 0.66f;
                s.opacity = 1.05f;
                s.clarity = 0.42f;
                s.frost = 0.93f;
                s.reflection = GlassStyle.Reflection.SUBTLE;
                s.shine = 0.85f;
                break;
            case 6: // 纸上柔光
                s.material = 0.94f;
                s.opacity = 1.50f;
                s.clarity = 0.05f;
                s.frost = 1.50f;
                s.reflection = GlassStyle.Reflection.SUBTLE;
                s.shine = 0.62f;
                break;
            case 7: // 棱镜高光
                s.material = 0.04f;
                s.opacity = 0.72f;
                s.clarity = 0.52f;
                s.frost = 0.16f;
                s.reflection = GlassStyle.Reflection.CRYSTAL;
                s.shine = 1.30f;
                s.tabMode = GlassStyle.TabMode.LENS;
                break;
            default: // 青音标准
                break;
        }
        return s;
    }
}
