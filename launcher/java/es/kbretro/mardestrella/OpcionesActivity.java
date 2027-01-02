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
    static final int SEC_IMAGEN = 1;
    static final int SEC_AUDIO = 2;
    static final int SEC_CONTROLES = 3;
    static final int SEC_EXTRAS = 4;
    static final int SEC_LOGROS = 5;
    static final int SEC_SISTEMA = 6;

    private static final String[] SECCIONES = { "Juego", "Imagen", "Audio", "Controles", "Extras", "Logros", "Sistema" };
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
    private int vistaSistema = 0; // 0=principal, 1=créditos
    private int filaIndice = 0;
    private final List<OpcionItem> items = new ArrayList<>();
    private Object backCallbackToken = null;
    private long ultimoAccionMs = 0L;
    private long ultimoMovKeyMs = 0L;
    private long ultimoStickVMs = 0L;
    private long ultimoStickHMs = 0L;
    private LinearLayout pestanas, filas;
    private HorizontalScrollView hsvPestanas;
    private Estilo.SmoothScrollView desplazar;
    private View btnVolver;
    private TextView aviso, ayuda;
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
        Ajustes.recargarDesdeIni(this);
        seccion = getIntent().getIntExtra(SECCION, 0);
        backCallbackToken = Estilo.registrarBack(this, this::manejarVolver);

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
        panel.setClipChildren(true);
        panel.setClipToPadding(true);
        Estilo.aplicarPaddingPanel(panel, this);

        LinearLayout cabecera = new LinearLayout(this);
        cabecera.setOrientation(LinearLayout.HORIZONTAL);
        cabecera.setGravity(Gravity.CENTER_VERTICAL);
        cabecera.setClipChildren(false);
        cabecera.setClipToPadding(false);

        btnVolver = Estilo.botonVolver(this, this::manejarVolver);
        LinearLayout.LayoutParams lpBack = new LinearLayout.LayoutParams(Estilo.dp(this, 42), Estilo.dp(this, 34));
        lpBack.rightMargin = Estilo.dp(this, 6);
        cabecera.addView(btnVolver, lpBack);

        hsvPestanas = new HorizontalScrollView(this);
        hsvPestanas.setHorizontalScrollBarEnabled(false);
        hsvPestanas.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hsvPestanas.setFillViewport(true);
        hsvPestanas.setFocusable(false);
        hsvPestanas.setClipChildren(true);
        hsvPestanas.setClipToPadding(true);

        pestanas = new LinearLayout(this);
        pestanas.setGravity(Gravity.CENTER_HORIZONTAL);
        pestanas.setClipChildren(false);
        pestanas.setClipToPadding(false);
        pestanas.setPadding(0, Estilo.dp(this, 4), 0, Estilo.dp(this, 4));
        hsvPestanas.addView(pestanas, new FrameLayout.LayoutParams(-2, -2));
        cabecera.addView(hsvPestanas, new LinearLayout.LayoutParams(0, -2, 1f));
        panel.addView(cabecera, new LinearLayout.LayoutParams(-1, -2));

        desplazar = new Estilo.SmoothScrollView(this);
        filas = new LinearLayout(this);
        filas.setOrientation(LinearLayout.VERTICAL);
        filas.setClipChildren(false);
        filas.setClipToPadding(false);
        int fp = Estilo.dp(this, 14);
        filas.setPadding(fp, Estilo.dp(this, 8), fp, Estilo.dp(this, 8));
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
        ayuda.setPadding(Estilo.dp(this, 22), Estilo.dp(this, 7), Estilo.dp(this, 22), Estilo.dp(this, 7));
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
        Ajustes.recargarDesdeIni(this);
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
        dlg.setOnDismissListener(d -> {
            Estilo.pantallaCompleta(this);
            enfocarFilaActual();
        });
        dlg.show();
    }

    private void manejarVolver() {
        if (seccion == SEC_SISTEMA && vistaSistema != 0) {
            vistaSistema = 0;
            filaIndice = 0;
            mostrar();
        } else {
            finish();
        }
    }

    private void pintarLogrosOpciones(DisplayMetrics dm) {
        final Context c = this;
        List<Ajustes.LogroInfo> logros = Ajustes.leerLogros(c, null);
        java.util.Map<String, String> st = Ajustes.leerStatsGuardado(c);
        Ajustes.PerfilConsola perfil = Ajustes.detectarConsola(c);
        String zone = st.getOrDefault("zone", "");
        String level = st.getOrDefault("level", "0");
        String time = st.getOrDefault("playTime", "");
        String saves = st.getOrDefault("saves", "0");
        String deaths = st.getOrDefault("deaths", "0");
        String autoBak = Ajustes.fechaAutoBackup(c);

        String achSummary;
        if (!logros.isEmpty()) {
            int u = 0;
            for (Ajustes.LogroInfo a : logros) {
                if (a.unlocked) u++;
            }
            int pct = Math.round(u * 100f / logros.size());
            achSummary = u + "/" + logros.size() + " (" + pct + "%)";
        } else {
            achSummary = st.getOrDefault("achievements", "—");
        }

        filaInfo(Idioma.t(c, "Logros desbloqueados"), achSummary);
        filaInfo(Idioma.t(c, "Zona actual"), zone.isEmpty() ? "—" : zone);
        filaInfo(Idioma.t(c, "Nivel del grupo"), "0".equals(level) ? "—" : ("Nv." + level));
        filaInfo(Idioma.t(c, "Tiempo jugado"), time.isEmpty() ? "—" : time);
        filaInfo(Idioma.t(c, "Guardados / Derrotas"), saves + "  /  " + deaths);
        filaInfo(Idioma.t(c, "Consola detectada"), perfil.nombre);
        filaInfo(Idioma.t(c, "Auto-backup"), autoBak.isEmpty() ? Idioma.t(c, "Sin copia") : autoBak);
        fila(Idioma.t(c, "Mostrar logros ocultos"), Idioma.ta(c, "No", "Sí"), new Valor() {
            public int leer() { return Ajustes.mostrarLogrosOcultos(c) ? 1 : 0; }
            public void poner(int v) {
                Ajustes.setMostrarLogrosOcultos(c, v == 1);
                uiHandler.post(OpcionesActivity.this::mostrar);
            }
        });

        if (logros.isEmpty()) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            card.setBackground(Estilo.fila(this));
            card.setPadding(Estilo.dp(this, 22), Estilo.dp(this, 14), Estilo.dp(this, 22), Estilo.dp(this, 14));
            TextView tv = Estilo.texto(this, Idioma.t(c, "Inicia una partida para sincronizar los logros de Sea of Stars."), 12.2f, Estilo.TENUE, false);
            tv.setGravity(Gravity.CENTER);
            card.addView(tv, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Estilo.dp(this, 6);
            lp.bottomMargin = Estilo.dp(this, 4);
            filas.addView(card, lp);
        } else {
            for (Ajustes.LogroInfo a : logros) {
                filaLogro(a);
            }
        }
    }

    private void filaLogro(Ajustes.LogroInfo a) {
        final int idx = items.size();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(Estilo.fila(this));
        row.setPadding(Estilo.dp(this, 20), Estilo.dp(this, 8), Estilo.dp(this, 20), Estilo.dp(this, 8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        boolean ocultar = a.hidden && !a.unlocked && !Ajustes.mostrarLogrosOcultos(this);
        String titulo = (a.unlocked ? "🏆  " : "🔒  ") + (ocultar ? Idioma.t(this, "Logro oculto") : a.title);
        TextView tvTitle = Estilo.texto(this, titulo, 12.2f, a.unlocked ? Estilo.AMBAR : Estilo.TEXTO, true);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        String badge;
        if (a.unlocked) {
            badge = Idioma.t(this, "Completado");
        } else if (a.target > 1) {
            badge = a.progress + "/" + a.target;
        } else {
            badge = "";
        }
        if (!badge.isEmpty()) {
            TextView tvBadge = Estilo.texto(this, badge, 11.2f, a.unlocked ? Estilo.CIAN : Estilo.TENUE, true);
            tvBadge.setGravity(Gravity.END);
            LinearLayout.LayoutParams lpB = new LinearLayout.LayoutParams(-2, -2);
            lpB.leftMargin = Estilo.dp(this, 8);
            top.addView(tvBadge, lpB);
        }
        row.addView(top, new LinearLayout.LayoutParams(-1, -2));

        if (!ocultar && a.desc != null && !a.desc.isEmpty()) {
            TextView tvDesc = Estilo.texto(this, a.desc, 10.8f, Estilo.TENUE, false);
            LinearLayout.LayoutParams lpD = new LinearLayout.LayoutParams(-1, -2);
            lpD.topMargin = Estilo.dp(this, 2);
            row.addView(tvDesc, lpD);
        }

        Estilo.foco(row, 8, () -> {
            filaIndice = idx;
            desplazar.centrarSuave(row);
        });
        row.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
        });
        items.add(new OpcionItem(row, null, null, null));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 3);
        lp.bottomMargin = Estilo.dp(this, 3);
        filas.addView(row, lp);
    }

    private void filaInfo(String label, String valor) {
        final int idx = items.size();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Estilo.fila(this));
        row.setMinimumHeight(Estilo.dp(this, 38));
        row.setPadding(Estilo.dp(this, 22), Estilo.dp(this, 8), Estilo.dp(this, 22), Estilo.dp(this, 8));
        row.addView(Estilo.texto(this, label, 12.5f, Estilo.TEXTO, true), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView tv = Estilo.texto(this, valor, 12.2f, Estilo.AMBAR, true);
        tv.setGravity(Gravity.END);
        row.addView(tv, new LinearLayout.LayoutParams(-2, -2));
        Estilo.foco(row, 8, () -> {
            filaIndice = idx;
            desplazar.centrarSuave(row);
        });
        row.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
        });
        items.add(new OpcionItem(row, null, null, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 3);
        lp.bottomMargin = Estilo.dp(this, 3);
        filas.addView(row, lp);
    }

    private void pintarCreditos(DisplayMetrics dm) {
        final Context c = this;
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

        botonAccion(Idioma.t(c, "↩  Volver"), true, () -> {
            vistaSistema = 0;
            filaIndice = 0;
            mostrar();
        });
    }

    private void mostrar() {
        actualizarBtnVolver();
        uiHandler.removeCallbacks(ocultarAviso);
        if (aviso != null) aviso.setVisibility(View.GONE);
        items.clear();
        desplazar.cancelarAnim();
        desplazar.scrollTo(0, 0);
        ayuda.setText(Ajustes.ayudaOpciones(this));

        boolean es11 = Estilo.esPantallaUnoAUno(this);
        boolean esCuad = Estilo.esPantallaCuadrada(this);
        int tabH = Estilo.dp(this, 34);
        int tabPadH = Estilo.dp(this, es11 ? 8 : (esCuad ? 11 : 16));
        pestanas.removeAllViews();
        View tabActivaView = null;
        for (int i = 0; i < SECCIONES.length; i++) {
            final int n = i;
            boolean activa = (i == seccion);
            TextView t = Estilo.texto(this, Idioma.t(this, SECCIONES[i]), es11 ? 10.6f : (esCuad ? 11.4f : 12.8f),
                    activa ? Color.rgb(255, 245, 212) : Color.rgb(206, 216, 232), true);
            t.setShadowLayer(4, 0, 1, Color.argb(210, 0, 0, 0));
            t.setGravity(Gravity.CENTER);
            t.setIncludeFontPadding(false);
            t.setSingleLine(true);
            t.setMinHeight(tabH);
            t.setMinimumHeight(tabH);
            t.setPadding(tabPadH, 0, tabPadH, 0);
            t.setBackground(Estilo.pestana(this, activa));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, tabH);
            tp.setMargins(Estilo.dp(this, 2), 0, Estilo.dp(this, 2), 0);
            t.setOnClickListener(v -> { seccion = n; vistaSistema = 0; filaIndice = 0; mostrar(); });
            t.setFocusable(false);
            pestanas.addView(t, tp);
            if (activa) tabActivaView = t;
        }
        if (hsvPestanas != null && tabActivaView != null) {
            final View targetTab = tabActivaView;
            hsvPestanas.post(() -> {
                int x = targetTab.getLeft() - (hsvPestanas.getWidth() - targetTab.getWidth()) / 2;
                hsvPestanas.smoothScrollTo(Math.max(0, x), 0);
            });
        }

        filas.removeAllViews();
        final Context c = this;
        DisplayMetrics dm = getResources().getDisplayMetrics();

        switch (seccion) {
            case SEC_JUEGO: {
                fila(Idioma.t(c, "Velocidad Turbo"), Idioma.ta(c, Ajustes.TURBO_ES), new Valor() {
                    public int leer() { return Ajustes.turboMode(c); }
                    public void poner(int v) { Ajustes.setTurboMode(c, v); }
                });
                fila(Idioma.t(c, "Idioma"), Idioma.opciones(c), new Valor() {
                    public int leer() { return Ajustes.language(c); }
                    public void poner(int v) { Ajustes.setLanguage(c, v); uiHandler.post(OpcionesActivity.this::mostrar); }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerJuego(c), "Ajustes de la sección restablecidos."));
                break;
            }

            case SEC_IMAGEN: {
                fila(Idioma.t(c, "Relación de aspecto"),
                        Idioma.ta(c, "Auto (Pantalla)", "4:3 Real", "16:9", "16:10", "3:2", "1:1 (Cuadrado)"),
                        new Valor() {
                            public int leer() { return Ajustes.aspectMode(c); }
                            public void poner(int v) { Ajustes.setAspectMode(c, v); }
                        });
                fila(Idioma.t(c, "Zoom de cámara"), Idioma.ta(c, Ajustes.FOV_LABELS_ES), new Valor() {
                    public int leer() { return Ajustes.fovIndex(c); }
                    public void poner(int v) { Ajustes.setFovIndex(c, v); }
                });
                fila(Idioma.t(c, "Brillo"), Idioma.ta(c, Ajustes.BRIGHT_ES), new Valor() {
                    public int leer() { return Ajustes.brightnessIdx(c); }
                    public void poner(int v) { Ajustes.setBrightnessIdx(c, v); }
                });
                fila(Idioma.t(c, "Saturación (GPU)"), Idioma.ta(c, Ajustes.PP_SAT_ES), new Valor() {
                    public int leer() { return Ajustes.ppSaturationIdx(c); }
                    public void poner(int v) { Ajustes.setPpSaturationIdx(c, v); }
                });
                fila(Idioma.t(c, "Contraste (GPU)"), Idioma.ta(c, Ajustes.PP_CON_ES), new Valor() {
                    public int leer() { return Ajustes.ppContrastIdx(c); }
                    public void poner(int v) { Ajustes.setPpContrastIdx(c, v); }
                });
                fila(Idioma.t(c, "Bloom mágico (GPU)"), Idioma.ta(c, Ajustes.PP_BLOOM_ES), new Valor() {
                    public int leer() { return Ajustes.ppBloomIdx(c); }
                    public void poner(int v) { Ajustes.setPpBloomIdx(c, v); }
                });
                fila(Idioma.t(c, "Filtrado de píxel"), Idioma.ta(c, Ajustes.UPSCALER_ES), new Valor() {
                    public int leer() { return Ajustes.upscalerMode(c); }
                    public void poner(int v) { Ajustes.setUpscalerMode(c, v); }
                });
                fila(Idioma.t(c, "Ajuste de pantalla"), Idioma.ta(c, "Escala entera (Bordes)", "Llenar pantalla"), new Valor() {
                    public int leer() { return Ajustes.pixelStretch(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setPixelStretch(c, v == 1); }
                });
                fila(Idioma.t(c, "Perfil visual rápido"), Idioma.ta(c, Ajustes.PERFIL_VISUAL_ES), new Valor() {
                    public int leer() { return Ajustes.detectarPerfilVisual(c); }
                    public void poner(int v) {
                        if (v > 0) {
                            Ajustes.aplicarPerfilVisual(c, v);
                            mostrar();
                        }
                    }
                });
                fila(Idioma.t(c, "Filtro visual"), Idioma.ta(c, Ajustes.FILTROS_ES), new Valor() {
                    public int leer() { return Ajustes.visualFilter(c); }
                    public void poner(int v) { Ajustes.setVisualFilter(c, v); }
                });
                fila(Idioma.t(c, "Intensidad del filtro"), Idioma.ta(c, Ajustes.INTENSIDAD_ES), new Valor() {
                    public int leer() { return Ajustes.sharpness(c); }
                    public void poner(int v) { Ajustes.setSharpness(c, v); }
                });
                fila(Idioma.t(c, "Barras de cinemática"), Idioma.ta(c, "Mostrar", "Ocultar"), new Valor() {
                    public int leer() { return Ajustes.hideCutsceneBars(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setHideCutsceneBars(c, v == 1); }
                });
                fila(Idioma.t(c, "Ignorar Safe Area"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.ignoreSafeArea(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setIgnoreSafeArea(c, v == 1); }
                });
                fila(Idioma.t(c, "Frecuencia objetivo"), new String[] { "30 FPS", "60 FPS", "120 FPS" }, new Valor() {
                    public int leer() {
                        int cur = Ajustes.targetFps(c);
                        return cur == 30 ? 0 : (cur == 120 ? 2 : 1);
                    }
                    public void poner(int v) { Ajustes.setTargetFps(c, Ajustes.FPS_VALS[v]); }
                });
                fila(Idioma.t(c, "Contador de FPS"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.fpsCounter(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setFpsCounter(c, v == 1); }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerImagen(c), "Ajustes de la sección restablecidos."));
                break;
            }

            case SEC_AUDIO: {
                fila(Idioma.t(c, "Volumen general"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volMasterIdx(c); }
                    public void poner(int v) { Ajustes.setVolMasterIdx(c, v); }
                });
                fila(Idioma.t(c, "Volumen de la música"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volMusicIdx(c); }
                    public void poner(int v) { Ajustes.setVolMusicIdx(c, v); }
                });
                fila(Idioma.t(c, "Volumen de los efectos"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volSfxIdx(c); }
                    public void poner(int v) { Ajustes.setVolSfxIdx(c, v); }
                });
                fila(Idioma.t(c, "Volumen ambiental"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volAmbienceIdx(c); }
                    public void poner(int v) { Ajustes.setVolAmbienceIdx(c, v); }
                });
                fila(Idioma.t(c, "Música del lanzador"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.musicaLanzador(c) ? 1 : 0; }
                    public void poner(int v) {
                        Ajustes.setMusicaLanzador(c, v == 1);
                        MusicaLanzador.actualizar(c);
                    }
                });
                fila(Idioma.t(c, "Pista de música"), Idioma.ta(c, Ajustes.BGM_TRACKS_ES), new Valor() {
                    public int leer() { return Ajustes.bgmTrack(c); }
                    public void poner(int v) {
                        Ajustes.setBsoUri(c, "");
                        Ajustes.setBgmTrack(c, v);
                        MusicaLanzador.actualizar(c);
                    }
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
                            Ajustes.restablecerAudio(c);
                            MusicaLanzador.actualizar(c);
                        }, "Ajustes de la sección restablecidos."));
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
                fila(Idioma.t(c, "Asistencia golpes rítmicos"), Idioma.ta(c, Ajustes.TIMED_HIT_ES), new Valor() {
                    public int leer() { return Ajustes.timedHitAssist(c); }
                    public void poner(int v) { Ajustes.setTimedHitAssist(c, v); }
                });
                fila(Idioma.t(c, "Zona muerta del stick"), Idioma.ta(c, Ajustes.STICK_DZ_ES), new Valor() {
                    public int leer() { return Ajustes.stickDeadzoneIdx(c); }
                    public void poner(int v) { Ajustes.setStickDeadzoneIdx(c, v); }
                });
                fila(Idioma.t(c, "Sensibilidad del stick"), Idioma.ta(c, Ajustes.STICK_SENS_ES), new Valor() {
                    public int leer() { return Ajustes.stickSensIdx(c); }
                    public void poner(int v) { Ajustes.setStickSensIdx(c, v); }
                });
                fila(Idioma.t(c, "Atajo Turbo"), Idioma.ta(c, Ajustes.TURBO_KEY_ES), new Valor() {
                    public int leer() { return Ajustes.turboKey(c); }
                    public void poner(int v) { Ajustes.setTurboKey(c, v); }
                });
                fila(Idioma.t(c, "Atajos Select + L1/R1"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.atajosGuardado(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setAtajosGuardado(c, v == 1); }
                });
                fila(Idioma.t(c, "Vibración"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.vibracion(c) ? 1 : 0; }
                    public void poner(int v) {
                        boolean on = (v == 1);
                        Ajustes.setVibracion(c, on);
                        JuegoActivity.setVibracionActiva(on);
                        if (on) JuegoActivity.probarVibracion(c);
                        else JuegoActivity.detenerVibracion();
                    }
                });
                botonAccion(Idioma.t(c, "📳  Probar vibración"), false, () -> {
                    JuegoActivity.probarVibracion(c);
                    mostrarAviso(JuegoActivity.diagnosticarVibracion(c));
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerControles(c), "Ajustes de la sección restablecidos."));
                break;
            }

            case SEC_EXTRAS: {
                fila(Idioma.t(c, "Invencibilidad (Sin daño)"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.godMode(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setGodMode(c, v == 1); }
                });
                fila(Idioma.t(c, "Multiplicador de daño"), Idioma.ta(c, Ajustes.DMG_MULT_ES), new Valor() {
                    public int leer() { return Ajustes.damageMult(c); }
                    public void poner(int v) { Ajustes.setDamageMult(c, v); }
                });
                fila(Idioma.t(c, "Multiplicador de EXP"), Idioma.ta(c, Ajustes.XP_MULT_ES), new Valor() {
                    public int leer() { return Ajustes.xpMult(c); }
                    public void poner(int v) { Ajustes.setXpMult(c, v); }
                });
                fila(Idioma.t(c, "Multiplicador de Oro"), Idioma.ta(c, Ajustes.GOLD_MULT_ES), new Valor() {
                    public int leer() { return Ajustes.goldMult(c); }
                    public void poner(int v) { Ajustes.setGoldMult(c, v); }
                });
                fila(Idioma.t(c, "MP infinito"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.infiniteMp(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setInfiniteMp(c, v == 1); }
                });
                fila(Idioma.t(c, "Combo y Definitiva infinitos"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.infiniteComboUlt(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setInfiniteComboUlt(c, v == 1); }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer trucos y Turbo"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerExtras(c), "Ajustes de la sección restablecidos."));
                break;
            }

            case SEC_LOGROS: {
                pintarLogrosOpciones(dm);
                break;
            }

            default: { // SEC_SISTEMA (última pestaña)
                if (vistaSistema == 1) {
                    pintarCreditos(dm);
                } else {
                    Ajustes.PerfilConsola perfil = Ajustes.detectarConsola(c);
                    fila(Idioma.t(c, "Auto-backup al salir"), Idioma.ta(c, "No", "Sí"), new Valor() {
                        public int leer() { return Ajustes.autoBackup(c) ? 1 : 0; }
                        public void poner(int v) { Ajustes.setAutoBackup(c, v == 1); }
                    });
                    fila(Idioma.t(c, "Fondo animado del lanzador"), Idioma.ta(c, "No", "Sí"), new Valor() {
                        public int leer() { return Ajustes.fondoAnimado(c) ? 1 : 0; }
                        public void poner(int v) { Ajustes.setFondoAnimado(c, v == 1); }
                    });
                    botonAccion(Idioma.t(c, "📱  Aplicar perfil detectado") + " (" + perfil.nombre + ")", false, () -> {
                        Ajustes.aplicarPerfilDetectado(c);
                        mostrar();
                        mostrarAviso(Idioma.t(c, "Perfil aplicado:") + " " + perfil.nombre);
                    });
                    botonAccion(Idioma.t(c, "📤  Compartir registro del último cierre"), false, this::compartirRegistro);
                    botonAccion(Idioma.t(c, "★  Créditos"), false, () -> {
                        vistaSistema = 1;
                        filaIndice = 0;
                        mostrar();
                    });
                    botonAccion(Idioma.t(c, "↺  Restablecer todos los ajustes"), false, () ->
                            confirmarRestablecer(true, () -> {
                                Ajustes.restablecerTodo(c);
                                MusicaLanzador.actualizar(c);
                            }, "Todos los ajustes restablecidos."));
                }
                break;
            }
        }

        enfocarFilaActual();
        if (filas != null) filas.post(this::enfocarFilaActual);
    }

    /** Envía como texto el error guardado, la traza y el logcat propio de la app. */
    private void compartirRegistro() {
        StringBuilder sb = new StringBuilder(Ajustes.resumenDiagnostico(this));
        sb.append("\n\n--- logcat ---\n");
        try {
            // Una app solo ve sus propias líneas; incluye el proceso :game
            Process p = new ProcessBuilder("logcat", "-d", "-b", "main,system,crash", "-t", "600")
                    .redirectErrorStream(true).start();
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), "UTF-8"))) {
                String linea;
                while ((linea = r.readLine()) != null) sb.append(linea).append('\n');
            }
        } catch (Exception e) {
            sb.append("No se pudo leer logcat: ").append(e);
        }
        // El Intent tiene un tamaño máximo: se conserva el principio y el final
        String texto = sb.length() <= 90000 ? sb.toString()
                : sb.substring(0, 15000) + "\n[...]\n" + sb.substring(sb.length() - 75000);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, Idioma.t(this, "Registro de Mardestrella"));
        i.putExtra(Intent.EXTRA_TEXT, texto);
        try {
            startActivity(Intent.createChooser(i, Idioma.t(this, "Compartir registro")));
        } catch (Exception e) {
            mostrarAviso(Idioma.t(this, "No hay ninguna app para compartir texto."));
        }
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
        row.setMinimumHeight(Estilo.dp(this, 42));
        row.setPadding(Estilo.dp(this, 22), Estilo.dp(this, 10), Estilo.dp(this, 22), Estilo.dp(this, 10));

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
                    vistaSistema = 0;
                    filaIndice = 0;
                    mostrar();
                }
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BACK || Ajustes.esBotonCancelar(this, k)) {
            if (down && primer) manejarVolver();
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
