package es.kbretro.mardestrella;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Overlay no interactivo con filtros pixel-art adaptados a la resolución real de Sea of Stars. */
final class FiltroOverlayView extends View {
    private int filterMode = 0;
    private int intensity = 1; // 0=Suave, 1=Media, 2=Alta
    private int refGameH = 360;

    private final Paint patternPaint = new Paint();
    private final Paint vigPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int cachedPitch = -1;
    private BitmapShader pvmScanShader;
    private BitmapShader trinitronGrilleShader;
    private BitmapShader lcdGridShader;
    private BitmapShader cleanScanShader;
    private BitmapShader softSnesScanShader;
    private BitmapShader watercolorPaperShader;
    private BitmapShader vhsLineShader;

    private int lastW = -1, lastH = -1, lastVigKey = -1;
    private RadialGradient cachedVig;

    FiltroOverlayView(Context c) {
        super(c);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
    }

    private int computePitch(int viewH) {
        return Math.max(2, Math.min(6, Math.round((float) viewH / Math.max(240, refGameH))));
    }

    private float intensityMult() {
        switch (intensity) {
            case 0: return 0.65f;
            case 2: return 1.40f;
            default: return 1.0f;
        }
    }

    private static int clampAlpha(float base, float mult) {
        return Math.max(0, Math.min(255, Math.round(base * mult)));
    }

