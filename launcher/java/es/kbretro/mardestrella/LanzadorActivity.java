package es.kbretro.mardestrella;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.widget.ScrollView;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Lanzador principal de Mardestrella (patrón visual y navegación de País Coronario). */
public class LanzadorActivity extends Activity {
    private static final String[] ICONOS = {
            "icono_jugar", "icono_importar", "icono_opciones", "icono_graficos", "icono_logros", "icono_backup", "icono_salir"
    };
    private static final String[] NOMBRES = {
            "Jugar", "Inicio rápido", "Opciones", "Imagen", "Logros", "Backup", "Salir"
    };

    private FrameLayout raiz;
    private FrameLayout overlayIntro;
    private FrameLayout overlaySalir;
    private Button btnSalirNo, btnSalirSi;
    private TextView estado, ayuda, avisoLanzador, txtSalirTitulo, txtSalirMsg, txtSalirAyuda;
    private final ImageButton[] botones = new ImageButton[ICONOS.length];
    private final Estilo.MarcoIconoLanzadorDrawable[] marcos = new Estilo.MarcoIconoLanzadorDrawable[ICONOS.length];
    private int ultimo = 0;
    private int salirIndice = 0;
    private Object backCallbackToken = null;
    private boolean introActiva;
    private boolean introSaltable;
    private boolean actividadVisible;
    private boolean recargandoRanura;
    private Runnable tareaRecargarRanura;
    private MediaPlayer introPlayer;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable introTimeout = () -> cerrarIntro(false);

    private FondoVivoView fondoVivo;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ajustes.recargarDesdeIni(this);
        Ajustes.migrarVersion(this);
        Ajustes.sincronizarIni(this);
        backCallbackToken = Estilo.registrarBack(this, this::manejarBack);

        raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Estilo.FONDO);

        ImageView fondo = new ImageView(this);
        fondo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bg = Estilo.fondoPantalla(this);
        if (bg != null) fondo.setImageBitmap(bg);
        raiz.addView(fondo, new FrameLayout.LayoutParams(-1, -1));

        fondoVivo = new FondoVivoView(this, Estilo.esPantallaCuadrada(this));
        raiz.addView(fondoVivo, new FrameLayout.LayoutParams(-1, -1));

        // Sombra inferior suave para que los iconos destaquen limpiamente
        View grad = new View(this);
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { Color.argb(0, 8, 12, 24), Color.argb(145, 6, 10, 22), Color.argb(215, 6, 10, 22) });
        grad.setBackground(gd);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sombraAlto = Math.round(dm.heightPixels * 0.34f);
        raiz.addView(grad, new FrameLayout.LayoutParams(-1, sombraAlto, Gravity.BOTTOM));

        // Barra inferior de iconos (mismo patrón que País Coronario)
        boolean es11 = Estilo.esPantallaUnoAUno(this);
        boolean esCuad = Estilo.esPantallaCuadrada(this);
        LinearLayout bloque = new LinearLayout(this);
        bloque.setOrientation(LinearLayout.VERTICAL);
        bloque.setGravity(Gravity.CENTER_HORIZONTAL);
        bloque.setClipChildren(false);
        bloque.setClipToPadding(false);

        LinearLayout filaIconos = new LinearLayout(this);
        filaIconos.setOrientation(LinearLayout.HORIZONTAL);
        filaIconos.setGravity(Gravity.CENTER);
        filaIconos.setClipChildren(false);
        filaIconos.setClipToPadding(false);

        int lado = es11 ? Estilo.dp(this, 48) : (esCuad ? Estilo.dp(this, 54) : Estilo.dp(this, 62));
        lado = Math.min(lado, Math.round(dm.widthPixels * 0.90f / ICONOS.length) - Estilo.dp(this, es11 ? 6 : 10));
        int padIc = Math.max(Estilo.dp(this, 6), lado / 5);
        int margen = es11 ? Estilo.dp(this, 3) : (esCuad ? Estilo.dp(this, 5) : Estilo.dp(this, 8));

        for (int i = 0; i < ICONOS.length; i++) {
            final int idx = i;
            ImageButton boton = new ImageButton(this);
            marcos[i] = new Estilo.MarcoIconoLanzadorDrawable(this);
            boton.setBackground(marcos[i]);
            boton.setScaleType(ImageView.ScaleType.FIT_CENTER);
            boton.setPadding(padIc, padIc, padIc, padIc);
            Bitmap ic = Estilo.cargarAsset(this, ICONOS[i] + ".png");
            if (ic != null) boton.setImageBitmap(ic);
            boton.setContentDescription(Idioma.t(this, NOMBRES[i]));
            boton.setFocusable(true);
            boton.setFocusableInTouchMode(false);
            boton.setOnClickListener(v -> pulsar(idx));
            boton.setOnFocusChangeListener((v, has) -> {
                if (has) {
                    ultimo = idx;
                    actualizarSeleccion();
                }
                v.animate().scaleX(has ? 1.12f : 1f).scaleY(has ? 1.12f : 1f).setDuration(110).start();
            });
            botones[i] = boton;

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(lado, lado);
            lp.setMargins(margen, Estilo.dp(this, 6), margen, Estilo.dp(this, 4));
            filaIconos.addView(boton, lp);
        }

        bloque.addView(filaIconos, new LinearLayout.LayoutParams(-2, -2));

        estado = Estilo.texto(this, Idioma.t(this, NOMBRES[ultimo]), esCuad ? 17 : 19, Estilo.AMBAR, true);
        estado.setShadowLayer(8, 0, 1, Color.argb(230, 0, 0, 0));
        estado.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpe = new LinearLayout.LayoutParams(-2, -2);
        lpe.topMargin = Estilo.dp(this, 2);
        bloque.addView(estado, lpe);

        ayuda = Estilo.texto(this, Ajustes.ayudaLanzador(this), 11.5f, Estilo.TENUE, false);
        ayuda.setShadowLayer(5, 0, 1, Color.argb(220, 0, 0, 0));
        ayuda.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpa = new LinearLayout.LayoutParams(-2, -2);
        lpa.topMargin = Estilo.dp(this, 2);
        bloque.addView(ayuda, lpa);

        FrameLayout.LayoutParams lpb = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lpb.bottomMargin = esCuad ? Estilo.dp(this, 18) : Estilo.dp(this, 20);
        raiz.addView(bloque, lpb);

        // Etiqueta discreta de versión arriba a la derecha
        TextView badge = Estilo.texto(this, "MARDESTRELLA v" + Ajustes.VERSION, 11, Color.argb(190, 244, 241, 232), true);
        badge.setShadowLayer(6, 0, 1, Color.BLACK);
        FrameLayout.LayoutParams lpBadge = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        lpBadge.topMargin = Estilo.dp(this, 12);
        lpBadge.rightMargin = Estilo.dp(this, 16);
        raiz.addView(badge, lpBadge);

        // Aviso temporal superior centrado (ej. sin partidas guardadas para Inicio rápido)
        avisoLanzador = Estilo.avisoBanner(this, "");
        avisoLanzador.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpAviso = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lpAviso.topMargin = Estilo.dp(this, 14);
        raiz.addView(avisoLanzador, lpAviso);

        construirDialogoSalir();
        setContentView(raiz);
        Estilo.pantallaCompleta(this);

        actualizarSeleccion();
        botones[ultimo].requestFocus();

        boolean desdeJuego = getIntent().getBooleanExtra("desde_juego", false);
        int ranuraMenu = getIntent() != null ? getIntent().getIntExtra("recargar_ranura", -1) : -1;
        if (ranuraMenu >= 0) {
            getIntent().removeExtra("recargar_ranura");
            programarRecargaRanura(ranuraMenu);
        } else if (savedInstanceState == null && !desdeJuego) {
            iniciarIntro();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra("desde_juego", false)) {
            cerrarIntro(true);
        }
        int ranuraMenu = intent != null ? intent.getIntExtra("recargar_ranura", -1) : -1;
        if (ranuraMenu >= 0) {
            intent.removeExtra("recargar_ranura");
            programarRecargaRanura(ranuraMenu);
        }
    }

    private void programarRecargaRanura(final int ranura) {
        recargandoRanura = true;
        if (tareaRecargarRanura != null) {
            handler.removeCallbacks(tareaRecargarRanura);
        }
        MusicaLanzador.parar();
        mostrarAviso(Idioma.t(this, "Cargando partida…"));
        tareaRecargarRanura = () -> {
            recargandoRanura = false;
            tareaRecargarRanura = null;
            lanzarRanuraDesdeMenu(ranura);
        };
        handler.postDelayed(tareaRecargarRanura, 900L); // espera a que muera el proceso :game anterior
    }

    /** Arranca el juego cargando la ranura elegida desde el menú rápido (nuevo proceso :game). */
    private void lanzarRanuraDesdeMenu(int ranura) {
        Ajustes.recargarDesdeIni(this);
        Ajustes.setPendingQuickLoad(this, ranura);
        Ajustes.iniciarTrace(this, "00: Lanzador (menú rápido) -> JuegoActivity ranura " + ranura);
        MusicaLanzador.parar();
        Intent juego = new Intent(this, JuegoActivity.class);
        juego.putExtra("quick_load_slot", ranura);
        juego.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(juego);
        overridePendingTransition(0, 0);
    }

    @Override protected void onResume() {
        super.onResume();
        actividadVisible = true;
        Ajustes.recargarDesdeIni(this);
        Estilo.pantallaCompleta(this);
        refrescarTextos();
        actualizarSeleccion();
        if (fondoVivo != null) {
            if (Ajustes.fondoAnimado(this)) {
                fondoVivo.setVisibility(View.VISIBLE);
                fondoVivo.iniciar();
            } else {
                fondoVivo.parar();
                fondoVivo.setVisibility(View.GONE);
            }
        }
        if (!introActiva && !recargandoRanura) {
            MusicaLanzador.entrar(this);
            if (botones[ultimo] != null) botones[ultimo].requestFocus();
        }
    }

    @Override protected void onPause() {
        actividadVisible = false;
        if (fondoVivo != null) fondoVivo.parar();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (tareaRecargarRanura != null) {
            handler.removeCallbacks(tareaRecargarRanura);
            tareaRecargarRanura = null;
            recargandoRanura = false;
        }
        Estilo.desregistrarBack(this, backCallbackToken);
        backCallbackToken = null;
        cerrarIntro(true);
        if (isFinishing()) {
            MusicaLanzador.parar();
        }
        super.onDestroy();
    }

    private void manejarBack() {
        if (introActiva) {
            if (introSaltable) cerrarIntro(false);
            return;
        }
        if (overlaySalir != null && overlaySalir.getVisibility() == View.VISIBLE) {
            cerrarDialogoSalir();
        } else {
            mostrarDialogoSalir();
        }
    }

    private final Runnable ocultarAvisoLanzador = () -> {
        if (avisoLanzador != null) {
            avisoLanzador.animate().alpha(0f).setDuration(220)
                    .withEndAction(() -> avisoLanzador.setVisibility(View.GONE)).start();
        }
    };

    private void mostrarAviso(String msg) {
        if (avisoLanzador == null) return;
        handler.removeCallbacks(ocultarAvisoLanzador);
        avisoLanzador.setText(msg);
        avisoLanzador.animate().cancel();
        avisoLanzador.setAlpha(0f);
        avisoLanzador.setVisibility(View.VISIBLE);
        avisoLanzador.bringToFront();
        avisoLanzador.animate().alpha(1f).setDuration(180).start();
        handler.postDelayed(ocultarAvisoLanzador, 2800L);
    }

    private void refrescarTextos() {
        for (int i = 0; i < botones.length; i++) {
            if (botones[i] != null) botones[i].setContentDescription(Idioma.t(this, NOMBRES[i]));
        }
        actualizarSeleccion();
        if (ayuda != null) ayuda.setText(Ajustes.ayudaLanzador(this));
        if (txtSalirTitulo != null) txtSalirTitulo.setText(Idioma.t(this, "¿Quieres salir?"));
        if (txtSalirMsg != null) txtSalirMsg.setText(Idioma.t(this, "Se cerrará el lanzador de Mardestrella."));
        if (btnSalirNo != null) btnSalirNo.setText(Idioma.t(this, "No"));
        if (btnSalirSi != null) btnSalirSi.setText(Idioma.t(this, "Sí"));
        if (txtSalirAyuda != null) txtSalirAyuda.setText(Ajustes.ayudaSalir(this));
    }

    private void actualizarSeleccion() {
        for (int i = 0; i < marcos.length; i++) {
            if (marcos[i] != null) marcos[i].setSeleccionado(i == ultimo);
        }
        if (estado != null && ultimo >= 0 && ultimo < NOMBRES.length) {
            if (ultimo == 1) {
                if (Ajustes.tienePartidasGuardadas(this)) {
                    String resumen = Ajustes.leerResumenRanura(this, 0);
                    if (!resumen.isEmpty()) {
                        estado.setText(Idioma.t(this, "Inicio rápido") + "  ·  " + resumen);
                    } else {
                        String f = Ajustes.fechaArchivo(Ajustes.buscarArchivoRanura(this, 0));
                        estado.setText(Idioma.t(this, "Inicio rápido") + (f.isEmpty() ? "" : " · " + f));
                    }
                } else {
                    estado.setText(Idioma.t(this, "Inicio rápido (sin partidas)"));
                }
            } else if (ultimo == 4) {
                String sum = Ajustes.resumenLogrosCorto(this);
                estado.setText(sum.isEmpty()
                        ? Idioma.t(this, "Logros")
                        : (Idioma.t(this, "Logros") + "  ·  " + sum));
            } else {
                estado.setText(Idioma.t(this, NOMBRES[ultimo]));
            }
        }
    }

    private void pulsar(int n) {
        if (recargandoRanura) return;
        ultimo = n;
        actualizarSeleccion();
        switch (n) {
            case 0: // Jugar normal
                Ajustes.setPendingQuickLoad(this, -1);
                Ajustes.limpiarUltimoError(this);
                Ajustes.iniciarTrace(this, "00: Lanzador -> startActivity(JuegoActivity)");
                MusicaLanzador.parar();
                startActivity(new Intent(this, JuegoActivity.class));
                break;
            case 1: // Inicio rápido (última partida)
                if (!Ajustes.tienePartidasGuardadas(this)) {
                    mostrarAviso(Idioma.t(this, "No hay partidas guardadas todavía."));
                    return;
                }
                Ajustes.setPendingQuickLoad(this, 0);
                Ajustes.limpiarUltimoError(this);
                Ajustes.iniciarTrace(this, "00: Lanzador (QuickLoad) -> startActivity(JuegoActivity)");
                MusicaLanzador.parar();
                startActivity(new Intent(this, JuegoActivity.class).putExtra("quick_load_slot", 0));
                break;
            case 2: // Opciones
                startActivity(new Intent(this, OpcionesActivity.class));
                break;
            case 3: // Imagen
                startActivity(new Intent(this, OpcionesActivity.class)
                        .putExtra(OpcionesActivity.SECCION, OpcionesActivity.SEC_IMAGEN));
                break;
            case 4: // Logros
                startActivity(new Intent(this, OpcionesActivity.class)
                        .putExtra(OpcionesActivity.SECCION, OpcionesActivity.SEC_LOGROS));
                break;
            case 5: // Backup
                startActivity(new Intent(this, BackupActivity.class));
                break;
            default: // Salir
                mostrarDialogoSalir();
                break;
        }
    }

    private void construirDialogoSalir() {
        overlaySalir = new FrameLayout(this);
        overlaySalir.setBackgroundColor(Color.argb(185, 6, 10, 22));
        overlaySalir.setVisibility(View.GONE);
        overlaySalir.setClickable(true);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setBackground(Estilo.panel(this));
        Estilo.aplicarPaddingPanel(panel, this);

        txtSalirTitulo = Estilo.texto(this, Idioma.t(this, "¿Quieres salir?"), 19, Estilo.AMBAR, true);
        txtSalirTitulo.setShadowLayer(6, 0, 0, Estilo.CARMESI);
        txtSalirTitulo.setGravity(Gravity.CENTER);
        panel.addView(txtSalirTitulo);

        txtSalirMsg = Estilo.texto(this, Idioma.t(this, "Se cerrará el lanzador de Mardestrella."), 13, Estilo.TENUE, false);
        txtSalirMsg.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpm = new LinearLayout.LayoutParams(-2, -2);
        lpm.topMargin = Estilo.dp(this, 6);
        lpm.bottomMargin = Estilo.dp(this, 18);
        panel.addView(txtSalirMsg, lpm);

        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setGravity(Gravity.CENTER);

        btnSalirNo = Estilo.boton(this, Idioma.t(this, "No"), false);
        btnSalirNo.setMinWidth(Estilo.dp(this, 108));
        btnSalirNo.setOnClickListener(v -> cerrarDialogoSalir());
        Estilo.foco(btnSalirNo, 8, null);

        btnSalirSi = Estilo.boton(this, Idioma.t(this, "Sí"), true);
        btnSalirSi.setMinWidth(Estilo.dp(this, 108));
        btnSalirSi.setOnClickListener(v -> {
            MusicaLanzador.parar();
            finishAndRemoveTask();
        });
        Estilo.foco(btnSalirSi, 8, null);

        LinearLayout.LayoutParams bp1 = new LinearLayout.LayoutParams(-2, -2);
        bp1.rightMargin = Estilo.dp(this, 12);
        fila.addView(btnSalirNo, bp1);
        fila.addView(btnSalirSi, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(fila);

        txtSalirAyuda = Estilo.texto(this, Idioma.t(this, "◀ ▶ elegir  ·  Ⓐ confirmar  ·  Ⓑ cancelar"), 11, Estilo.TENUE, false);
        txtSalirAyuda.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpa = new LinearLayout.LayoutParams(-2, -2);
        lpa.topMargin = Estilo.dp(this, 14);
        panel.addView(txtSalirAyuda, lpa);

        overlaySalir.addView(panel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        raiz.addView(overlaySalir, new FrameLayout.LayoutParams(-1, -1));
    }

    private void enfocarSalir() {
        if (btnSalirNo == null || btnSalirSi == null) return;
        Estilo.marcarEnfocado(btnSalirNo, salirIndice == 0);
        Estilo.marcarEnfocado(btnSalirSi, salirIndice == 1);
        (salirIndice == 0 ? btnSalirNo : btnSalirSi).requestFocus();
    }

    private void mostrarDialogoSalir() {
        if (overlaySalir == null || overlaySalir.getVisibility() == View.VISIBLE) return;
        salirIndice = 0;
        overlaySalir.setAlpha(0f);
        overlaySalir.setVisibility(View.VISIBLE);
        overlaySalir.bringToFront();
        overlaySalir.animate().alpha(1f).setDuration(140).start();
        enfocarSalir();
    }

    private void cerrarDialogoSalir() {
        if (overlaySalir == null || overlaySalir.getVisibility() != View.VISIBLE) return;
        overlaySalir.setVisibility(View.GONE);
        if (botones[ultimo] != null) botones[ultimo].requestFocus();
        Estilo.pantallaCompleta(this);
    }

    private void iniciarIntro() {
        try {
            final AssetFileDescriptor afd = getAssets().openFd(Estilo.ASSETS_DIR + "intro_productora.mp4");
            introActiva = true;
            introSaltable = Ajustes.introVista(this);
            overlayIntro = new FrameLayout(this);
            overlayIntro.setBackgroundColor(Color.BLACK);
            overlayIntro.setClickable(true);
            overlayIntro.setOnClickListener(v -> { if (introSaltable) cerrarIntro(false); });

            TextureView tv = new TextureView(this);
            overlayIntro.addView(tv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

            if (introSaltable) {
                TextView saltar = Estilo.texto(this, Idioma.t(this, "Ⓑ Saltar"), 12, Estilo.TEXTO, true);
                saltar.setBackground(Estilo.redondeado(Color.argb(180, 10, 15, 30), Estilo.dp(this, 14), Estilo.AMBAR, Estilo.dp(this, 1)));
                saltar.setPadding(Estilo.dp(this, 12), Estilo.dp(this, 5), Estilo.dp(this, 12), Estilo.dp(this, 5));
                saltar.setOnClickListener(v -> cerrarIntro(false));
                FrameLayout.LayoutParams lpSaltar = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
                lpSaltar.rightMargin = Estilo.dp(this, 16);
                lpSaltar.bottomMargin = Estilo.dp(this, 14);
                overlayIntro.addView(saltar, lpSaltar);
            }

            raiz.addView(overlayIntro, new FrameLayout.LayoutParams(-1, -1));
            handler.postDelayed(introTimeout, 18000L);

            tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    try {
                        introPlayer = new MediaPlayer();
                        introPlayer.setSurface(new Surface(st));
                        introPlayer.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                        afd.close();
                        introPlayer.setOnCompletionListener(mp -> cerrarIntro(false));
                        introPlayer.setOnErrorListener((mp, what, extra) -> { cerrarIntro(false); return true; });
                        introPlayer.setOnPreparedListener(MediaPlayer::start);
                        introPlayer.prepareAsync();
                    } catch (Throwable t) {
                        cerrarIntro(false);
                    }
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
            });
        } catch (Throwable t) {
            introActiva = false;
        }
    }

    private void cerrarIntro(boolean destruyendo) {
        handler.removeCallbacks(introTimeout);
        if (introPlayer != null) {
            try { introPlayer.stop(); } catch (Throwable ignored) {}
            try { introPlayer.release(); } catch (Throwable ignored) {}
            introPlayer = null;
        }
        if (overlayIntro != null) {
            raiz.removeView(overlayIntro);
            overlayIntro = null;
        }
        if (introActiva) {
            introActiva = false;
            Ajustes.setIntroVista(this, true);
            if (!destruyendo && actividadVisible) {
                MusicaLanzador.entrar(this);
                if (botones[ultimo] != null) botones[ultimo].requestFocus();
            }
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event == null) return super.dispatchKeyEvent(null);
        int kc = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean primer = event.getRepeatCount() == 0;

        if (recargandoRanura) return true;
        if (introActiva) {
            if (down && primer && introSaltable
                    && (kc == KeyEvent.KEYCODE_BUTTON_B || Ajustes.esBotonCancelar(this, kc) || kc == KeyEvent.KEYCODE_BACK)) {
                cerrarIntro(false);
            }
            return true;
        }
        if (overlaySalir != null && overlaySalir.getVisibility() == View.VISIBLE) {
            if (kc == KeyEvent.KEYCODE_BACK || Ajustes.esBotonCancelar(this, kc)) {
                if (down && primer) cerrarDialogoSalir();
                return true;
            }
            if (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT
                    || kc == KeyEvent.KEYCODE_A || kc == KeyEvent.KEYCODE_D) {
                if (down) {
                    salirIndice = (salirIndice == 0) ? 1 : 0;
                    enfocarSalir();
                }
                return true;
            }
            if (Ajustes.esBotonConfirmar(this, kc)) {
                if (down && primer) {
                    if (salirIndice == 1) btnSalirSi.performClick();
                    else cerrarDialogoSalir();
                }
                return true;
            }
            return true;
        }
        if (kc == KeyEvent.KEYCODE_BACK || Ajustes.esBotonCancelar(this, kc)) {
            if (down && primer) mostrarDialogoSalir();
            return true;
        }
        if (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_A) {
            if (down) {
                ultimo = (ultimo + ICONOS.length - 1) % ICONOS.length;
                botones[ultimo].requestFocus();
                actualizarSeleccion();
            }
            return true;
        }
        if (kc == KeyEvent.KEYCODE_DPAD_RIGHT || kc == KeyEvent.KEYCODE_D) {
            if (down) {
                ultimo = (ultimo + 1) % ICONOS.length;
                botones[ultimo].requestFocus();
                actualizarSeleccion();
            }
            return true;
        }
        if (Ajustes.esBotonConfirmar(this, kc) || kc == KeyEvent.KEYCODE_BUTTON_START) {
            if (down && primer) pulsar(ultimo);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private long ultimoStickMs;
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event != null && !introActiva) {
            int src = event.getSource();
            boolean esMando = (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    || (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
            if (esMando) {
                float hx = event.getAxisValue(MotionEvent.AXIS_HAT_X);
                float lx = event.getAxisValue(MotionEvent.AXIS_X);
                float x = Math.abs(hx) > Math.abs(lx) ? hx : lx;
                long now = android.os.SystemClock.uptimeMillis();
                if (Math.abs(x) > 0.55f && now - ultimoStickMs >= 200L) {
                    ultimoStickMs = now;
                    if (overlaySalir != null && overlaySalir.getVisibility() == View.VISIBLE) {
                        salirIndice = (salirIndice == 0) ? 1 : 0;
                        enfocarSalir();
                    } else {
                        ultimo = (ultimo + (x > 0 ? 1 : ICONOS.length - 1)) % ICONOS.length;
                        botones[ultimo].requestFocus();
                        actualizarSeleccion();
                    }
                } else if (Math.abs(x) < 0.25f) {
                    ultimoStickMs = 0L;
                }
                return true;
            }
        }
        return super.dispatchGenericMotionEvent(event);
    }
}
