package es.kbretro.mardestrella;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Overlay no interactivo para filtros visuales y shaders tipo País Coronario sobre UnityPlayer. */
final class FiltroOverlayView extends View {
    private static final int[][] BAYER_4X4 = {
            {  0,  8,  2, 10 },
            { 12,  4, 14,  6 },
            {  3, 11,  1,  9 },
            { 15,  7, 13,  5 }
    };

    private int filterMode = 0;
    private boolean crtEnabled = false;
    private boolean ditherEnabled = false;
    private int upscalerMode = 0;
    private int sharpness = 1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint patternPaint = new Paint();
    private final Paint vigPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fringePaint = new Paint();

    private BitmapShader scanlineShader;
    private BitmapShader scanlineFineShader;
    private BitmapShader crtGrilleShader;
    private BitmapShader bayerShader;
    private BitmapShader grainShader;

    private int lastW = -1, lastH = -1, lastVigKey = -1;
    private RadialGradient cachedVig;
    private LinearGradient vhsLeftFringe, vhsRightFringe;
    private boolean vhsAnimating = false;
    private final Runnable vhsTick = new Runnable() {
        @Override public void run() {
            if (vhsAnimating && getVisibility() == VISIBLE) {
                invalidate();
                postDelayed(this, 62L); // ~16 Hz
            }
        }
    };

    FiltroOverlayView(Context c) {
        super(c);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
    }

