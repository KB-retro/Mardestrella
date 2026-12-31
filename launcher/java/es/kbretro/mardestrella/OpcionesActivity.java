package es.kbretro.mardestrella;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Pantalla de opciones siguiendo el orden y patrones de País Coronario. */
public class OpcionesActivity extends Activity {
    static final String SECCION = "seccion";
    static final int SEC_JUEGO = 0;
    static final int SEC_SISTEMA = 1;
    static final int SEC_IMAGEN = 2;
    static final int SEC_CONTROLES = 3;
    static final int SEC_CREDITOS = 4;

    private static final String[] SECCIONES = { "Juego", "Sistema", "Imagen", "Controles", "Créditos" };
    private static final int REQ_PICK_BGM = 4102;

    private static final class OpcionItem {
        final View view;
        final Runnable onActivate;
        final Runnable onPrev;
        final Runnable onNext;
        OpcionItem(View view, Runnable onActivate, Runnable onPrev, Runnable onNext) {
            this.view = view;
            this.onActivate = onActivate;
            this.onPrev = onPrev;
            this.onNext = onNext;
        }
    }

    private int seccion = 0;
    private int filaIndice = 0;
    private final List<OpcionItem> items = new ArrayList<>();
    private Object backCallbackToken = null;
    private long ultimoAccionMs = 0L;
    private long ultimoMovKeyMs = 0L;
    private long ultimoStickVMs = 0L;
    private long ultimoStickHMs = 0L;
    private LinearLayout pestanas, filas;
    private Estilo.SmoothScrollView desplazar;
    private View btnVolver;
    private TextView aviso, ayuda, notaBso;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable ocultarAviso = () -> {
        if (aviso != null) {
            aviso.animate().alpha(0f).setDuration(200)
                    .withEndAction(() -> aviso.setVisibility(View.GONE)).start();
        }
    };