    private void ensureShaders(int pitch) {
        if (cachedPitch == pitch
                && pvmScanShader != null
                && trinitronGrilleShader != null
                && lcdGridShader != null
                && cleanScanShader != null
                && softSnesScanShader != null
                && watercolorPaperShader != null
                && vhsLineShader != null) {
            return;
        }
        cachedPitch = pitch;

        // 1. CRT PVM (Suave): scanline limpia y sutil en la última fila para conservar el brillo
        {
            Bitmap b = Bitmap.createBitmap(1, pitch, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < pitch; y++) {
                int a = 0;
                if (y == pitch - 1) a = 58;
                else if (pitch >= 4 && y == pitch - 2) a = 20;
                b.setPixel(0, y, Color.argb(a, 0, 0, 0));
            }
            pvmScanShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        // 2. CRT Trinitron: rejilla aperture grille suave RGB + scanline equilibrada
        {
            Bitmap b = Bitmap.createBitmap(3, pitch, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < pitch; y++) {
                if (y == pitch - 1) {
                    b.setPixel(0, y, Color.argb(52, 16, 4, 4));
                    b.setPixel(1, y, Color.argb(52, 4, 16, 4));
                    b.setPixel(2, y, Color.argb(52, 4, 8, 18));
                } else {
                    b.setPixel(0, y, Color.argb(18, 255, 110, 110));
                    b.setPixel(1, y, Color.argb(18, 110, 255, 120));
                    b.setPixel(2, y, Color.argb(18, 110, 160, 255));
                }
            }
            trinitronGrilleShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        // 3. LCD Portátil: divisores ultrafinos de 1px bloqueados exactamente al tamaño del píxel del juego
        {
            Bitmap b = Bitmap.createBitmap(pitch, pitch, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < pitch; y++) {
                for (int x = 0; x < pitch; x++) {
                    boolean bx = (x == pitch - 1);
                    boolean by = (y == pitch - 1);
                    int a = (bx && by) ? 44 : ((bx || by) ? 32 : 0);
                    b.setPixel(x, y, Color.argb(a, 10, 14, 20));
                }
            }
            lcdGridShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        // 4. Scanlines Limpias: líneas horizontales nítidas sin tinte ni viñeta
        {
            Bitmap b = Bitmap.createBitmap(1, pitch, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < pitch; y++) {
                int a = (y == pitch - 1) ? 72 : 0;
                b.setPixel(0, y, Color.argb(a, 0, 0, 0));
            }
            cleanScanShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        // 5. Fantasía 16-bit (SNES): scanline cálida muy suave
        {
            Bitmap b = Bitmap.createBitmap(1, pitch, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < pitch; y++) {
                int a = (y == pitch - 1) ? 30 : 0;
                b.setPixel(0, y, Color.argb(a, 18, 10, 24));
            }
            softSnesScanShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        // 7. VHS Cinta: bandas horizontales tenues de ruido de línea (patrón fijo, sin animación)
        if (vhsLineShader == null) {
            Bitmap b = Bitmap.createBitmap(1, 8, Bitmap.Config.ARGB_8888);
            int[] alphas = { 0, 26, 0, 14, 0, 34, 0, 10 };
            for (int y = 0; y < 8; y++) {
                b.setPixel(0, y, Color.argb(alphas[y], 0, 0, 0));
            }
            vhsLineShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        // 6. Acuarela / Ilustración: textura procedural sutil de papel / lienzo (64x64)
        if (watercolorPaperShader == null) {
            Bitmap b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            int seed = 0x51A07C13;
            for (int y = 0; y < 64; y++) {
                for (int x = 0; x < 64; x++) {
                    seed = seed * 1664525 + 1013904223;
                    int n = (seed >>> 24) & 0xFF;
                    float wave = (float) Math.sin(x * 0.2945) * 0.5f + (float) Math.cos(y * 0.2945) * 0.5f;
                    int lum = Math.max(0, Math.min(255, Math.round(n * 0.35f + (wave * 0.5f + 0.5f) * 165f)));
                    boolean warm = lum >= 128;
                    int a = warm ? Math.round((lum - 128) * 0.14f) : Math.round((128 - lum) * 0.13f);
                    int col = warm ? Color.argb(a, 255, 246, 226) : Color.argb(a, 54, 42, 32);
                    b.setPixel(x, y, col);
                }
            }
            watercolorPaperShader = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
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
        }
        vigPaint.setShader(cachedVig);
    }

    void aplicar(Context c) {
        filterMode = Ajustes.visualFilter(c);
        intensity = Ajustes.sharpness(c);
        refGameH = Ajustes.gameRefHeight(c);

        if (filterMode <= 0) {
            setVisibility(GONE);
            return;
        }
        setVisibility(VISIBLE);
        invalidate();
    }

    void detener() {
        // Sin animaciones periódicas activas
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || filterMode <= 0) return;

        int pitch = computePitch(h);
        ensureShaders(pitch);
        float mult = intensityMult();

        switch (filterMode) {
            case 1: // CRT PVM (Suave)
                canvas.drawColor(Color.argb(clampAlpha(8f, mult), 255, 250, 240));
                patternPaint.setShader(pvmScanShader);
                patternPaint.setAlpha(clampAlpha(185f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, clampAlpha(64f, mult), Color.rgb(6, 8, 16), 0.58f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 2: // CRT Trinitron
                patternPaint.setShader(trinitronGrilleShader);
                patternPaint.setAlpha(clampAlpha(195f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                patternPaint.setShader(pvmScanShader);
                patternPaint.setAlpha(clampAlpha(120f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, clampAlpha(88f, mult), Color.rgb(4, 6, 12), 0.54f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 3: // LCD Portátil
                canvas.drawColor(Color.argb(clampAlpha(10f, mult), 245, 250, 232));
                patternPaint.setShader(lcdGridShader);
                patternPaint.setAlpha(clampAlpha(200f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                break;

            case 4: // Scanlines Limpias
                patternPaint.setShader(cleanScanShader);
                patternPaint.setAlpha(clampAlpha(200f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                break;

            case 5: // Solsticio Cálido
                canvas.drawColor(Color.argb(clampAlpha(18f, mult), 255, 206, 118));
                ensureVignette(w, h, clampAlpha(54f, mult), Color.rgb(42, 22, 48), 0.60f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 6: // Noche Lunar
                canvas.drawColor(Color.argb(clampAlpha(20f, mult), 86, 168, 255));
                ensureVignette(w, h, clampAlpha(72f, mult), Color.rgb(8, 16, 40), 0.56f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 7: // Dibujo Suave — acompañado de GPU Bilineal seguro (sin MSAA/SMAA)
                canvas.drawColor(Color.argb(clampAlpha(12f, mult), 255, 250, 242));
                ensureVignette(w, h, clampAlpha(34f, mult), Color.rgb(28, 22, 24), 0.68f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 8: // Acuarela / Ilustración — textura sutil de papel + GPU Bilineal seguro
                canvas.drawColor(Color.argb(clampAlpha(14f, mult), 252, 244, 224));
                patternPaint.setShader(watercolorPaperShader);
                patternPaint.setAlpha(clampAlpha(95f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, clampAlpha(58f, mult), Color.rgb(28, 22, 34), 0.58f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 9: // Anime Vívido — acompañado de GPU Bilineal seguro (sin FXAA)
                canvas.drawColor(Color.argb(clampAlpha(10f, mult), 224, 240, 255));
                ensureVignette(w, h, clampAlpha(68f, mult), Color.rgb(8, 12, 26), 0.64f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 10: // Fantasía 16-bit (SNES)
                canvas.drawColor(Color.argb(clampAlpha(14f, mult), 255, 228, 172));
                patternPaint.setShader(softSnesScanShader);
                patternPaint.setAlpha(clampAlpha(135f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, clampAlpha(46f, mult), Color.rgb(14, 10, 22), 0.60f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 11: // Cuento Sepia
                canvas.drawColor(Color.argb(clampAlpha(26f, mult), 222, 176, 106));
                ensureVignette(w, h, clampAlpha(82f, mult), Color.rgb(44, 26, 12), 0.52f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 12: // Alto Contraste OLED
                ensureVignette(w, h, clampAlpha(96f, mult), Color.rgb(0, 0, 0), 0.62f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 13: // CRT Fósforo Verde
                canvas.drawColor(Color.argb(clampAlpha(26f, mult), 70, 235, 130));
                patternPaint.setShader(cleanScanShader);
                patternPaint.setAlpha(clampAlpha(215f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, clampAlpha(104f, mult), Color.rgb(0, 10, 2), 0.50f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            case 14: // VHS Cinta
                canvas.drawColor(Color.argb(clampAlpha(12f, mult), 200, 220, 255));
                patternPaint.setShader(vhsLineShader);
                patternPaint.setAlpha(clampAlpha(160f, mult));
                canvas.drawRect(0, 0, w, h, patternPaint);
                ensureVignette(w, h, clampAlpha(78f, mult), Color.rgb(8, 10, 18), 0.54f);
                canvas.drawRect(0, 0, w, h, vigPaint);
                break;

            default:
                break;
        }
    }
}
