package com.packoptimizer.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.kyant.backdrop.LiquidGlassStyle;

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
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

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

    /** 更新提示弹窗：标题 + 版本信息 + 可滚动更新日志 + 双按钮 */
    public static void showUpdate(Activity activity, String title, String versionLine,
                                  String notes, String negativeText, Runnable onNegative,
                                  String positiveText, Runnable onPositive) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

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
            lp.bottomMargin = dp(activity, 8);
            card.addView(titleView, lp);
        }

        if (versionLine != null && !versionLine.isEmpty()) {
            TextView versionView = new TextView(activity);
            versionView.setText(versionLine);
            versionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            versionView.setTypeface(regular);
            versionView.setTextColor(activity.getColor(R.color.text_sub));
            versionView.setGravity(Gravity.CENTER);
            versionView.setIncludeFontPadding(false);
            versionView.setLineSpacing(0f, 1.2f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(activity, 14);
            card.addView(versionView, lp);
        }

        if (notes != null && !notes.trim().isEmpty()) {
            final String text = notes.trim();
            ScrollView scroll = new ScrollView(activity);
            scroll.setBackgroundResource(R.drawable.bg_info);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setVerticalFadingEdgeEnabled(true);
            scroll.setFadingEdgeLength(dp(activity, 14));
            int bp = dp(activity, 12);
            scroll.setPadding(bp, bp, bp, bp);

            TextView bodyView = new TextView(activity);
            bodyView.setText(text);
            bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            bodyView.setTypeface(regular);
            bodyView.setTextColor(activity.getColor(R.color.dialog_summary));
            bodyView.setGravity(Gravity.START);
            bodyView.setIncludeFontPadding(false);
            bodyView.setLineSpacing(0f, 1.3f);
            scroll.addView(bodyView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(activity, 18);
            int estimatedLines = text.length() / 22;
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == '\n') estimatedLines++;
            }
            if (estimatedLines > 9) {
                lp.height = Math.min(dp(activity, 260), Math.round(dm.heightPixels * 0.36f));
            }
            card.addView(scroll, lp);
        }

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        boolean hasNegative = negativeText != null && !negativeText.isEmpty();
        boolean hasPositive = positiveText != null && !positiveText.isEmpty();
        if (hasNegative) {
            TextView neg = makeButton(activity, negativeText, false, medium);
            neg.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (onNegative != null) onNegative.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, dp(activity, 48), 1f);
            if (hasPositive) lp.rightMargin = dp(activity, 12);
            btnRow.addView(neg, lp);
        }
        if (hasPositive) {
            TextView pos = makeButton(activity, positiveText, true, medium);
            pos.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (onPositive != null) onPositive.run();
                }
            });
            btnRow.addView(pos, new LinearLayout.LayoutParams(0, dp(activity, 48), 1f));
        }
        if (btnRow.getChildCount() > 0) {
            card.addView(btnRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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

    /** 更新渠道选择弹窗：标题 + 说明 + 两个并排按钮 */
    public static void showUpdateOptions(Activity activity, String title, String message,
                                         String firstText, Runnable onFirst,
                                         String secondText, Runnable onSecond) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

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
            messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            messageView.setTypeface(regular);
            messageView.setTextColor(activity.getColor(R.color.dialog_summary));
            messageView.setGravity(Gravity.CENTER);
            messageView.setIncludeFontPadding(false);
            messageView.setLineSpacing(0f, 1.3f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(activity, 20);
            card.addView(messageView, lp);
        }

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        if (firstText != null && !firstText.isEmpty()) {
            TextView first = makeButton(activity, firstText, false, medium);
            first.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (onFirst != null) onFirst.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(activity, 48), 1f);
            if (secondText != null && !secondText.isEmpty()) lp.rightMargin = dp(activity, 12);
            btnRow.addView(first, lp);
        }

        if (secondText != null && !secondText.isEmpty()) {
            TextView second = makeButton(activity, secondText, true, medium);
            second.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (onSecond != null) onSecond.run();
                }
            });
            btnRow.addView(second, new LinearLayout.LayoutParams(0, dp(activity, 48), 1f));
        }

        if (btnRow.getChildCount() > 0) {
            card.addView(btnRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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

    /**
     * 更新渠道选择弹窗（网盘渠道带展开列表）：
     * 「GitHub 更新」直接触发回调；「网盘更新」点击后在按钮下方展开与关于页一致的
     * 液态玻璃网盘列表（百度网盘 / 夸克网盘），选择对应项后触发回调并关闭弹窗。
     */
    public static void showUpdateChannels(Activity activity, String title, String message,
                                          String githubText, Runnable onGithub,
                                          String netdiskText, Runnable onBaidu, Runnable onQuark) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        final float density = dm.density;
        int outside = dp(activity, 12);
        int cardWidth = Math.min(dm.widthPixels - outside * 2, dp(activity, 420));
        if (cardWidth < dm.widthPixels / 2) cardWidth = dm.widthPixels - outside * 2;

        FrameLayout root = new FrameLayout(activity);

        final LinearLayout card = new LinearLayout(activity);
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
            messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            messageView.setTypeface(regular);
            messageView.setTextColor(activity.getColor(R.color.dialog_summary));
            messageView.setGravity(Gravity.CENTER);
            messageView.setIncludeFontPadding(false);
            messageView.setLineSpacing(0f, 1.3f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(activity, 20);
            card.addView(messageView, lp);
        }

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        if (githubText != null && !githubText.isEmpty()) {
            TextView github = makeButton(activity, githubText, false, medium);
            github.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (onGithub != null) onGithub.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(activity, 48), 1f);
            if (netdiskText != null && !netdiskText.isEmpty()) lp.rightMargin = dp(activity, 12);
            btnRow.addView(github, lp);
        }

        final FrameLayout expand = new FrameLayout(activity);
        expand.setVisibility(View.GONE);

        final NetdiskPopupView popup = new NetdiskPopupView(activity);
        popup.setElevation(12f * density);
        boolean night = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        popup.applyGlassStyle(LiquidGlassStyle.create(0, night));
        popup.setAlpha(0f);
        FrameLayout.LayoutParams popupLp = new FrameLayout.LayoutParams(
                dp(activity, 196), dp(activity, 120), Gravity.END);
        expand.addView(popup, popupLp);

        popup.setListener(option -> {
            dialog.dismiss();
            if (option == NetdiskPopupView.OPTION_BAIDU) {
                if (onBaidu != null) onBaidu.run();
            } else if (option == NetdiskPopupView.OPTION_QUARK) {
                if (onQuark != null) onQuark.run();
            }
        });

        final boolean[] expanded = {false};
        final ValueAnimator[] animHolder = {null};

        if (netdiskText != null && !netdiskText.isEmpty()) {
            TextView netdisk = makeButton(activity, netdiskText, true, medium);
            netdisk.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ValueAnimator running = animHolder[0];
                    animHolder[0] = null;
                    if (running != null) running.cancel();

                    if (expanded[0]) {
                        expanded[0] = false;
                        final int up = dp(activity, 4);
                        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                        anim.setDuration(170L);
                        anim.setInterpolator(new AccelerateInterpolator(1.6f));
                        anim.addUpdateListener(a -> {
                            float t = (float) a.getAnimatedValue();
                            popup.setAlpha(1f - t);
                            float scale = 1f - 0.08f * t;
                            popup.setScaleX(scale);
                            popup.setScaleY(scale);
                            popup.setTranslationY(-up * t);
                        });
                        anim.addListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator a) {
                                if (animHolder[0] != a) return;
                                animHolder[0] = null;
                                popup.setAlpha(1f);
                                popup.setScaleX(1f);
                                popup.setScaleY(1f);
                                popup.setTranslationY(0f);
                                expand.setVisibility(View.GONE);
                            }
                        });
                        animHolder[0] = anim;
                        anim.start();
                        return;
                    }

                    expanded[0] = true;
                    expand.setVisibility(View.VISIBLE);
                    popup.setVisibility(View.VISIBLE);
                    popup.setAlpha(0f);
                    popup.setScaleX(0.84f);
                    popup.setScaleY(0.84f);
                    final int startY = -dp(activity, 8);
                    popup.setTranslationY(startY);
                    expand.post(() -> {
                        if (!expanded[0] || !dialog.isShowing()) return;
                        int popupW = popup.getWidth();
                        int popupH = popup.getHeight();
                        if (popupW > 0 && popupH > 0) {
                            popup.setPivotX(popupW - dp(activity, 8));
                            popup.setPivotY(0f);
                            attachCardBackdrop(activity, card, popup, popupW, popupH, density);
                        }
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
                        animHolder[0] = anim;
                        anim.start();
                    });
                }
            });
            btnRow.addView(netdisk, new LinearLayout.LayoutParams(0, dp(activity, 48), 1f));
        }

        if (btnRow.getChildCount() > 0) {
            card.addView(btnRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout.LayoutParams expandLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        expandLp.topMargin = dp(activity, 12);
        card.addView(expand, expandLp);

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

    /** 截取对话框卡片作为网盘玻璃列表的折射/模糊背景，保持与关于页展开栏一致的观感 */
    private static void attachCardBackdrop(Activity activity, View card, NetdiskPopupView popup,
                                           int popupW, int popupH, float density) {
        try {
            int[] popLoc = new int[2];
            int[] cardLoc = new int[2];
            popup.getLocationInWindow(popLoc);
            card.getLocationInWindow(cardLoc);
            int left = popLoc[0] - cardLoc[0];
            int top = popLoc[1] - cardLoc[1];
            int pad = (int) Math.ceil(44f * density);
            int patchW = (int) Math.ceil(popupW * 1.06f) + pad * 2;
            int patchH = (int) Math.ceil(popupH * 1.06f) + pad * 2;
            if (patchW <= 0 || patchH <= 0) return;
            final Bitmap snap = Bitmap.createBitmap(patchW, patchH, Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(snap);
            bc.drawColor(activity.getColor(R.color.bg));
            int save = bc.save();
            bc.translate(pad - left, pad - top);
            try {
                card.draw(bc);
            } finally {
                bc.restoreToCount(save);
            }
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            popup.setBackdrop(canvas -> canvas.drawBitmap(snap, -pad, -pad, paint));
        } catch (Throwable ignored) {
            popup.setBackdrop(null);
        }
    }

    private static TextView makeButton(Activity activity, String text, boolean primary, Typeface tf) {
        TextView button = new TextView(activity);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        button.setTypeface(tf);
        button.setTextColor(primary ? Color.WHITE : activity.getColor(R.color.btn_secondary_text));
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setBackgroundResource(primary ? R.drawable.bg_btn_primary : R.drawable.bg_btn_secondary);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private static int dp(Activity activity, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, activity.getResources().getDisplayMetrics()));
    }
}
