package com.packoptimizer.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Miuix v0.9.5-rc06 风格弹窗（对齐 OverlayDialog / WindowDialog 视觉规范）：
 * 屏幕居中悬浮卡片、32dp 圆角、30% 黑色遮罩、24dp 内边距、
 * 标题 17sp Medium 居中、正文 16sp 居中、主按钮 16dp 圆角蓝底白字；
 * 卡片与文字颜色取自主题资源，深色模式自动切换为深底白字。
 */
public final class MiuixDialog {

    private static final float DIMMING = 0.30f;

    private MiuixDialog() {}

    public static void show(Activity activity, String title, String message,
                            String positiveText, Runnable onPositive) {
        if (activity == null || activity.isFinishing()) return;
        if (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int outside = dp(activity, 12);
        int cardWidth = Math.min(dm.widthPixels - outside * 2, dp(activity, 420));
        if (cardWidth < dm.widthPixels / 2) cardWidth = dm.widthPixels - outside * 2;

        FrameLayout root = new FrameLayout(activity);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_miuix_dialog);
        int inside = dp(activity, 24);
        card.setPadding(inside, inside, inside, inside);

        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);

        if (title != null && !title.isEmpty()) {
            TextView titleView = new TextView(activity);
            titleView.setText(title);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            titleView.setTypeface(medium);
            titleView.setTextColor(activity.getColor(R.color.text_main));
            titleView.setGravity(Gravity.CENTER);
            titleView.setIncludeFontPadding(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(activity, 12);
            card.addView(titleView, lp);
        }

        if (message != null && !message.isEmpty()) {
            TextView messageView = new TextView(activity);
            messageView.setText(message);
            messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            messageView.setTypeface(regular);
            messageView.setTextColor(activity.getColor(R.color.dialog_summary));
            messageView.setGravity(Gravity.CENTER);
            messageView.setIncludeFontPadding(false);
            messageView.setLineSpacing(0f, 1.18f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(activity, 12);
            card.addView(messageView, lp);
        }

        if (positiveText != null && !positiveText.isEmpty()) {
            TextView button = new TextView(activity);
            button.setText(positiveText);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            button.setTypeface(medium);
            button.setTextColor(Color.WHITE);
            button.setGravity(Gravity.CENTER);
            button.setIncludeFontPadding(false);
            button.setBackgroundResource(R.drawable.bg_btn_primary);
            button.setClickable(true);
            button.setFocusable(true);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (onPositive != null) onPositive.run();
                }
            });
            card.addView(button, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48)));
        }

        root.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(root);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(DIMMING);
            window.setGravity(Gravity.CENTER);
            window.setWindowAnimations(R.style.MiuixDialogAnimation);
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = cardWidth;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            window.setAttributes(lp);
        }
        dialog.show();
        if (window != null) {
            window.setLayout(cardWidth, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private static int dp(Activity activity, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, activity.getResources().getDisplayMetrics()));
    }
}
