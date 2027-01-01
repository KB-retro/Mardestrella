package es.kbretro.mardestrella;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/** Animación del fondo del lanzador. Coordenadas normalizadas sobre la imagen, no sobre la pantalla. */
final class FondoVivoView extends View {
    private static final int CALIDO = 0xFFFFB450, LUNA = 0xFF84DCFF, LUCIERNAGA = 0xFFBEFFAA, BLANCO = 0xFFE6F2FF;

    // { x, y, radio (fracción del ancho), alfa máx }
    private final float[][] faroles, magia, estrellas;
    // { x, yArriba, yAbajo, ancho }
    private final float[][] cascadas;
    // { x, yArriba, yAbajo, medio ancho }
    private final float[] reflejo;
    private final float[][] braseros;
    private final float aspecto;

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trazo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RadialGradient gCalido = degradado(CALIDO), gLuna = degradado(LUNA),
            gLuciernaga = degradado(LUCIERNAGA), gBlanco = degradado(BLANCO);
    private boolean corriendo;
    private float escala, ox, oy, anchoImg, altoImg;

    FondoVivoView(Context c, boolean cuadrado) {
        super(c);
        PorterDuffXfermode suma = new PorterDuffXfermode(PorterDuff.Mode.ADD);
        glow.setXfermode(suma);
        trazo.setXfermode(suma);
        trazo.setStrokeCap(Paint.Cap.ROUND);
        if (cuadrado) {
            aspecto = 4f / 3f;
            faroles = new float[][] {{.117f,.312f,.045f,110},{.068f,.636f,.045f,110},{.514f,.451f,.032f,100},{.916f,.769f,.040f,110}};
            braseros = new float[][] {{.232f,.504f},{.422f,.478f}};
            magia = new float[][] {{.779f,.153f,.110f,60}};
            estrellas = new float[][] {{.307f,.053f},{.340f,.078f},{.609f,.139f},{.805f,.066f},{.884f,.040f},{.675f,.187f},{.695f,.150f},{.730f,.223f}};
            cascadas = new float[][] {{.560f,.645f,.915f,.018f},{.303f,.850f,1f,.045f}};
            reflejo = new float[] {.780f,.445f,.800f,.060f};
        } else {
            aspecto = 16f / 9f;
            faroles = new float[][] {{.064f,.769f,.040f,115},{.407f,.917f,.040f,115},{.468f,.549f,.030f,105}};
            braseros = new float[0][];
            magia = new float[][] {{.321f,.214f,.050f,80},{.252f,.400f,.032f,90},{.381f,.405f,.028f,80},
                    {.252f,.495f,.032f,70},{.382f,.488f,.030f,70},{.264f,.245f,.035f,55},{.368f,.245f,.035f,55}};
            estrellas = new float[][] {{.314f,.085f},{.572f,.083f},{.717f,.123f},{.752f,.085f},{.613f,.193f},{.945f,.190f},{.657f,.160f}};
            cascadas = new float[][] {{.510f,.775f,.875f,.008f},{.544f,.915f,1f,.018f},{.102f,.680f,.755f,.012f}};
            reflejo = new float[] {.815f,.510f,.700f,.050f};
        }
    }