    interface Valor { int leer(); void poner(int v); }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        seccion = getIntent().getIntExtra(SECCION, 0);
        backCallbackToken = Estilo.registrarBack(this, this::finish);

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Estilo.FONDO);

        ImageView fondo = new ImageView(this);
        fondo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bg = Estilo.fondoPantalla(this);
        if (bg != null) fondo.setImageBitmap(bg);
        fondo.setAlpha(0.38f);
        raiz.addView(fondo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Estilo.panel(this));
        boolean esCuad = Estilo.esPantallaCuadrada(this);
        panel.setPadding(Estilo.dp(this, esCuad ? 20 : 24), Estilo.dp(this, esCuad ? 18 : 20),
                Estilo.dp(this, esCuad ? 20 : 24), Estilo.dp(this, esCuad ? 16 : 18));

        LinearLayout cabecera = new LinearLayout(this);
        cabecera.setOrientation(LinearLayout.HORIZONTAL);
        cabecera.setGravity(Gravity.CENTER_VERTICAL);
        cabecera.setClipChildren(false);
        cabecera.setClipToPadding(false);

        btnVolver = Estilo.botonVolver(this, this::finish);
        LinearLayout.LayoutParams lpBack = new LinearLayout.LayoutParams(Estilo.dp(this, 42), Estilo.dp(this, 34));
        lpBack.rightMargin = Estilo.dp(this, 6);
        cabecera.addView(btnVolver, lpBack);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hsv.setFillViewport(true);
        hsv.setFocusable(false);
        hsv.setClipChildren(false);
        hsv.setClipToPadding(false);

        pestanas = new LinearLayout(this);
        pestanas.setGravity(Gravity.CENTER_HORIZONTAL);
        pestanas.setClipChildren(false);
        pestanas.setClipToPadding(false);
        pestanas.setPadding(0, Estilo.dp(this, 4), 0, Estilo.dp(this, 4));
        hsv.addView(pestanas, new FrameLayout.LayoutParams(-2, -2));
        cabecera.addView(hsv, new LinearLayout.LayoutParams(0, -2, 1f));
        panel.addView(cabecera, new LinearLayout.LayoutParams(-1, -2));

        desplazar = new Estilo.SmoothScrollView(this);
        filas = new LinearLayout(this);
        filas.setOrientation(LinearLayout.VERTICAL);
        int fp = Estilo.dp(this, 6);
        filas.setPadding(fp, Estilo.dp(this, 4), fp, Estilo.dp(this, 4));
        desplazar.addView(filas);

        LinearLayout.LayoutParams lpd = new LinearLayout.LayoutParams(-1, 0, 1f);
        lpd.topMargin = Estilo.dp(this, 6);
        lpd.bottomMargin = Estilo.dp(this, 6);
        panel.addView(desplazar, lpd);

        aviso = Estilo.avisoBanner(this, "");
        aviso.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpa = new LinearLayout.LayoutParams(-1, -2);
        lpa.bottomMargin = Estilo.dp(this, 6);
        panel.addView(aviso, lpa);

        ayuda = Estilo.texto(this, Ajustes.ayudaOpciones(this), 12, Estilo.TEXTO, false);
        ayuda.setGravity(Gravity.CENTER);
        ayuda.setBackground(Estilo.barra(this));
        ayuda.setPadding(Estilo.dp(this, 18), Estilo.dp(this, 7), Estilo.dp(this, 18), Estilo.dp(this, 7));
        panel.addView(ayuda, new LinearLayout.LayoutParams(-1, -2));

        int[] sz = Estilo.tamanoPanel(this, false);
        raiz.addView(panel, new FrameLayout.LayoutParams(sz[0], sz[1], Gravity.CENTER));
        setContentView(raiz);
        Estilo.pantallaCompleta(this);
        mostrar();
    }

    @Override protected void onDestroy() {
        Estilo.desregistrarBack(this, backCallbackToken);
        backCallbackToken = null;
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        Estilo.pantallaCompleta(this);
        MusicaLanzador.entrar(this);
    }

    private void actualizarBtnVolver() {
        if (btnVolver != null) {
            btnVolver.setVisibility(Estilo.mostrarVolverTactil(this) ? View.VISIBLE : View.GONE);
        }
    }

    private void mostrarAviso(String msg) {
        if (aviso == null) return;
        uiHandler.removeCallbacks(ocultarAviso);
        aviso.setText(msg);
        aviso.animate().cancel();
        aviso.setAlpha(0f);
        aviso.setVisibility(View.VISIBLE);
        aviso.animate().alpha(1f).setDuration(180).start();
        uiHandler.postDelayed(ocultarAviso, 4500L);
    }

    private void confirmarRestablecer(boolean todo, Runnable accion, String avisoOk) {
        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(Idioma.t(this, todo ? "¿Restablecer todos los ajustes?" : "¿Restablecer esta sección?"))
                .setMessage(Idioma.t(this, todo
                        ? "Se restaurarán todos los ajustes a sus valores por defecto."
                        : "Se restaurarán los valores por defecto de esta sección."))
                .setNegativeButton(Idioma.t(this, "Cancelar"), null)
                .setPositiveButton(Idioma.t(this, "Restablecer"), (d, w) -> {
                    accion.run();
                    mostrar();
                    mostrarAviso(Idioma.t(this, avisoOk));
                })
                .create();
        dlg.setOnDismissListener(d -> Estilo.pantallaCompleta(this));
        dlg.show();
    }

    private void mostrar() {
        actualizarBtnVolver();
        uiHandler.removeCallbacks(ocultarAviso);
        if (aviso != null) aviso.setVisibility(View.GONE);
        notaBso = null;
        items.clear();
        desplazar.cancelarAnim();
        desplazar.scrollTo(0, 0);
        ayuda.setText(Ajustes.ayudaOpciones(this));

        boolean esCuad = Estilo.esPantallaCuadrada(this);
        pestanas.removeAllViews();
        for (int i = 0; i < SECCIONES.length; i++) {
            final int n = i;
            TextView t = Estilo.texto(this, Idioma.t(this, SECCIONES[i]), esCuad ? 11.4f : 13.0f,
                    i == seccion ? Estilo.AMBAR : Estilo.TENUE, true);
            t.setShadowLayer(4, 0, 1, Color.argb(200, 0, 0, 0));
            t.setPadding(Estilo.dp(this, esCuad ? 9 : 15), Estilo.dp(this, 8), Estilo.dp(this, esCuad ? 9 : 15), Estilo.dp(this, 8));
            t.setBackground(Estilo.pestana(this, i == seccion));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
            tp.setMargins(Estilo.dp(this, 2), 0, Estilo.dp(this, 2), 0);
            t.setOnClickListener(v -> { seccion = n; filaIndice = 0; mostrar(); });
            Estilo.foco(t, 8, null);
            pestanas.addView(t, tp);
        }

        filas.removeAllViews();
        final Context c = this;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels);
        int sh = Math.min(dm.widthPixels, dm.heightPixels);

        switch (seccion) {
            case SEC_JUEGO: {
                botonAccion(Idioma.t(c, "▶  Jugar ahora"), true, () -> {
                    Ajustes.limpiarUltimoError(c);
                    Ajustes.iniciarTrace(c, "00: Opciones -> startActivity(JuegoActivity)");
                    MusicaLanzador.parar();
                    startActivity(new Intent(this, JuegoActivity.class));
                    finish();
                });
                fila(Idioma.t(c, "Modo seguro (sin hooks)"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.safeMode(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setSafeMode(c, v == 1); }
                });
                botonAccion(Idioma.t(c, "💾  Copias de seguridad (Backup)"), false,
                        () -> startActivity(new Intent(this, BackupActivity.class)));
                botonAccion(Idioma.t(c, "↺  Restablecer todos los ajustes"), false, () ->
                        confirmarRestablecer(true, () -> {
                            Ajustes.restablecerTodo(c);
                            MusicaLanzador.actualizar(c);
                        }, "Todos los ajustes restablecidos."));
                nota("Mardestrella v" + Ajustes.VERSION + "  ·  " + Ajustes.resumenResolucion(c, sw, sh));
                break;
            }

            case SEC_SISTEMA: {
                fila(Idioma.t(c, "Idioma"), Idioma.opciones(c), new Valor() {
                    public int leer() { return Ajustes.language(c); }
                    public void poner(int v) { Ajustes.setLanguage(c, v); uiHandler.post(OpcionesActivity.this::mostrar); }
                });
                fila(Idioma.t(c, "Contador de FPS"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.fpsCounter(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setFpsCounter(c, v == 1); }
                });
                fila(Idioma.t(c, "Música del lanzador"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.musicaLanzador(c) ? 1 : 0; }
                    public void poner(int v) {
                        Ajustes.setMusicaLanzador(c, v == 1);
                        MusicaLanzador.actualizar(c);
                        if (notaBso != null) notaBso.setText(MusicaLanzador.estado(c));
                    }
                });
                fila(Idioma.t(c, "Modo seguro (sin hooks)"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.safeMode(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setSafeMode(c, v == 1); }
                });
                botonAccion(Idioma.t(c, "🎵  Elegir música del lanzador (.mp3 / .ogg / .wav)"), false, () -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("audio/*");
                    startActivityForResult(i, REQ_PICK_BGM);
                });
                if (!Ajustes.bsoUri(c).isEmpty()) {
                    botonAccion(Idioma.t(c, "✕  Volver a la música del juego"), false, () -> {
                        Ajustes.setBsoUri(c, "");
                        MusicaLanzador.actualizar(c);
                        mostrar();
                    });
                }
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> {
                            Ajustes.restablecerSistema(c);
                            MusicaLanzador.actualizar(c);
                        }, "Ajustes de la sección restablecidos."));
                notaBso = nota(MusicaLanzador.estado(c));
                break;
            }

            case SEC_IMAGEN: {
                final TextView[] resPreview = new TextView[1];
                fila(Idioma.t(c, "Relación de aspecto"),
                        Idioma.ta(c, "Auto (Pantalla)", "4:3 Real", "16:9", "16:10", "3:2"),
                        new Valor() {
                            public int leer() { return Ajustes.aspectMode(c); }
                            public void poner(int v) {
                                Ajustes.setAspectMode(c, v);
                                if (resPreview[0] != null) resPreview[0].setText(Ajustes.resumenResolucion(c, sw, sh));
                            }
                        });
                fila(Idioma.t(c, "Zoom / FOV"), Ajustes.FOV_LABELS, new Valor() {
                    public int leer() { return Ajustes.fovIndex(c); }
                    public void poner(int v) {
                        Ajustes.setFovIndex(c, v);
                        if (resPreview[0] != null) resPreview[0].setText(Ajustes.resumenResolucion(c, sw, sh));
                    }
                });
                fila(Idioma.t(c, "Filtro visual"), Idioma.ta(c, Ajustes.FILTROS_ES), new Valor() {
                    public int leer() { return Ajustes.visualFilter(c); }
                    public void poner(int v) { Ajustes.setVisualFilter(c, v); }
                });
                fila(Idioma.t(c, "Filtro CRT"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.crtEnabled(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setCrtEnabled(c, v == 1); }
                });
                fila(Idioma.t(c, "Dithering PSX"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.ditherEnabled(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setDitherEnabled(c, v == 1); }
                });
                fila(Idioma.t(c, "Antialiasing / Reescalado"), Idioma.ta(c, Ajustes.UPSCALER_ES), new Valor() {
                    public int leer() { return Ajustes.upscalerMode(c); }
                    public void poner(int v) { Ajustes.setUpscalerMode(c, v); }
                });
                fila(Idioma.t(c, "Nitidez FSR / CAS"), Idioma.ta(c, Ajustes.NITIDEZ_ES), new Valor() {
                    public int leer() { return Ajustes.sharpness(c); }
                    public void poner(int v) { Ajustes.setSharpness(c, v); }
                });
                fila(Idioma.t(c, "Escala de resolución"), Idioma.ta(c, Ajustes.RES_SCALE_ES), new Valor() {
                    public int leer() { return Ajustes.resScale(c); }
                    public void poner(int v) { Ajustes.setResScale(c, v); }
                });
                fila(Idioma.t(c, "Barras de cinemática"), Idioma.ta(c, "Mostrar", "Ocultar"), new Valor() {
                    public int leer() { return Ajustes.hideCutsceneBars(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setHideCutsceneBars(c, v == 1); }
                });
                fila(Idioma.t(c, "Ignorar Safe Area"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.ignoreSafeArea(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setIgnoreSafeArea(c, v == 1); }
                });
                fila(Idioma.t(c, "Escalado Pixel-Perfect"), Idioma.ta(c, "Nítido", "Estirar"), new Valor() {
                    public int leer() { return Ajustes.pixelStretch(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setPixelStretch(c, v == 1); }
                });
                fila(Idioma.t(c, "Frecuencia objetivo"), new String[] { "30 FPS", "60 FPS", "120 FPS" }, new Valor() {
                    public int leer() {
                        int cur = Ajustes.targetFps(c);
                        return cur == 30 ? 0 : (cur == 120 ? 2 : 1);
                    }
                    public void poner(int v) { Ajustes.setTargetFps(c, Ajustes.FPS_VALS[v]); }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerImagen(c), "Ajustes de la sección restablecidos."));
                resPreview[0] = nota(Ajustes.resumenResolucion(c, sw, sh) + "  ·  " + Idioma.t(c, "Los cambios se aplican al instante dentro del juego."));
                break;
            }

            case SEC_CONTROLES: {
                fila(Idioma.t(c, "Controles táctiles"), Idioma.ta(c, "Auto", "Siempre", "Desactivados"), new Valor() {
                    public int leer() { return Ajustes.touchMode(c); }
                    public void poner(int v) { Ajustes.setTouchMode(c, v); actualizarBtnVolver(); }
                });
                fila(Idioma.t(c, "Disposición de mando"), Idioma.ta(c, Ajustes.PAD_LAYOUT_ES), new Valor() {
                    public int leer() { return Ajustes.padLayout(c); }
                    public void poner(int v) {
                        Ajustes.setPadLayout(c, v);
                        if (ayuda != null) ayuda.setText(Ajustes.ayudaOpciones(c));
                    }
                });
                fila(Idioma.t(c, "Vibración"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.vibracion(c) ? 1 : 0; }
                    public void poner(int v) {
                        Ajustes.setVibracion(c, v == 1);
                        if (v == 1) JuegoActivity.probarVibracion(c);
                    }
                });
                botonAccion(Idioma.t(c, "📳  Probar vibración"), false, () -> {
                    JuegoActivity.probarVibracion(c);
                    mostrarAviso(JuegoActivity.diagnosticarVibracion(c));
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerControles(c), "Ajustes de la sección restablecidos."));
                nota(Idioma.t(c, "Xbox: botón inferior confirma · Nintendo: botón derecho confirma (A/B y X/Y intercambiados).")
                        + "\n" + Idioma.t(c, "Oculta los botones en pantalla para consolas portátiles con mando físico.")
                        + "\n" + JuegoActivity.diagnosticarVibracion(c));
                break;
            }

            default: {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setGravity(Gravity.CENTER_HORIZONTAL);
                box.setPadding(Estilo.dp(this, 16), Estilo.dp(this, 10), Estilo.dp(this, 16), Estilo.dp(this, 10));

                TextView titulo = Estilo.texto(this, "MARDESTRELLA v" + Ajustes.VERSION, 17, Estilo.AMBAR, true);
                titulo.setShadowLayer(6, 0, 0, Estilo.CARMESI);
                titulo.setGravity(Gravity.CENTER);
                box.addView(titulo);

                TextView orig = Estilo.texto(this, "Sea of Stars — Sabotage Studio · Playdigious (Android)", 12.5f, Estilo.TEXTO, false);
                orig.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lpo = new LinearLayout.LayoutParams(-1, -2);
                lpo.topMargin = Estilo.dp(this, 4);
                box.addView(orig, lpo);

                Bitmap logo = Estilo.cargarAsset(this, "logo_cerebrosolido.png");
                if (logo != null) {
                    int altoPx = Math.min(dm.widthPixels, dm.heightPixels);
                    int logoSide = Math.max(Estilo.dp(this, 96), Math.min(Estilo.dp(this, 150), Math.round(altoPx * 0.28f)));
                    ImageView lv = new ImageView(this);
                    lv.setImageBitmap(logo);
                    lv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    LinearLayout.LayoutParams lpl = new LinearLayout.LayoutParams(logoSide, logoSide);
                    lpl.topMargin = Estilo.dp(this, 10);
                    lpl.bottomMargin = Estilo.dp(this, 4);
                    box.addView(lv, lpl);
                }

                TextView autor = Estilo.texto(this, "@Cerebrosolido", 15.5f, Estilo.AMBAR, true);
                autor.setShadowLayer(8, 0, 0, Estilo.CARMESI);
                autor.setGravity(Gravity.CENTER);
                box.addView(autor);

                TextView gracias = Estilo.texto(this,
                        Idioma.t(c, "Agradecimientos especiales a TLin-Y (SeaOfStars_ARFix)"),
                        12f, Estilo.CIAN, false);
                gracias.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lpg = new LinearLayout.LayoutParams(-1, -2);
                lpg.topMargin = Estilo.dp(this, 6);
                box.addView(gracias, lpg);

                TextView legal = Estilo.texto(this,
                        Idioma.t(c, "Mod fan no oficial (BYO).\nTodos los derechos pertenecen a Sabotage Studio y Playdigious.\nEste repositorio no incluye ningún archivo ni asset con copyright del juego."),
                        11f, Estilo.TENUE, false);
                legal.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lpleg = new LinearLayout.LayoutParams(-1, -2);
                lpleg.topMargin = Estilo.dp(this, 8);
                box.addView(legal, lpleg);

                filas.addView(box, new LinearLayout.LayoutParams(-1, -2));
                break;
            }
        }

        enfocarFilaActual();
    }

    private void enfocarFilaActual() {
        int count = items.size();
        if (count == 0) {
            if (seccion >= 0 && seccion < pestanas.getChildCount()) pestanas.getChildAt(seccion).requestFocus();
            return;
        }
        if (filaIndice < 0) filaIndice = 0;
        if (filaIndice >= count) filaIndice = count - 1;
        View chosen = null;
        for (int i = 0; i < count; i++) {
            View v = items.get(i).view;
            boolean sel = (i == filaIndice);
            Estilo.marcarEnfocado(v, sel);
            if (sel) chosen = v;
        }
        if (chosen != null) {
            chosen.requestFocus();
            desplazar.centrarSuave(chosen);
        }
    }

    private void moverSeleccion(int delta) {
        int count = items.size();
        if (count == 0) return;
        filaIndice = (filaIndice + delta + count) % count;
        enfocarFilaActual();
    }

    private void cambiarFilaActual(int delta) {
        if (items.isEmpty() || filaIndice < 0 || filaIndice >= items.size()) return;
        OpcionItem it = items.get(filaIndice);
        if (delta > 0 && it.onNext != null) it.onNext.run();
        else if (delta < 0 && it.onPrev != null) it.onPrev.run();
    }

    private void activarFilaActual() {
        if (items.isEmpty() || filaIndice < 0 || filaIndice >= items.size()) return;
        OpcionItem it = items.get(filaIndice);
        if (it.onActivate != null) it.onActivate.run();
    }

    private void fila(String label, String[] opciones, Valor val) {
        final int idx = items.size();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Estilo.fila(this));
        row.setPadding(Estilo.dp(this, 18), Estilo.dp(this, 10), Estilo.dp(this, 18), Estilo.dp(this, 10));

        TextView tvLabel = Estilo.texto(this, label, 13.5f, Estilo.TEXTO, true);
        row.addView(tvLabel, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView tvVal = Estilo.texto(this, "", 13f, Estilo.AMBAR, true);
        tvVal.setGravity(Gravity.END);
        Runnable refrescar = () -> {
            int cur = Math.max(0, Math.min(opciones.length - 1, val.leer()));
            tvVal.setText("◀  " + opciones[cur] + "  ▶");
        };
        refrescar.run();
        row.addView(tvVal, new LinearLayout.LayoutParams(-2, -2));

        Runnable next = () -> {
            val.poner((val.leer() + 1) % opciones.length);
            refrescar.run();
        };
        Runnable prev = () -> {
            val.poner((val.leer() + opciones.length - 1) % opciones.length);
            refrescar.run();
        };
        row.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
            next.run();
        });
        Estilo.foco(row, 8, () -> {
            filaIndice = idx;
            desplazar.centrarSuave(row);
        });
        items.add(new OpcionItem(row, next, prev, next));
        row.setTag(new Object[] { val, opciones, refrescar });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 4);
        lp.bottomMargin = Estilo.dp(this, 4);
        filas.addView(row, lp);
    }

    private void botonAccion(String label, boolean acento, Runnable accion) {
        final int idx = items.size();
        Button b = Estilo.boton(this, label, acento);
        b.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
            accion.run();
        });
        Estilo.foco(b, 8, () -> {
            filaIndice = idx;
            desplazar.centrarSuave(b);
        });
        items.add(new OpcionItem(b, accion, null, null));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 5);
        lp.bottomMargin = Estilo.dp(this, 5);
        filas.addView(b, lp);
    }

    private TextView nota(String msg) {
        TextView t = Estilo.texto(this, msg, 11.5f, Estilo.TENUE, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Estilo.dp(this, 10), Estilo.dp(this, 6), Estilo.dp(this, 10), Estilo.dp(this, 2));
        filas.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_BGM && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {}
            Ajustes.setBsoUri(this, uri.toString());
            Ajustes.setMusicaLanzador(this, true);
            MusicaLanzador.actualizar(this);
            mostrar();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event == null) return super.dispatchKeyEvent(null);
        int k = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean primer = event.getRepeatCount() == 0;

        if (k == KeyEvent.KEYCODE_VOLUME_UP
                || k == KeyEvent.KEYCODE_VOLUME_DOWN
                || k == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.dispatchKeyEvent(event);
        }
        if (k == KeyEvent.KEYCODE_BUTTON_R1 || k == KeyEvent.KEYCODE_BUTTON_L1) {
            if (down && primer) {
                long now = SystemClock.uptimeMillis();
                if (now - ultimoAccionMs >= 90L) {
                    ultimoAccionMs = now;
                    seccion = (seccion + (k == KeyEvent.KEYCODE_BUTTON_R1 ? 1 : SECCIONES.length - 1)) % SECCIONES.length;
                    filaIndice = 0;
                    mostrar();
                }
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BACK || Ajustes.esBotonCancelar(this, k)) {
            if (down && primer) finish();
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_W) {
            if (down) {
                long now = SystemClock.uptimeMillis();
                if (primer || now - ultimoMovKeyMs >= 170L) {
                    ultimoMovKeyMs = now;
                    moverSeleccion(-1);
                }
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_S) {
            if (down) {
                long now = SystemClock.uptimeMillis();
                if (primer || now - ultimoMovKeyMs >= 170L) {
                    ultimoMovKeyMs = now;
                    moverSeleccion(1);
                }
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_A) {
            if (down) {
                long now = SystemClock.uptimeMillis();
                if (primer || now - ultimoAccionMs >= 90L) {
                    ultimoAccionMs = now;
                    cambiarFilaActual(-1);
                }
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_D) {
            if (down) {
                long now = SystemClock.uptimeMillis();
                if (primer || now - ultimoAccionMs >= 90L) {
                    ultimoAccionMs = now;
                    cambiarFilaActual(1);
                }
            }
            return true;
        }
        if (Ajustes.esBotonConfirmar(this, k) || k == KeyEvent.KEYCODE_SPACE) {
            if (down && primer) {
                long now = SystemClock.uptimeMillis();
                if (now - ultimoAccionMs >= 110L) {
                    ultimoAccionMs = now;
                    activarFilaActual();
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event != null) {
            int src = event.getSource();
            boolean esMando = (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    || (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
            if (esMando) {
                float y = Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_Y)) > Math.abs(event.getAxisValue(MotionEvent.AXIS_Y))
                        ? event.getAxisValue(MotionEvent.AXIS_HAT_Y) : event.getAxisValue(MotionEvent.AXIS_Y);
                float x = Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_X)) > Math.abs(event.getAxisValue(MotionEvent.AXIS_X))
                        ? event.getAxisValue(MotionEvent.AXIS_HAT_X) : event.getAxisValue(MotionEvent.AXIS_X);
                long now = SystemClock.uptimeMillis();
                if (Math.abs(y) > 0.55f && now - ultimoStickVMs >= 190L) {
                    ultimoStickVMs = now;
                    moverSeleccion(y > 0f ? 1 : -1);
                } else if (Math.abs(y) < 0.25f) {
                    ultimoStickVMs = 0L;
                }
                if (Math.abs(x) > 0.55f && now - ultimoStickHMs >= 190L) {
                    ultimoStickHMs = now;
                    cambiarFilaActual(x > 0f ? 1 : -1);
                } else if (Math.abs(x) < 0.25f) {
                    ultimoStickHMs = 0L;
                }
                return true;
            }
        }
        return super.dispatchGenericMotionEvent(event);
    }
}
