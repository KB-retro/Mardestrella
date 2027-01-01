package es.kbretro.mardestrella;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Aspecto común Solstice Gold & Celestial Midnight del lanzador, ajustes, menú rápido y backup.
 *  Todos los recursos gráficos se cargan desde assets/mardestrella/ (sin tocar resources.arsc). */
final class Estilo {
    private Estilo() {}

    // Paleta Solstice
    static final int FONDO   = Color.rgb(10, 15, 30);
    static final int PANEL   = Color.argb(234, 12, 19, 38);
    static final int CONTROL = Color.rgb(22, 34, 62);
    static final int CARMESI = Color.rgb(36, 94, 146);   // sombra celestial para contraste
    static final int AMBAR   = Color.rgb(242, 193, 90);  // oro solsticio
    static final int CIAN    = Color.rgb(132, 226, 255); // foco lunar luminoso
    static final int TEXTO   = Color.rgb(244, 241, 232);
    static final int TENUE   = Color.rgb(168, 182, 206);

    static final String ASSETS_DIR = "mardestrella/";
    private static final Map<String, Bitmap> CACHE_BMP = new HashMap<>();

    static boolean esPantallaUnoAUno(Context c) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int ancho = Math.max(dm.widthPixels, dm.heightPixels);
        int alto = Math.max(1, Math.min(dm.widthPixels, dm.heightPixels));
        return ((float) ancho / alto) < 1.15f;
    }

    static boolean esPantallaCuadrada(Context c) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int ancho = Math.max(dm.widthPixels, dm.heightPixels);
        int alto = Math.max(1, Math.min(dm.widthPixels, dm.heightPixels));
        return ((float) ancho / alto) < 1.5f;
    }

    static Bitmap fondoPantalla(Context c) {
        String nombre = esPantallaCuadrada(c) ? "fondo_cuadrado.jpg" : "fondo_panoramico.jpg";
        return cargarAsset(c, nombre);
    }

    /** Tamaño del panel adaptado a 1:1, 4:3 y 16:9. */
    static int[] tamanoPanel(Context c, boolean compacto) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int w = dm.widthPixels;
        int h = dm.heightPixels;
        if (esPantallaUnoAUno(c)) {
            if (compacto) {
                return new int[] { Math.round(w * 0.92f), Math.round(h * 0.90f) };
            }
            return new int[] { Math.round(w * 0.94f), Math.round(h * 0.92f) };
        }
        if (esPantallaCuadrada(c)) {
            if (compacto) {
                return new int[] {
                        Math.min(dp(c, 540), Math.round(w * 0.91f)),
                        Math.min(dp(c, 455), Math.round(h * 0.89f))
                };
            }
            return new int[] { Math.round(w * 0.94f), Math.round(h * 0.91f) };
        }
        if (compacto) {
            return new int[] {
                    Math.min(dp(c, 610), Math.round(w * 0.80f)),
                    Math.min(dp(c, 430), Math.round(h * 0.89f))
            };
        }
        return new int[] {
                Math.min(dp(c, 760), Math.round(w * 0.86f)),
                Math.min(dp(c, 465), Math.round(h * 0.90f))
        };
    }

    /** Padding interior seguro para que ningún texto o botón pise el marco ni las esquinas talladas. */
    static void aplicarPaddingPanel(View panel, Context c) {
        if (panel == null || c == null) return;
        int padH, padV;
        if (esPantallaUnoAUno(c)) {
            padH = dp(c, 26);
            padV = dp(c, 25);
        } else if (esPantallaCuadrada(c)) {
            padH = dp(c, 30);
            padV = dp(c, 28);
        } else {
            padH = dp(c, 28);
            padV = dp(c, 26);
        }
        panel.setPadding(padH, padV, padH, padV);
    }

    static Bitmap cargarAsset(Context c, String nombreArchivo) {
        if (CACHE_BMP.containsKey(nombreArchivo)) return CACHE_BMP.get(nombreArchivo);
        Bitmap b = null;
        try (InputStream is = c.getAssets().open(ASSETS_DIR + nombreArchivo)) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inScaled = false;
            b = BitmapFactory.decodeStream(is, null, opts);
        } catch (Throwable ignored) {}
        CACHE_BMP.put(nombreArchivo, b);
        return b;
    }

    /** Panel 9-slice mejorado sin deformación:
     *  - Mode A (marco_panel_43.png): placas rúnicas centradas a escala 1:1 y conectores de piedra en mosaico.
     *  - Mode B (marco_panel_169.png): rieles horizontales y pilares verticales con gemas en mosaico uniforme. */
    private static final class PanelDrawable extends Drawable {
        private final Bitmap bmp;
        private final boolean mode43;
        private final int sx, sy; // tamaño de esquina en el PNG
        private final int gx, gy; // grosor del marco en el PNG
        private final float borderPx; // grosor objetivo del borde en pantalla
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();

        PanelDrawable(Bitmap bmp, boolean mode43, int sx, int sy, int gx, int gy, float borderPx) {
            this.bmp = bmp;
            this.mode43 = mode43;
            this.sx = sx;
            this.sy = sy;
            this.gx = gx;
            this.gy = gy;
            this.borderPx = borderPx;
        }

        private void trozo(Canvas c, int l, int t, int r, int b, float dl, float dt, float dr, float db) {
            if (r <= l || b <= t || dr <= dl || db <= dt) return;
            src.set(l, t, r, b);
            dst.set(dl, dt, dr, db);
            c.drawBitmap(bmp, src, dst, paint);
        }

        private void tileH(Canvas c, int srcL, int srcT, int srcR, int srcB, float dl, float dt, float dr, float db, float esc) {
            float span = dr - dl;
            int sw = srcR - srcL;
            if (span <= 0.5f || sw <= 0) return;
            int n = Math.max(1, Math.round(span / (sw * esc)));
            for (int i = 0; i < n; i++) {
                float x0 = dl + span * i / n;
                float x1 = dl + span * (i + 1) / n;
                trozo(c, srcL, srcT, srcR, srcB, x0, dt, x1, db);
            }
        }

        private void tileV(Canvas c, int srcL, int srcT, int srcR, int srcB, float dl, float dt, float dr, float db, float esc) {
            float span = db - dt;
            int sh = srcB - srcT;
            if (span <= 0.5f || sh <= 0) return;
            int n = Math.max(1, Math.round(span / (sh * esc)));
            for (int i = 0; i < n; i++) {
                float y0 = dt + span * i / n;
                float y1 = dt + span * (i + 1) / n;
                trozo(c, srcL, srcT, srcR, srcB, dl, y0, dr, y1);
            }
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (bmp == null || bmp.isRecycled() || b.isEmpty()) return;
            int bw = bmp.getWidth(), bh = bmp.getHeight();
            float maxEsc = Math.min(b.width() / (float) (2 * sx), b.height() / (float) (2 * sy));
            float refG = mode43 ? 98f : 53f;
            float esc = Math.min(borderPx / refG, maxEsc);
            float kw = sx * esc;
            float kh = sy * esc;
            float mx = gx * esc;
            float my = gy * esc;
            int l = b.left, t = b.top, r = b.right, bt = b.bottom;

            // Centro estelar
            trozo(c, gx, gy, bw - gx, bh - gy, l + mx, t + my, r - mx, bt - my);

            float spanX = (r - kw) - (l + kw);
            float spanY = (bt - kh) - (t + kh);

            if (mode43) {
                // Top & bottom edges: 5-segment centered plaque + tiled plain stone connectors
                int pL = 0, pR = 0;
                if (spanX >= 476f * esc + 24f) {
                    pL = 320; pR = 796;
                } else if (spanX >= 132f * esc + 16f) {
                    pL = 492; pR = 624;
                }
                if (pR > pL) {
                    float pw = (pR - pL) * esc;
                    float pl = l + kw + (spanX - pw) * 0.5f;
                    float pr = pl + pw;
                    tileH(c, 160, 0, 316, gy, l + kw, t, pl, t + my, esc);
                    trozo(c, pL, 0, pR, gy, pl, t, pr, t + my);
                    tileH(c, 800, 0, 956, gy, pr, t, r - kw, t + my, esc);

                    tileH(c, 160, bh - gy, 316, bh, l + kw, bt - my, pl, bt, esc);
                    trozo(c, pL, bh - gy, pR, bh, pl, bt - my, pr, bt);
                    tileH(c, 800, bh - gy, 956, bh, pr, bt - my, r - kw, bt, esc);
                } else {
                    tileH(c, 160, 0, 316, gy, l + kw, t, r - kw, t + my, esc);
                    tileH(c, 160, bh - gy, 316, bh, l + kw, bt - my, r - kw, bt, esc);
                }

                // Left & right edges: 5-segment centered plaque + tiled plain stone connectors
                int pT = 0, pB = 0;
                if (spanY >= 420f * esc + 24f) {
                    pT = 396; pB = 816;
                } else if (spanY >= 130f * esc + 16f) {
                    pT = 520; pB = 650;
                }
                if (pB > pT) {
                    float ph = (pB - pT) * esc;
                    float pt = t + kh + (spanY - ph) * 0.5f;
                    float pb = pt + ph;
                    tileV(c, 0, 160, gx, 390, l, t + kh, l + mx, pt, esc);
                    trozo(c, 0, pT, gx, pB, l, pt, l + mx, pb);
                    tileV(c, 0, 822, gx, 998, l, pb, l + mx, bt - kh, esc);

                    tileV(c, bw - gx, 160, bw, 390, r - mx, t + kh, r, pt, esc);
                    trozo(c, bw - gx, pT, bw, pB, r - mx, pt, r, pb);
                    tileV(c, bw - gx, 822, bw, 998, r - mx, pb, r, bt - kh, esc);
                } else {
                    tileV(c, 0, 160, gx, 390, l, t + kh, l + mx, bt - kh, esc);
                    tileV(c, bw - gx, 160, bw, 390, r - mx, t + kh, r, bt - kh, esc);
                }
            } else {
                // Mode B (marco_panel_169.png): tiled horizontal stone rail & vertical cyan-gem pillars
                tileH(c, 280, 0, 640, gy, l + kw, t, r - kw, t + my, esc);
                tileH(c, 280, bh - gy, 640, bh, l + kw, bt - my, r - kw, bt, esc);
                tileV(c, 0, 116, gx, 326, l, t + kh, l + mx, bt - kh, esc);
                tileV(c, bw - gx, 116, bw, 326, r - mx, t + kh, r, bt - kh, esc);
            }

            // 4 esquinas talladas a escala uniforme
            trozo(c, 0, 0, sx, sy, l, t, l + kw, t + kh);
            trozo(c, bw - sx, 0, bw, sy, r - kw, t, r, t + kh);
            trozo(c, 0, bh - sy, sx, bh, l, bt - kh, l + kw, bt);
            trozo(c, bw - sx, bh - sy, bw, bh, r - kw, bt - kh, r, bt);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Filas, barras y pestañas con extremos biselados y halo lunar/dorado al enfocar. */
    private static final class ExtremosDrawable extends Drawable {
        private final Bitmap bmp;
        private final int cap;
        private final float chamferXRatio, chamferYRatio, inset;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint haloOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloMid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloCore = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();
        private final Path contourPath = new Path();
        private boolean enfocado;

        ExtremosDrawable(Context c, Bitmap bmp, int cap, float chamferXRatio, float chamferYRatio) {
            this.bmp = bmp; this.cap = cap;
            this.chamferXRatio = chamferXRatio;
            this.chamferYRatio = chamferYRatio;
            this.inset = Math.max(1f, dp(c, 1.5f));

            haloOuter.setStyle(Paint.Style.STROKE);
            haloOuter.setStrokeJoin(Paint.Join.ROUND);
            haloOuter.setStrokeWidth(dp(c, 5.0f));
            haloOuter.setColor(Color.argb(95, 110, 212, 255));

            haloMid.setStyle(Paint.Style.STROKE);
            haloMid.setStrokeJoin(Paint.Join.ROUND);
            haloMid.setStrokeWidth(dp(c, 2.8f));
            haloMid.setColor(Color.argb(185, 246, 214, 126));

            haloCore.setStyle(Paint.Style.STROKE);
            haloCore.setStrokeJoin(Paint.Join.ROUND);
            haloCore.setStrokeWidth(dp(c, 1.4f));
            haloCore.setColor(Color.rgb(255, 244, 198));
        }

        void setEnfocado(boolean v) {
            if (enfocado != v) {
                enfocado = v;
                invalidateSelf();
            }
        }

        private void trozo(Canvas c, int l, int r, float dl, float dr) {
            Rect b = getBounds();
            src.set(l, 0, r, bmp.getHeight());
            dst.set(dl, b.top, dr, b.bottom);
            c.drawBitmap(bmp, src, dst, paint);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (bmp == null || bmp.isRecycled() || b.isEmpty()) return;
            int bw = bmp.getWidth();
            float w = Math.min(cap * (b.height() / (float) bmp.getHeight()), b.width() * 0.34f);
            if (b.left + w < b.right - w) {
                trozo(c, cap, bw - cap, b.left + w, b.right - w);
            }
            trozo(c, 0, cap, b.left, b.left + w);
            trozo(c, bw - cap, bw, b.right - w, b.right);

            if (enfocado) {
                float l = b.left + inset, t = b.top + inset, r = b.right - inset, bt = b.bottom - inset;
                if (r > l && bt > t) {
                    float h = bt - t;
                    float cx = Math.min(chamferXRatio * h, (r - l) * 0.45f);
                    float cy = Math.min(chamferYRatio * h, h * 0.45f);
                    contourPath.reset();
                    contourPath.moveTo(l + cx, t);
                    contourPath.lineTo(r - cx, t);
                    contourPath.lineTo(r, t + cy);
                    contourPath.lineTo(r, bt - cy);
                    contourPath.lineTo(r - cx, bt);
                    contourPath.lineTo(l + cx, bt);
                    contourPath.lineTo(l, bt - cy);
                    contourPath.lineTo(l, t + cy);
                    contourPath.close();
                    c.drawPath(contourPath, haloOuter);
                    c.drawPath(contourPath, haloMid);
                    c.drawPath(contourPath, haloCore);
                }
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Marco para cada icono del lanzador (corchetes dorados + diamante superior al enfocar). */
    static final class MarcoIconoLanzadorDrawable extends Drawable {
        private final float radius, thinStroke, bracketStroke, chevW, chevH, inset;
        private boolean seleccionado;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint chevPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final Path chevPath = new Path();

        MarcoIconoLanzadorDrawable(Context c) {
            this.radius = dp(c, 10);
            this.thinStroke = dp(c, 1);
            this.bracketStroke = dp(c, 2.3f);
            this.chevW = dp(c, 5.5f);
            this.chevH = dp(c, 4.5f);
            this.inset = dp(c, 2);

            fillPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(thinStroke);
            bracketPaint.setStyle(Paint.Style.STROKE);
            bracketPaint.setStrokeWidth(bracketStroke);
            bracketPaint.setStrokeCap(Paint.Cap.SQUARE);
            bracketPaint.setColor(AMBAR);
            chevPaint.setStyle(Paint.Style.FILL);
            chevPaint.setColor(CIAN);
        }

        void setSeleccionado(boolean sel) {
            if (this.seleccionado != sel) {
                this.seleccionado = sel;
                invalidateSelf();
            }
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            rf.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            if (seleccionado) {
                fillPaint.setColor(Color.argb(180, 20, 32, 62));
                rimPaint.setColor(Color.argb(215, 132, 226, 255));
                canvas.drawRoundRect(rf, radius, radius, fillPaint);
                canvas.drawRoundRect(rf, radius, radius, rimPaint);

                float len = Math.min(rf.width(), rf.height()) * 0.24f;
                float l = rf.left, t = rf.top, r = rf.right, bt = rf.bottom;
                canvas.drawLine(l, t + len, l, t, bracketPaint);
                canvas.drawLine(l, t, l + len, t, bracketPaint);
                canvas.drawLine(r - len, t, r, t, bracketPaint);
                canvas.drawLine(r, t, r, t + len, bracketPaint);
                canvas.drawLine(l, bt - len, l, bt, bracketPaint);
                canvas.drawLine(l, bt, l + len, bt, bracketPaint);
                canvas.drawLine(r - len, bt, r, bt, bracketPaint);
                canvas.drawLine(r, bt, r, bt - len, bracketPaint);

                float cx = rf.centerX();
                chevPath.reset();
                chevPath.moveTo(cx, t - chevH * 0.4f);
                chevPath.lineTo(cx - chevW, t - chevH * 1.45f);
                chevPath.lineTo(cx + chevW, t - chevH * 1.45f);
                chevPath.close();
                canvas.drawPath(chevPath, chevPaint);
            } else {
                fillPaint.setColor(Color.argb(115, 10, 15, 30));
                rimPaint.setColor(Color.argb(120, 206, 156, 66));
                canvas.drawRoundRect(rf, radius, radius, fillPaint);
                canvas.drawRoundRect(rf, radius, radius, rimPaint);
            }
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static Drawable panel(Context c) {
        boolean es11 = esPantallaUnoAUno(c);
        boolean cuad = esPantallaCuadrada(c);
        String suf = cuad ? "_43" : "_169";
        Bitmap b = cargarAsset(c, "marco_panel" + suf + ".png");
        if (b == null) b = cargarAsset(c, "marco_panel.png");
        if (b == null) return redondeado(PANEL, dp(c, 10), AMBAR, dp(c, 2));
        return cuad
                ? new PanelDrawable(b, true, 156, 156, 96, 99, dp(c, es11 ? 18 : 21))
                : new PanelDrawable(b, false, 154, 104, 54, 52, dp(c, 19));
    }

    static Drawable fila(Context c) {
        boolean cuad = esPantallaCuadrada(c);
        String suf = cuad ? "_43" : "_169";
        Bitmap b = cargarAsset(c, "marco_fila" + suf + ".png");
        if (b == null) b = cargarAsset(c, "marco_fila.png");
        if (b == null) return redondeado(CONTROL, dp(c, 8), AMBAR, dp(c, 1));
        return cuad
                ? new ExtremosDrawable(c, b, 54, 0.14f, 0.14f)
                : new ExtremosDrawable(c, b, 48, 0.14f, 0.14f);
    }

    static Drawable barra(Context c) {
        // Usar siempre la barra oscura 4:3 con gemas cian para máximo contraste en todos los formatos.
        Bitmap b = cargarAsset(c, "marco_barra_43.png");
        if (b == null) b = cargarAsset(c, "marco_barra.png");
        if (b == null) return redondeado(Color.argb(216, 12, 18, 36), dp(c, 8), AMBAR, dp(c, 1));
        return new ExtremosDrawable(c, b, 78, 0.10f, 0.10f);
    }

    static Drawable pestana(Context c, boolean activa) {
        String fn = activa ? "marco_pestana_activa.png" : "marco_pestana.png";
        Bitmap b = cargarAsset(c, fn);
        if (b == null) return redondeado(activa ? CONTROL : Color.argb(180, 12, 18, 36), dp(c, 8), activa ? CIAN : AMBAR, dp(c, 1));
        return new ExtremosDrawable(c, b, activa ? 74 : 66, 0.24f, 0.28f);
    }

    static GradientDrawable redondeado(int fill, int radius, int strokeColor, int strokeWidth) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (strokeWidth > 0) g.setStroke(strokeWidth, strokeColor);
        return g;
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static TextView texto(Context c, String s, float sp, int color, boolean negrita) {
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (negrita) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    static void sinResaltadoFocus(View v) {
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            try { v.setDefaultFocusHighlightEnabled(false); } catch (Throwable ignored) {}
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int n = vg.getChildCount();
            for (int i = 0; i < n; i++) {
                sinResaltadoFocus(vg.getChildAt(i));
            }
        }
    }

    static Button boton(Context c, String label, boolean acento) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(acento ? AMBAR : TEXTO);
        b.setShadowLayer(4, 0, 1, Color.argb(200, 0, 0, 0));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setMinHeight(dp(c, 42));
        b.setMinimumHeight(dp(c, 42));
        b.setPadding(dp(c, 22), dp(c, 10), dp(c, 22), dp(c, 10));
        b.setBackground(fila(c));
        b.setFocusable(true);
        b.setFocusableInTouchMode(false);
        sinResaltadoFocus(b);
        return b;
    }

    static TextView botonVolver(Context c, Runnable accion) {
        TextView b = texto(c, "↩", 17, AMBAR, true);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setBackground(pestana(c, false));
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        sinResaltadoFocus(b);
        b.setOnClickListener(v -> accion.run());
        return b;
    }

    static TextView avisoBanner(Context c, String msg) {
        TextView tv = texto(c, msg, 12, Color.rgb(255, 236, 178), false);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(redondeado(Color.argb(235, 28, 44, 78), dp(c, 8), AMBAR, dp(c, 1)));
        tv.setPadding(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
        return tv;
    }

    static boolean tieneMandoConectado() {
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                int src = d.getSources();
                if ((src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                        || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    static boolean mostrarVolverTactil(Context c) {
        int m = Ajustes.touchMode(c);
        if (m == 2) return false;
        if (m == 1) return true;
        return !tieneMandoConectado();
    }

    static void marcarEnfocado(View view, boolean has) {
        if (view == null) return;
        Drawable bg = view.getBackground();
        if (bg instanceof ExtremosDrawable) {
            ((ExtremosDrawable) bg).setEnfocado(has);
        } else if (bg instanceof GradientDrawable) {
            GradientDrawable gd = (GradientDrawable) bg;
            if (has) {
                gd.setStroke(dp(view.getContext(), 2.5f), CIAN);
            } else {
                gd.setStroke(dp(view.getContext(), 2f), Color.rgb(255, 240, 186));
            }
        }
        view.animate().scaleX(has ? 1.015f : 1f).scaleY(has ? 1.015f : 1f).setDuration(90).start();
    }

    static void foco(View v, int radiusDp, Runnable alEnfocar) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(false);
        sinResaltadoFocus(v);
        v.setOnFocusChangeListener((view, has) -> {
            marcarEnfocado(view, has);
            if (has && alEnfocar != null) alEnfocar.run();
        });
    }

    private static final class BackApi33 {
        static Object register(Activity a, Runnable onBack) {
            android.window.OnBackInvokedCallback cb = onBack::run;
            a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
            return cb;
        }

        static void unregister(Activity a, Object token) {
            a.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) token);
        }
    }

    static Object registrarBack(Activity a, Runnable onBack) {
        if (Build.VERSION.SDK_INT >= 33 && a != null && onBack != null) {
            try {
                return BackApi33.register(a, onBack);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    static void desregistrarBack(Activity a, Object token) {
        if (Build.VERSION.SDK_INT >= 33 && a != null && token != null) {
            try {
                BackApi33.unregister(a, token);
            } catch (Throwable ignored) {}
        }
    }

    static void pantallaCompleta(Activity a) {
        a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        Window w = a.getWindow();
        if (w == null) return;
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = w.getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            @SuppressWarnings("deprecation")
            int flags = View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
            w.getDecorView().setSystemUiVisibility(flags);
        }
        sinResaltadoFocus(w.getDecorView());
    }

    static final class SmoothScrollView extends ScrollView {
        private ValueAnimator anim;

        SmoothScrollView(Context c) {
            super(c);
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setFocusable(false);
            setFillViewport(false);
            setClipChildren(true);
            setClipToPadding(true);
        }

        void cancelarAnim() {
            if (anim != null) { anim.cancel(); anim = null; }
        }

        void centrarSuave(View child) {
            if (child == null) return;
            post(() -> {
                int target = child.getTop() - (getHeight() - child.getHeight()) / 2;
                int maxScroll = Math.max(0, getChildCount() > 0 ? getChildAt(0).getHeight() - getHeight() : 0);
                target = Math.max(0, Math.min(maxScroll, target));
                cancelarAnim();
                anim = ValueAnimator.ofInt(getScrollY(), target);
                anim.setDuration(160);
                anim.setInterpolator(new DecelerateInterpolator());
                anim.addUpdateListener(a -> scrollTo(0, (Integer) a.getAnimatedValue()));
                anim.start();
            });
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            cancelarAnim();
            return super.onInterceptTouchEvent(ev);
        }
    }
}