    private static RadialGradient degradado(int color) {
        return new RadialGradient(0, 0, 1, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    void iniciar() { if (!corriendo) { corriendo = true; invalidate(); } }

    void parar() { corriendo = false; }

    /** Número pseudoaleatorio estable en [0,1). */
    private static float azar(int n) {
        double v = Math.sin(n * 12.9898) * 43758.5453;
        return (float) (v - Math.floor(v));
    }

    private float px(float x) { return ox + x * anchoImg; }
    private float py(float y) { return oy + y * altoImg; }

    private void halo(Canvas c, RadialGradient g, float x, float y, float rx, float ry, float alfa) {
        if (alfa < 1) return;
        glow.setShader(g);
        glow.setAlpha(Math.min(255, Math.round(alfa)));
        c.save();
        c.translate(x, y);
        c.scale(rx, ry);
        c.drawCircle(0, 0, 1, glow);
        c.restore();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        // Mismo recorte que ImageView CENTER_CROP
        escala = Math.max(w / aspecto, h);
        altoImg = escala;
        anchoImg = escala * aspecto;
        ox = (w - anchoImg) / 2f;
        oy = (h - altoImg) / 2f;
        float u = anchoImg;
        float t = (SystemClock.uptimeMillis() % 3_600_000L) / 1000f;

        // Faroles: llama irregular
        for (int i = 0; i < faroles.length; i++) {
            float[] f = faroles[i];
            float p = .78f + .14f * (float) Math.sin(t * 7.3f + i * 2) + .08f * (float) Math.sin(t * 13.1f + i * 5);
            halo(canvas, gCalido, px(f[0]), py(f[1]), f[2] * u * (.95f + .1f * p), f[2] * u * (.95f + .1f * p), f[3] * p);
        }
        // Braseros: resplandor y ascuas que suben
        for (int i = 0; i < braseros.length; i++) {
            float x = px(braseros[i][0]), y = py(braseros[i][1]);
            float p = .8f + .2f * (float) Math.sin(t * 9f + i * 3);
            halo(canvas, gCalido, x, y, .060f * u, .060f * u, 130 * p);
            for (int k = 0; k < 10; k++) {
                int n = i * 50 + k;
                float v = (t * (.45f + .35f * azar(n)) + azar(n + 7)) % 1f;
                float ex = x + (azar(n + 13) - .5f) * .022f * u + (float) Math.sin(t * 3 + n) * .006f * u * v;
                float r = .0035f * u * (1 - v * .6f);
                halo(canvas, gCalido, ex, y - v * .085f * u, r, r, 255 * (1 - v));
            }
        }
        // Luna, runas y emblema: respiración lenta
        for (int i = 0; i < magia.length; i++) {
            float[] m = magia[i];
            float p = .6f + .4f * (float) Math.sin(t * 1.2f - i * .7f);
            halo(canvas, gLuna, px(m[0]), py(m[1]), m[2] * u, m[2] * u, m[3] * p);
        }
        // Estrellas
        for (int i = 0; i < estrellas.length; i++) {
            float p = (float) Math.pow(.5 + .5 * Math.sin(t * (1.3f + azar(i)) + i * 2.4f), 3);
            float x = px(estrellas[i][0]), y = py(estrellas[i][1]), r = .010f * u * (.4f + p);
            halo(canvas, gBlanco, x, y, r, r * .18f, 230 * p);
            halo(canvas, gBlanco, x, y, r * .18f, r, 230 * p);
        }
        // Estrella fugaz cada 7 s
        int ciclo = (int) (t / 7f);
        float f = (t - ciclo * 7f) / .9f;
        if (f < 1f) {
            float x = px(.55f + .35f * azar(ciclo) - .14f * f), y = py(.04f + .10f * azar(ciclo + 3) + .10f * f);
            trazo.setStrokeWidth(.0018f * u);
            for (int k = 0; k < 8; k++) {
                trazo.setColor(Color.argb(Math.round(200 * (float) Math.sin(Math.PI * f) * (1 - k / 8f)), 220, 240, 255));
                canvas.drawLine(x + k * .007f * u, y - k * .0028f * u, x + (k + 1) * .007f * u, y - (k + 1) * .0028f * u, trazo);
            }
        }
        // Destellos en el mar
        for (int i = 0; i < 45; i++) {
            float v = azar(i + 200);
            float p = (float) Math.sin(t * (1.5f + 2f * azar(i + 300)) + i);
            if (p <= 0) continue;
            float x = px(reflejo[0] + (azar(i + 100) - .5f) * 2 * reflejo[3] * (.4f + v)
                    + .004f * (float) Math.sin(t * .8f + i));
            float y = py(reflejo[1] + v * (reflejo[2] - reflejo[1]));
            halo(canvas, gBlanco, x, y, .009f * u * p, .0018f * u, 220 * p);
        }
        // Cascadas: hilos de espuma cayendo y neblina al pie
        for (int i = 0; i < cascadas.length; i++) {
            float[] c = cascadas[i];
            trazo.setStrokeWidth(.0016f * u);
            for (int k = 0; k < 18; k++) {
                int n = i * 40 + k + 400;
                float v = (t * (.7f + .5f * azar(n)) + azar(n + 1)) % 1f;
                float x = px(c[0] + (azar(n + 2) - .5f) * c[3]);
                float y = py(c[1] + v * (c[2] - c[1]));
                trazo.setColor(Color.argb(Math.round(130 * (float) Math.sin(Math.PI * v)), 200, 235, 255));
                canvas.drawLine(x, y, x, y + .014f * u * v, trazo);
            }
            float p = .7f + .3f * (float) Math.sin(t * 2 + i);
            halo(canvas, gBlanco, px(c[0]), py(c[2]), c[3] * u * 2.2f, c[3] * u, 55 * p);
        }
        // Luciérnagas vagando por la mitad inferior
        for (int i = 0; i < 28; i++) {
            float x = azar(i + 600) * .62f + .025f * (float) Math.sin(t * (.25f + .3f * azar(i + 601)) + i);
            float y = .30f + .65f * azar(i + 602) + .035f * (float) Math.sin(t * (.3f + .3f * azar(i + 603)) + i * 3);
            float p = .5f + .5f * (float) Math.sin(t * (.9f + azar(i + 604)) + i * 1.7f);
            halo(canvas, gLuciernaga, px(x), py(y), .0075f * u, .0075f * u, 230 * p);
        }

        if (corriendo) postInvalidateDelayed(33L);
    }
}
