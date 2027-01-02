package com.packoptimizer.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.kyant.backdrop.MotionConfig;

/**
 * 「设置 → APP动效」配置：持久化到 SharedPreferences，并同步到 {@link MotionConfig} 供控件读取。
 */
public final class AppMotionConfig {
    private static final String PREFS = "pack_optimizer_ui";
    private static final String KEY_GLASS = "motion_glass_enabled";
    private static final String KEY_NAV = "motion_nav_enabled";
    private static final String KEY_TOGGLE = "motion_toggle_enabled";
    private static final String KEY_PAGE = "motion_page_enabled";
    private static final String KEY_LEVEL = "motion_level";

    private AppMotionConfig() {
    }

    public static void load(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        MotionConfig.glassEnabled = sp.getBoolean(KEY_GLASS, true);
        MotionConfig.navMotionEnabled = sp.getBoolean(KEY_NAV, true);
        MotionConfig.toggleMotionEnabled = sp.getBoolean(KEY_TOGGLE, true);
        MotionConfig.pageMotionEnabled = sp.getBoolean(KEY_PAGE, true);
        int level = sp.getInt(KEY_LEVEL, 1);
        MotionConfig.level = level < 0 || level > 2 ? 1 : level;
    }

    public static void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_GLASS, MotionConfig.glassEnabled)
                .putBoolean(KEY_NAV, MotionConfig.navMotionEnabled)
                .putBoolean(KEY_TOGGLE, MotionConfig.toggleMotionEnabled)
                .putBoolean(KEY_PAGE, MotionConfig.pageMotionEnabled)
                .putInt(KEY_LEVEL, MotionConfig.level)
                .apply();
    }
}
