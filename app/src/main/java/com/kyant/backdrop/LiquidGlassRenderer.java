package com.kyant.backdrop;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

/**
 * AndroidLiquidGlass（Kyant0/Backdrop）风格的液态玻璃渲染器。
 * <p>
 * 着色器与效果参数移植自 Kyant0/AndroidLiquidGlass（Apache License 2.0）：
 * 背景采样 → vibrancy 色彩增强 → 高斯模糊 → 圆角矩形 SDF 折射透镜（支持色散）→ 45° 边缘高光。
 * Android 13（API 33）及以上启用 AGSL 折射；Android 12（API 31/32）仅模糊 + 着色；
 * 更低版本或关闭玻璃效果时退化为半透明底板。
 */
public final class LiquidGlassRenderer {

    /** 绘制当前视图背后的内容（视图局部坐标） */
    public interface Backdrop {
        void draw(Canvas canvas);
    }

    private static final String ROUNDED_RECT_SDF = """
            float radiusAt(float2 centeredCoord, float4 radii) {
                if (centeredCoord.x >= 0.0) {
                    if (centeredCoord.y <= 0.0) return radii.y;
                    else return radii.z;
                } else {
                    if (centeredCoord.y <= 0.0) return radii.x;
                    else return radii.w;
                }
            }

            float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
                float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
                float outside = length(max(cornerCoord, 0.0)) - radius;
                float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
                return outside + inside;
            }

            float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
                float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
                if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
                    return sign(coord) * normalize(max(cornerCoord, 0.0));
                } else {
                    float gradX = step(cornerCoord.y, cornerCoord.x);
                    return sign(coord) * float2(gradX, 1.0 - gradX);
                }
            }
            """;

    private static final String REFRACTION_SHADER = """
            uniform shader content;

            uniform float2 size;
            uniform float2 offset;
            uniform float4 cornerRadii;
            uniform float refractionHeight;
            uniform float refractionAmount;
            uniform float depthEffect;

            """ + ROUNDED_RECT_SDF + """

            float circleMap(float x) {
                return 1.0 - sqrt(1.0 - x * x);
            }

            half4 main(float2 coord) {
                float2 halfSize = size * 0.5;
                float2 centeredCoord = (coord + offset) - halfSize;
                float radius = radiusAt(centeredCoord, cornerRadii);

                float sd = sdRoundedRect(centeredCoord, halfSize, radius);
                if (-sd >= refractionHeight) {
                    return content.eval(coord);
                }
                sd = min(sd, 0.0);

                float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
                float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
                float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)
                        + depthEffect * normalize(centeredCoord));

                float2 refractedCoord = coord + d * grad;
                return content.eval(refractedCoord);
            }
            """;

    private static final String REFRACTION_DISPERSION_SHADER = """
            uniform shader content;

            uniform float2 size;
            uniform float2 offset;
            uniform float4 cornerRadii;
            uniform float refractionHeight;
            uniform float refractionAmount;
            uniform float depthEffect;
            uniform float chromaticAberration;

            """ + ROUNDED_RECT_SDF + """

            float circleMap(float x) {
                return 1.0 - sqrt(1.0 - x * x);
            }

            half4 main(float2 coord) {
                float2 halfSize = size * 0.5;
                float2 centeredCoord = (coord + offset) - halfSize;
                float radius = radiusAt(centeredCoord, cornerRadii);

                float sd = sdRoundedRect(centeredCoord, halfSize, radius);
                if (-sd >= refractionHeight) {
                    return content.eval(coord);
                }
                sd = min(sd, 0.0);

                float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
                float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
                float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)
                        + depthEffect * normalize(centeredCoord));

                float2 refractedCoord = coord + d * grad;
                float dispersionIntensity = chromaticAberration
                        * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));
                float2 dispersedCoord = d * grad * dispersionIntensity;

                half4 color = half4(0.0);

                half4 red = content.eval(refractedCoord + dispersedCoord);
                color.r += red.r / 3.5;
                color.a += red.a / 7.0;

                half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));
                color.r += orange.r / 3.5;
                color.g += orange.g / 7.0;
                color.a += orange.a / 7.0;

                half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));
                color.r += yellow.r / 3.5;
                color.g += yellow.g / 3.5;
                color.a += yellow.a / 7.0;

                half4 green = content.eval(refractedCoord);
                color.g += green.g / 3.5;
                color.a += green.a / 7.0;

                half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));
                color.g += cyan.g / 3.5;
                color.b += cyan.b / 3.0;
                color.a += cyan.a / 7.0;

                half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));
                color.b += blue.b / 3.0;
                color.a += blue.a / 7.0;

                half4 purple = content.eval(refractedCoord - dispersedCoord);
                color.r += purple.r / 7.0;
                color.b += purple.b / 3.0;
                color.a += purple.a / 7.0;

                return color;
            }
            """;