    private void ensureShaders() {
        if (scanlineShader == null) {
            Bitmap b = Bitmap.createBitmap(1, 4, Bitmap.Config.ARGB_8888);
            b.setPixel(0, 0, Color.argb(0, 0, 0, 0));
            b.setPixel(0, 1, Color.argb(0, 0, 0, 0));
            b.setPixel(0, 2, Color.argb(92, 0, 0, 0));
            b.setPixel(0, 3, Color.argb(128, 0, 0, 0));
            scanlineShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
        if (scanlineFineShader == null) {
            Bitmap b = Bitmap.createBitmap(1, 2, Bitmap.Config.ARGB_8888);
            b.setPixel(0, 0, Color.argb(0, 0, 0, 0));
            b.setPixel(0, 1, Color.argb(82, 0, 0, 0));
            scanlineFineShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
        if (crtGrilleShader == null) {
            Bitmap b = Bitmap.createBitmap(3, 3, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < 3; y++) {
                int scan = (y == 2) ? 78 : 22;
                b.setPixel(0, y, Color.argb(scan, 255, 64, 64));
                b.setPixel(1, y, Color.argb(scan, 64, 255, 64));
                b.setPixel(2, y, Color.argb(scan, 64, 128, 255));
            }
            crtGrilleShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
        if (bayerShader == null) {
            Bitmap b = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < 4; y++) {
                for (int x = 0; x < 4; x++) {
                    int v = BAYER_4X4[y][x];
                    int col = (v < 8)
                            ? Color.argb((8 - v) * 5, 0, 0, 0)
                            : Color.argb((v - 7) * 3, 255, 255, 255);
                    int px = x * 2, py = y * 2;
                    b.setPixel(px, py, col);
                    b.setPixel(px + 1, py, col);
                    b.setPixel(px, py + 1, col);
                    b.setPixel(px + 1, py + 1, col);
                }
            }
            bayerShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
        if (grainShader == null) {
            int sz = 64;
            Bitmap b = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
            int seed = 0x13579BDF;
            for (int y = 0; y < sz; y++) {
                for (int x = 0; x < sz; x++) {
                    seed = seed * 1664525 + 1013904223;
                    int lum = (seed >>> 24) & 0xFF;
                    int alpha = (lum > 180) ? 30 : (lum < 70 ? 28 : 0);
                    int c = (lum > 128) ? Color.argb(alpha, 255, 255, 255) : Color.argb(alpha, 0, 0, 0);
                    b.setPixel(x, y, c);
                }
            }
            grainShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
    }

    private void ensureVignette(int w, int h, int edgeAlpha, int edgeColor, float innerStop) {
        int key = (edgeAlpha << 24) ^ edgeColor ^ Math.round(innerStop * 100f);
        if (w != lastW || h != lastH || key != lastVigKey || cachedVig == null) {
            lastW = w;
            lastH = h;
            lastVigKey = key;
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = (float) Math.hypot(cx, cy);
            int rC = Color.red(edgeColor);
            int gC = Color.green(edgeColor);
            int bC = Color.blue(edgeColor);
            cachedVig = new RadialGradient(
                    cx, cy, Math.max(1f, r),
                    new int[] { Color.argb(0, rC, gC, bC), Color.argb(0, rC, gC, bC), Color.argb(edgeAlpha, rC, gC, bC) },
                    new float[] { 0f, innerStop, 1f },
                    Shader.TileMode.CLAMP);
            vhsLeftFringe = new LinearGradient(0f, 0f, Math.max(8f, w * 0.045f), 0f,
                    Color.argb(72, 255, 42, 72), Color.argb(0, 255, 42, 72), Shader.TileMode.CLAMP);
            vhsRightFringe = new LinearGradient(w, 0f, Math.max(0f, w * 0.955f), 0f,
                    Color.argb(72, 48, 224, 255), Color.argb(0, 48, 224, 255), Shader.TileMode.CLAMP);
        }
        vigPaint.setShader(cachedVig);
    }

    void aplicar(Context c) {
        filterMode = Ajustes.visualFilter(c);
        crtEnabled = Ajustes.crtEnabled(c);
        ditherEnabled = Ajustes.ditherEnabled(c);
        upscalerMode = Ajustes.upscalerMode(c);
        sharpness = Ajustes.sharpness(c);

        boolean active = (filterMode != 0) || crtEnabled || ditherEnabled;
        removeCallbacks(vhsTick);
        vhsAnimating = active && (filterMode == 3);
        if (!active) {
            setVisibility(GONE);
            return;
        }
        ensureShaders();
        setVisibility(VISIBLE);
        invalidate();
        if (vhsAnimating) {
            postDelayed(vhsTick, 62L);
        }
    }

    void detener() {
        vhsAnimating = false;
        removeCallbacks(vhsTick);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        ensureShaders();
        // Leve modulación de intensidad según el nivel de nitidez / reescalado
        float sharpBoost = 0.85f + 0.12f * sharpness;

        switch (filterMode) {
            case 1: // PSX Retro (Dither)
                canvas.drawColor(Color.argb(24, 26, 22, 42));
                patternPaint.setShader(bayerShader);
                patternPaint.setAlpha(Math.min(255, Math.round(210 * sharpBoost)));
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, 96, Color.rgb(8, 6, 18), 0.56f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 2: // CRT Trinitron
                canvas.drawColor(Color.argb(14, 255, 224, 186));
                patternPaint.setShader(crtGrilleShader);
                patternPaint.setAlpha(Math.min(255, Math.round(145 * sharpBoost)));
                canvas.drawRect(0, 0, w, h, patternPaint);
                patternPaint.setShader(scanlineShader);
                patternPaint.setAlpha(155);
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, 148, Color.BLACK, 0.52f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 3: { // VHS Terror 1990
                canvas.drawColor(Color.argb(30, 58, 42, 68));
                patternPaint.setShader(scanlineFineShader);
                patternPaint.setAlpha(125);
                canvas.drawRect(0, 0, w, h, patternPaint);
                patternPaint.setShader(grainShader);
                patternPaint.setAlpha(95);
                canvas.drawRect(0, 0, w, h, patternPaint);

                ensureVignette(w, h, 138, Color.rgb(12, 8, 16), 0.48f);
                fringePaint.setShader(vhsLeftFringe);
                canvas.drawRect(0, 0, w * 0.06f, h, fringePaint);
                fringePaint.setShader(vhsRightFringe);
                canvas.drawRect(w * 0.94f, 0, w, h, fringePaint);

                // Banda sutil de tracking VHS
                long t = System.nanoTime() / 1_000_000L;
                float bandY = ((t * 0.09f) % (h + 40)) - 20;
                paint.setShader(null);
                paint.setColor(Color.argb(26, 255, 255, 255));
                canvas.drawRect(0, bandY, w, bandY + 6f, paint);
                paint.setColor(Color.argb(34, 0, 0, 0));
                canvas.drawRect(0, bandY + 6f, w, bandY + 9f, paint);

                canvas.drawRect(0, 0, w, h, vigPaint);
                break;
            }

            case 4: // Cine Survival
                canvas.drawColor(Color.argb(22, 46, 30, 14));
                ensureVignette(w, h, 152, Color.rgb(10, 12, 18), 0.46f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                patternPaint.setShader(grainShader);
                patternPaint.setAlpha(58);
                canvas.drawRect(0, 0, w, h, patternPaint);
                break;

            case 5: // Noir (B/N)
                canvas.drawColor(Color.argb(72, 24, 26, 30));
                patternPaint.setShader(grainShader);
                patternPaint.setAlpha(110);
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, 168, Color.BLACK, 0.42f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 6: // Visión Nocturna
                canvas.drawColor(Color.argb(68, 20, 210, 85));
                patternPaint.setShader(scanlineFineShader);
                patternPaint.setAlpha(135);
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, 178, Color.rgb(2, 26, 8), 0.44f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 7: // Colores Vivos
                canvas.drawColor(Color.argb(18, 255, 214, 124));
                ensureVignette(w, h, 56, Color.rgb(24, 10, 38), 0.68f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 8: // Líneas de escaneo
                patternPaint.setShader(scanlineShader);
                patternPaint.setAlpha(Math.min(255, Math.round(168 * sharpBoost)));
                canvas.drawRect(0, 0, w, h, patternPaint);
                break;

            default:
                break;
        }

        // Toggle independiente: Filtro CRT (si no se eligió ya CRT Trinitron)
        if (crtEnabled && filterMode != 2) {
            patternPaint.setShader(crtGrilleShader);
            patternPaint.setAlpha(110);
            canvas.drawRect(0, 0, w, h, patternPaint);
            patternPaint.setShader(scanlineShader);
            patternPaint.setAlpha(135);
            canvas.drawRect(0, 0, w, h, patternPaint);
            ensureVignette(w, h, 126, Color.BLACK, 0.54f);
            canvas.drawRect(0, 0, w, h, vigPaint);
        }

        // Toggle independiente: Dithering PSX (si no se eligió ya PSX Retro)
        if (ditherEnabled && filterMode != 1) {
            patternPaint.setShader(bayerShader);
            patternPaint.setAlpha(165);
            canvas.drawRect(0, 0, w, h, patternPaint);
        }

        // Sutil énfasis para modo AMD CAS si solo está activo con un filtro
        if (upscalerMode == 2 && filterMode == 0 && (crtEnabled || ditherEnabled)) {
            patternPaint.setShader(null);
        }
    }
}
