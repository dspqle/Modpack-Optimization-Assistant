package com.kyant.backdrop;

/**
 * 液态玻璃与动效的全局开关（由设置页「APP动效」写入；默认全部开启）。
 */
public final class MotionConfig {
    /** 液态玻璃渲染（底部导航 + 网盘浮层 + 开关高光） */
    public static volatile boolean glassEnabled = true;
    /** 导航栏弹性动效（指示器位移 / 缩放 / 拖拽拉伸） */
    public static volatile boolean navMotionEnabled = true;
    /** 开关动效（滑块弹性滑动 / 拖动 / 按压形变） */
    public static volatile boolean toggleMotionEnabled = true;
    /** 页面切换动效（整页横向滑动 + 运动模糊） */
    public static volatile boolean pageMotionEnabled = true;
    /** 动效强度：0 轻柔、1 标准、2 灵动 */
    public static volatile int level = 1;

    private MotionConfig() {
    }
}