    private static final String HIGHLIGHT_SHADER = """
            uniform float2 size;
            uniform float4 cornerRadii;
            uniform float angle;
            uniform float falloff;
            uniform float strokeWidth;
            uniform float highlightAlpha;
            uniform float3 tint;

            """ + ROUNDED_RECT_SDF + """

            half4 main(float2 coord) {
                float2 halfSize = size * 0.5;
                float2 centeredCoord = coord - halfSize;
                float radius = radiusAt(centeredCoord, cornerRadii);

                // 仅保留贴边窄带，避免整面被高光刷白
                float sd = sdRoundedRect(centeredCoord, halfSize, radius);
                float edge = 1.0 - smoothstep(strokeWidth * 0.3, strokeWidth, abs(sd));

                float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
                float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
                float2 normal = float2(cos(angle), sin(angle));
                float d = dot(grad, normal);
                float intensity = pow(abs(d), falloff) * edge * highlightAlpha;

                return half4(tint.x * intensity, tint.y * intensity, tint.z * intensity, intensity);
            }
            """;

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private RenderNode renderNode;
    private final Path clipPath = new Path();
    private final RectF dst = new RectF();
    private static final int SLOT_COUNT = 3;
    private final Bitmap[] slotBitmaps = new Bitmap[SLOT_COUNT];
    private final Canvas[] slotCanvases = new Canvas[SLOT_COUNT];
    private int slot = SLOT_COUNT - 1;
    private Bitmap capture;
    private Canvas captureCanvas;
    private RuntimeShader refractionShader;
    private RuntimeShader dispersionShader;
    private RuntimeShader highlightShader;
    private RuntimeShader highlightCyanShader;
    private RuntimeShader highlightMagentaShader;
    private boolean shadersFailed;

    public LiquidGlassRenderer(float density) {
        this.density = density;
    }

    public void release() {
        for (int i = 0; i < SLOT_COUNT; i++) {
            slotBitmaps[i] = null;
            slotCanvases[i] = null;
        }
        capture = null;
        captureCanvas = null;
        renderNode = null;
        refractionShader = null;
        dispersionShader = null;
        highlightShader = null;
        highlightCyanShader = null;
        highlightMagentaShader = null;
        shadersFailed = false;
    }

    /**
     * 绘制一个液态玻璃胶囊 / 圆角矩形（背景 + 表面着色 + 高光），不绘制内部内容。
     *
     * @param radiusDp 圆角半径；传入大于等于高度一半的值即胶囊
     */
    public void drawGlass(Canvas canvas, RectF bounds, float radiusDp, LiquidGlassStyle style,
                          Backdrop backdrop, boolean enabled) {
        float w = bounds.width();
        float h = bounds.height();
        if (w <= 0 || h <= 0 || style == null) return;
        float r = Math.min(radiusDp * density, Math.min(w, h) * 0.5f);
        clipPath.reset();
        clipPath.addRoundRect(bounds, r, r, Path.Direction.CW);
        int save = canvas.save();
        try {
            canvas.clipPath(clipPath);
            boolean drewGlass = false;
            if (enabled && backdrop != null && canvas.isHardwareAccelerated()
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                float blur = style.blurDp * density;
                float lensH = style.lensHeightDp * density;
                float lensA = style.lensAmountDp * density;
                int pad = (int) Math.ceil(Math.max(blur * 2f, lensH * 1.45f) + 2f);
                int cw = (int) Math.ceil(w) + pad * 2;
                int ch = (int) Math.ceil(h) + pad * 2;
                if (cw > 0 && ch > 0 && cw <= 4096 && ch <= 4096
                        && captureBackdrop(backdrop, bounds, pad, cw, ch)) {
                    dst.set(bounds.left - pad, bounds.top - pad,
                            bounds.left - pad + cw, bounds.top - pad + ch);
                    RenderEffect effect = buildEffect(blur, lensH, lensA, style.saturation,
                            style.dispersion ? style.dispersionStrength : 0f, 0f,
                            w, h, pad, r);
                    drewGlass = drawWithNode(canvas, bounds, pad, cw, ch, effect);
                }
            }
            paint.reset();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(style.surfaceTint);
            paint.setAlpha(Math.round(255 * (drewGlass
                    ? style.tintAlpha : Math.min(0.94f, style.tintAlpha + 0.48f))));
            canvas.drawRect(bounds, paint);
            drawHighlight(canvas, bounds, r, style, 1f,
                    style.dispersion ? style.dispersionStrength : 0f);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    /**
     * 绘制选中指示胶囊（对应 Miuix IosLiquidGlassNavigationBar 的选中 Box）：
     * 静止时为 10% 对比色胶囊（暗色白 / 浅色黑）；按下后淡出底色，叠加 3% 暗色、
     * 无模糊透镜折射（10dp/14dp，色散 0.5，深度效应）、高光与 8dp 内阴影。
     *
     * @param press 0~1 的按压进度
     */
    public void drawIndicator(Canvas canvas, RectF bounds, LiquidGlassStyle style,
                              Backdrop backdrop, float press, boolean enabled) {
        float w = bounds.width();
        float h = bounds.height();
        if (w <= 0 || h <= 0 || style == null) return;
        float p = Math.max(0f, Math.min(1f, press));
        float r = Math.min(w, h) * 0.5f;
        clipPath.reset();
        clipPath.addRoundRect(bounds, r, r, Path.Direction.CW);
        int save = canvas.save();
        try {
            canvas.clipPath(clipPath);
            boolean drew = false;
            if (enabled && p > 0.01f && backdrop != null && canvas.isHardwareAccelerated()
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // 指示器按下时无模糊，仅做透镜折射（含色散 + 深度效应），保留底层对比度
                float lensH = style.indicatorLensHeightDp * density * p;
                float lensA = style.indicatorLensAmountDp * density * p;
                int pad = (int) Math.ceil(Math.max(4f * density, lensH * 1.45f) + 2f);
                int cw = (int) Math.ceil(w) + pad * 2;
                int ch = (int) Math.ceil(h) + pad * 2;
                if (cw > 0 && ch > 0 && cw <= 4096 && ch <= 4096
                        && captureBackdrop(backdrop, bounds, pad, cw, ch)) {
                    dst.set(bounds.left - pad, bounds.top - pad,
                            bounds.left - pad + cw, bounds.top - pad + ch);
                    RenderEffect effect = buildEffect(0f, lensH, lensA, 1f,
                            style.indicatorDispersion ? style.indicatorDispersionStrength : 0f,
                            1f, w, h, pad, r);
                    drew = effect != null && drawWithNode(canvas, bounds, pad, cw, ch, effect);
                }
            }
            paint.reset();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(style.indicatorTint);
            // 静止底色随按压淡出；不支持玻璃（或关闭效果）时保留一层可见底色
            float rest = style.indicatorTintAlpha * (1f - p);
            if (!drew && p > 0.01f) {
                rest = Math.max(rest, 0.14f * p);
            }
            paint.setAlpha(Math.round(255 * Math.max(0f, Math.min(1f, rest))));
            canvas.drawRect(bounds, paint);
            if (drew) {
                paint.setColor(0xFF000000);
                paint.setAlpha(Math.round(255 * 0.03f * p));
                canvas.drawRect(bounds, paint);
            }
            if (p > 0.02f) {
                drawHighlight(canvas, bounds, r, style, p, 0f);
                // 内阴影：8dp * p 的圆角内描边渐变（对应 Miuix InnerShadow radius 8dp、黑 15%）
                float shadowW = 8f * density * p;
                if (shadowW > 0.5f) {
                    paint.reset();
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(shadowW);
                    int a = Math.round(255 * 0.15f * p);
                    paint.setShader(new LinearGradient(bounds.left, bounds.top, bounds.left, bounds.bottom,
                            new int[]{0x00000000, (a << 24)}, new float[]{0.4f, 1f}, Shader.TileMode.CLAMP));
                    float inset = shadowW * 0.5f;
                    RectF inner = new RectF(bounds.left + inset, bounds.top + inset,
                            bounds.right - inset, bounds.bottom - inset);
                    canvas.drawRoundRect(inner, Math.max(0f, r - inset), Math.max(0f, r - inset), paint);
                    paint.setShader(null);
                }
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    /** 高光强度可由外部按需缩放（如开关滑块） */
    public void drawHighlightOnly(Canvas canvas, RectF bounds, float radiusDp, LiquidGlassStyle style,
                                  float alphaScale) {
        float w = bounds.width();
        float h = bounds.height();
        if (w <= 0 || h <= 0 || style == null) return;
        float r = Math.min(radiusDp * density, Math.min(w, h) * 0.5f);
        int save = canvas.save();
        try {
            clipPath.reset();
            clipPath.addRoundRect(bounds, r, r, Path.Direction.CW);
            canvas.clipPath(clipPath);
            drawHighlight(canvas, bounds, r, style, alphaScale, 0f);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private void drawHighlight(Canvas canvas, RectF bounds, float r, LiquidGlassStyle style,
                               float alphaScale, float chromatic) {
        float alpha = 0.5f * Math.max(0f, style.highlightAlpha) * Math.max(0f, alphaScale);
        if (alpha <= 0.01f) return;
        float w = bounds.width();
        float h = bounds.height();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader sh = obtainHighlightShader(0);
            if (sh != null) {
                try {
                    // 轻微色差：先绘制偏移的青色 / 品红色细边，再叠加白色高光
                    float c = Math.max(0f, Math.min(1f, chromatic));
                    if (c > 0.02f) {
                        float fringe = alpha * 0.30f * c;
                        RuntimeShader cyan = obtainHighlightShader(1);
                        RuntimeShader magenta = obtainHighlightShader(2);
                        if (cyan != null) {
                            drawHighlightPass(canvas, bounds, w, h, cyan, fringe, r,
                                    0.35f, 0.86f, 1.0f, 0.85f * density, 0.45f * density);
                        }
                        if (magenta != null) {
                            drawHighlightPass(canvas, bounds, w, h, magenta, fringe, r,
                                    1.0f, 0.42f, 0.78f, -0.85f * density, -0.45f * density);
                        }
                    }
                    drawHighlightPass(canvas, bounds, w, h, sh, alpha, r,
                            1f, 1f, 1f, 0f, 0f);
                    return;
                } catch (RuntimeException ignored) {
                    // 着色器异常时退化为渐变描边
                }
            }
        }
        // 低版本回退：45° 线性渐变高光描边
        paint.reset();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.9f * density));
        int bright = Color.argb(Math.round(255 * Math.min(1f, alpha * 1.2f)), 255, 255, 255);
        paint.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                new int[]{bright, 0x00FFFFFF, 0x00FFFFFF, 0x30FFFFFF},
                new float[]{0f, 0.38f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, r, r, paint);
        paint.setShader(null);
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private void drawHighlightPass(Canvas canvas, RectF bounds, float w, float h,
                                   RuntimeShader sh, float alpha, float r,
                                   float tintR, float tintG, float tintB,
                                   float offsetX, float offsetY) {
        sh.setFloatUniform("size", w, h);
        sh.setFloatUniform("cornerRadii", new float[]{r, r, r, r});
        sh.setFloatUniform("angle", (float) Math.toRadians(45f));
        sh.setFloatUniform("falloff", 1f);
        sh.setFloatUniform("strokeWidth", Math.max(1.2f, 1.6f * density));
        sh.setFloatUniform("highlightAlpha", Math.min(1f, Math.max(0f, alpha)));
        sh.setFloatUniform("tint", new float[]{tintR, tintG, tintB});
        paint.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(sh);
        paint.setAlpha(255);
        int save = canvas.save();
        canvas.translate(bounds.left + offsetX, bounds.top + offsetY);
        canvas.drawRect(0f, 0f, w, h, paint);
        canvas.restoreToCount(save);
        paint.setShader(null);
    }

    /**
     * 把采样位图经 RenderEffect（模糊 / 折射 / 色彩增强）绘制为独立的 RenderNode 图层。
     * RenderNode 采用 capture 局部坐标，着色器坐标原点即 capture 左上角（含四周 padding）。
     */
    private boolean drawWithNode(Canvas canvas, RectF bounds, int pad, int cw, int ch,
                                 RenderEffect effect) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || capture == null) return false;
        try {
            if (effect != null) {
                if (renderNode == null) renderNode = new RenderNode("liquidGlass");
                renderNode.setPosition(0, 0, cw, ch);
                RecordingCanvas rc = renderNode.beginRecording(cw, ch);
                rc.drawBitmap(capture, 0f, 0f, null);
                renderNode.endRecording();
                renderNode.setRenderEffect(effect);
                int save = canvas.save();
                canvas.translate(bounds.left - pad, bounds.top - pad);
                canvas.drawRenderNode(renderNode);
                canvas.restoreToCount(save);
            } else {
                dst.set(bounds.left - pad, bounds.top - pad,
                        bounds.left - pad + cw, bounds.top - pad + ch);
                paint.reset();
                paint.setAntiAlias(true);
                paint.setFilterBitmap(true);
                canvas.drawBitmap(capture, null, dst, paint);
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean captureBackdrop(Backdrop backdrop, RectF bounds, int pad, int cw, int ch) {
        try {
            slot = (slot + 1) % SLOT_COUNT;
            if (slotBitmaps[slot] == null || slotBitmaps[slot].getWidth() != cw
                    || slotBitmaps[slot].getHeight() != ch) {
                slotBitmaps[slot] = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888);
                slotCanvases[slot] = new Canvas(slotBitmaps[slot]);
            }
            capture = slotBitmaps[slot];
            captureCanvas = slotCanvases[slot];
            capture.eraseColor(Color.TRANSPARENT);
            int s = captureCanvas.save();
            try {
                captureCanvas.translate(pad - bounds.left, pad - bounds.top);
                backdrop.draw(captureCanvas);
            } finally {
                captureCanvas.restoreToCount(s);
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private RenderEffect buildEffect(float blur, float lensH, float lensA, float saturation,
                                     float dispersionStrength, float depthEffect,
                                     float w, float h, int pad, float r) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null;
        try {
            RenderEffect chain = null;
            // 1) vibrancy：饱和度增强（仅当需要改变饱和度时加入效果链）
            if (Math.abs(saturation - 1f) > 0.001f) {
                ColorMatrix cm = new ColorMatrix();
                cm.setSaturation(Math.max(0.2f, saturation));
                chain = RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(cm));
            }
            // 2) blur：背景高斯模糊
            if (blur > 0.05f) {
                chain = chain == null
                        ? RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
                        : RenderEffect.createBlurEffect(blur, blur, chain, Shader.TileMode.CLAMP);
            }
            // 3) lens：圆角矩形 SDF 折射（可选色散 / 深度效应）
            if (lensH > 0.5f && lensA > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                boolean dispersion = dispersionStrength > 0.02f;
                RuntimeShader sh = obtainRefractionShader(dispersion);
                if (sh != null) {
                    sh.setFloatUniform("size", w, h);
                    sh.setFloatUniform("offset", -(float) pad, -(float) pad);
                    sh.setFloatUniform("cornerRadii", new float[]{r, r, r, r});
                    sh.setFloatUniform("refractionHeight", lensH);
                    sh.setFloatUniform("refractionAmount", -lensA);
                    sh.setFloatUniform("depthEffect", Math.max(0f, Math.min(1f, depthEffect)));
                    if (dispersion) {
                        sh.setFloatUniform("chromaticAberration",
                                Math.max(0.01f, Math.min(1f, dispersionStrength)));
                    }
                    RenderEffect lens = RenderEffect.createRuntimeShaderEffect(sh, "content");
                    chain = chain == null ? lens : RenderEffect.createChainEffect(lens, chain);
                }
            }
            return chain;
        } catch (RuntimeException e) {
            shadersFailed = true;
            return null;
        }
    }

    private RuntimeShader obtainRefractionShader(boolean dispersion) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || shadersFailed) return null;
        try {
            if (dispersion) {
                if (dispersionShader == null) {
                    dispersionShader = new RuntimeShader(REFRACTION_DISPERSION_SHADER);
                }
                return dispersionShader;
            }
            if (refractionShader == null) {
                refractionShader = new RuntimeShader(REFRACTION_SHADER);
            }
            return refractionShader;
        } catch (RuntimeException e) {
            shadersFailed = true;
            return null;
        }
    }

    private RuntimeShader obtainHighlightShader(int pass) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || shadersFailed) return null;
        try {
            if (pass == 1) {
                if (highlightCyanShader == null) highlightCyanShader = new RuntimeShader(HIGHLIGHT_SHADER);
                return highlightCyanShader;
            }
            if (pass == 2) {
                if (highlightMagentaShader == null) highlightMagentaShader = new RuntimeShader(HIGHLIGHT_SHADER);
                return highlightMagentaShader;
            }
            if (highlightShader == null) highlightShader = new RuntimeShader(HIGHLIGHT_SHADER);
            return highlightShader;
        } catch (RuntimeException e) {
            shadersFailed = true;
            return null;
        }
    }
}
