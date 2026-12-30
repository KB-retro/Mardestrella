package es.kbretro.mardestrella;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.unity3d.player.IUnityPlayerLifecycleEvents;
import com.unity3d.player.UnityPlayer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/** Activity de juego: aloja UnityPlayer directamente (evita wrappers Dex2C/APKVision), carga libmardestrella.so y muestra el Menú Rápido. */
public class JuegoActivity extends Activity implements IUnityPlayerLifecycleEvents {
    private static final String[] SECCIONES = { "Juego", "Sistema", "Imagen", "Controles" };

    protected UnityPlayer mUnityPlayer;

    private FrameLayout overlayMenu;
    private LinearLayout pestanasMenu, filasMenu;
    private Estilo.SmoothScrollView scrollMenu;
    private View btnVolverMenu;
    private TextView btnAjustesFlotante, txtFps, avisoMenu, ayudaMenu;

    private int seccionMenu = 0;
    private int filaIndice = 0;
    private boolean menuAbierto = false;
    private long ultimoAccionMs = 0L;
    private long ultimoStickMs = 0L;

    // Contador FPS (Choreographer)
    private int frames = 0;
    private long lastFpsNs = 0L;
    private boolean fpsLoopActivo = false;
    private final Choreographer.FrameCallback fpsCb = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!fpsLoopActivo) return;
            frames++;
            if (lastFpsNs == 0L) lastFpsNs = frameTimeNanos;
            long diff = frameTimeNanos - lastFpsNs;
            if (diff >= 500_000_000L) {
                float fps = frames * 1_000_000_000f / diff;
                frames = 0;
                lastFpsNs = frameTimeNanos;
                if (txtFps != null) {
                    txtFps.setText(Math.round(fps) + " FPS");
                }
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable ocultarAviso = () -> {
        if (avisoMenu != null) {
            avisoMenu.animate().alpha(0f).setDuration(200)
                    .withEndAction(() -> avisoMenu.setVisibility(View.GONE)).start();
        }
    };

    interface Valor { int leer(); void poner(int v); }

    protected String updateUnityCommandLineArguments(String cmdLine) {
        return cmdLine;
    }

    private void registrarError(String stage, Throwable t) {
        try {
            File out = new File(Ajustes.carpetaDatos(this), "mardestrella_last_error.txt");
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("[" + stage + "] Mardestrella v" + Ajustes.VERSION);
            if (t != null) t.printStackTrace(pw);
            pw.flush();
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(sw.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
    }

    private void mostrarPantallaError(String stage, Throwable t) {
        registrarError(stage, t);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Estilo.FONDO);
        root.setPadding(Estilo.dp(this, 28), Estilo.dp(this, 24), Estilo.dp(this, 28), Estilo.dp(this, 24));

        TextView title = Estilo.texto(this, "No se pudo iniciar el juego", 18, Estilo.AMBAR, true);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        StringWriter sw = new StringWriter();
        sw.append("Fase: ").append(stage).append('\n');
        if (t != null) {
            sw.append(t.getClass().getName());
            if (t.getMessage() != null) sw.append(": ").append(t.getMessage());
            sw.append('\n').append('\n');
            t.printStackTrace(new PrintWriter(sw));
        }
        ScrollView sv = new ScrollView(this);
        TextView msg = Estilo.texto(this, sw.toString(), 11f, Estilo.TEXTO, false);
        msg.setPadding(Estilo.dp(this, 12), Estilo.dp(this, 10), Estilo.dp(this, 12), Estilo.dp(this, 10));
        msg.setBackground(Estilo.redondeado(Color.argb(180, 14, 22, 42), Estilo.dp(this, 8), Estilo.CIAN, 1));
        sv.addView(msg);
        LinearLayout.LayoutParams lps = new LinearLayout.LayoutParams(-1, 0, 1f);
        lps.topMargin = Estilo.dp(this, 12);
        lps.bottomMargin = Estilo.dp(this, 12);
        root.addView(sv, lps);

        Button back = Estilo.boton(this, Idioma.t(this, "⌂  Volver al Launcher"), true);
        back.setOnClickListener(v -> {
            Intent i = new Intent(this, LanzadorActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra("desde_juego", true);
            startActivity(i);
            finish();
        });
        root.addView(back, new LinearLayout.LayoutParams(-2, -2));
        setContentView(root);
        Estilo.pantallaCompleta(this);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);

        Ajustes.sincronizarIni(this);
        try {
            MardestrellaBridge.init(this);
        } catch (Throwable t) {
            registrarError("MardestrellaBridge.init", t);
        }

        try {
            Intent intent = getIntent();
            if (intent != null) {
                String cmdLine = updateUnityCommandLineArguments(intent.getStringExtra("unity"));
                intent.putExtra("unity", cmdLine);
            }
            mUnityPlayer = new UnityPlayer(this, this);
            setContentView(mUnityPlayer);
            mUnityPlayer.requestFocus();
        } catch (Throwable t) {
            mostrarPantallaError("UnityPlayer.<init>", t);
            return;
        }

        Estilo.pantallaCompleta(this);
        construirOverlays();
        actualizarHudAuxiliar();
    }

    @Override public void onUnityPlayerUnloaded() {
        moveTaskToBack(true);
    }

    @Override public void onUnityPlayerQuitted() {
        finish();
    }

    @Override protected void onNewIntent(Intent intent) {
        setIntent(intent);
        if (mUnityPlayer != null) mUnityPlayer.newIntent(intent);
    }

    @Override protected void onDestroy() {
        fpsLoopActivo = false;
        if (mUnityPlayer != null) mUnityPlayer.destroy();
        super.onDestroy();
    }

    @Override protected void onStop() {
        super.onStop();
        if (mUnityPlayer != null) mUnityPlayer.onStop();
    }

    @Override protected void onStart() {
        super.onStart();
        if (mUnityPlayer != null) mUnityPlayer.onStart();
    }

    @Override protected void onPause() {
        fpsLoopActivo = false;
        super.onPause();
        if (mUnityPlayer != null) mUnityPlayer.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        Estilo.pantallaCompleta(this);
        if (mUnityPlayer != null) mUnityPlayer.onResume();
        MardestrellaBridge.apply(this);
        actualizarHudAuxiliar();
        if (menuAbierto && mUnityPlayer != null) {
            mUnityPlayer.pause();
        }
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        if (mUnityPlayer != null) mUnityPlayer.lowMemory();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == TRIM_MEMORY_RUNNING_CRITICAL && mUnityPlayer != null) {
            mUnityPlayer.lowMemory();
        }
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mUnityPlayer != null) mUnityPlayer.configurationChanged(newConfig);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) Estilo.pantallaCompleta(this);
        if (mUnityPlayer != null) mUnityPlayer.windowFocusChanged(hasFocus);
    }

    private void construirOverlays() {
        // Contador FPS arriba-izquierda
        txtFps = Estilo.texto(this, "60 FPS", 11.5f, Estilo.AMBAR, true);
        txtFps.setBackground(Estilo.redondeado(Color.argb(175, 10, 15, 30), Estilo.dp(this, 6), Estilo.AMBAR, 1));
        txtFps.setPadding(Estilo.dp(this, 8), Estilo.dp(this, 3), Estilo.dp(this, 8), Estilo.dp(this, 3));
        FrameLayout.LayoutParams lpFps = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lpFps.topMargin = Estilo.dp(this, 10);
        lpFps.leftMargin = Estilo.dp(this, 12);
        addContentView(txtFps, lpFps);

        // Botón táctil discreto ⚙ arriba-derecha (se oculta si touchMode == Desactivados)
        btnAjustesFlotante = Estilo.texto(this, "⚙", 18, Estilo.AMBAR, true);
        btnAjustesFlotante.setGravity(Gravity.CENTER);
        btnAjustesFlotante.setBackground(Estilo.redondeado(Color.argb(145, 12, 19, 38), Estilo.dp(this, 18), Color.argb(190, 242, 193, 90), Estilo.dp(this, 1.5f)));
        btnAjustesFlotante.setOnClickListener(v -> toggleMenu());
        int szBtn = Estilo.dp(this, 36);
        FrameLayout.LayoutParams lpGear = new FrameLayout.LayoutParams(szBtn, szBtn, Gravity.TOP | Gravity.END);
        lpGear.topMargin = Estilo.dp(this, 10);
        lpGear.rightMargin = Estilo.dp(this, 12);
        addContentView(btnAjustesFlotante, lpGear);

        // Overlay Menú Rápido
        overlayMenu = new FrameLayout(this);
        overlayMenu.setBackgroundColor(Color.argb(190, 6, 10, 22));
        overlayMenu.setVisibility(View.GONE);
        overlayMenu.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Estilo.panel(this));
        card.setPadding(Estilo.dp(this, 24), Estilo.dp(this, 20), Estilo.dp(this, 24), Estilo.dp(this, 18));

        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        btnVolverMenu = Estilo.botonVolver(this, this::toggleMenu);
        LinearLayout.LayoutParams lpBack = new LinearLayout.LayoutParams(Estilo.dp(this, 42), Estilo.dp(this, 34));
        lpBack.rightMargin = Estilo.dp(this, 6);
        cab.addView(btnVolverMenu, lpBack);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hsv.setFillViewport(true);
        hsv.setFocusable(false);
        pestanasMenu = new LinearLayout(this);
        pestanasMenu.setGravity(Gravity.CENTER_HORIZONTAL);
        pestanasMenu.setPadding(0, Estilo.dp(this, 2), 0, Estilo.dp(this, 4));
        hsv.addView(pestanasMenu, new FrameLayout.LayoutParams(-2, -2));
        cab.addView(hsv, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(cab, new LinearLayout.LayoutParams(-1, -2));

        scrollMenu = new Estilo.SmoothScrollView(this);
        filasMenu = new LinearLayout(this);
        filasMenu.setOrientation(LinearLayout.VERTICAL);
        filasMenu.setPadding(Estilo.dp(this, 6), Estilo.dp(this, 4), Estilo.dp(this, 6), Estilo.dp(this, 4));
        scrollMenu.addView(filasMenu);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        slp.topMargin = Estilo.dp(this, 6);
        slp.bottomMargin = Estilo.dp(this, 6);
        card.addView(scrollMenu, slp);

        avisoMenu = Estilo.avisoBanner(this, "");
        avisoMenu.setVisibility(View.GONE);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.bottomMargin = Estilo.dp(this, 6);
        card.addView(avisoMenu, alp);

        ayudaMenu = Estilo.texto(this, Idioma.t(this, "Ⓐ / ◀ ▶ cambiar  ·  L1 / R1 sección  ·  Ⓑ volver"), 11, Estilo.TEXTO, false);
        ayudaMenu.setGravity(Gravity.CENTER);
        ayudaMenu.setBackground(Estilo.barra(this));
        ayudaMenu.setPadding(Estilo.dp(this, 16), Estilo.dp(this, 6), Estilo.dp(this, 16), Estilo.dp(this, 6));
        card.addView(ayudaMenu, new LinearLayout.LayoutParams(-1, -2));

        int[] tam = Estilo.tamanoPanel(this, true);
        overlayMenu.addView(card, new FrameLayout.LayoutParams(tam[0], tam[1], Gravity.CENTER));
        addContentView(overlayMenu, new ViewGroup.LayoutParams(-1, -1));
    }

    private void actualizarHudAuxiliar() {
        boolean verFps = Ajustes.fpsCounter(this);
        if (txtFps != null) {
            txtFps.setVisibility(verFps ? View.VISIBLE : View.GONE);
            if (verFps && !fpsLoopActivo) {
                fpsLoopActivo = true;
                frames = 0;
                lastFpsNs = 0L;
                Choreographer.getInstance().postFrameCallback(fpsCb);
            } else if (!verFps) {
                fpsLoopActivo = false;
            }
        }
        if (btnAjustesFlotante != null) {
            btnAjustesFlotante.setVisibility(Ajustes.touchMode(this) == 2 ? View.GONE : View.VISIBLE);
        }
        if (btnVolverMenu != null) {
            btnVolverMenu.setVisibility(Estilo.mostrarVolverTactil(this) ? View.VISIBLE : View.GONE);
        }
    }

    private void toggleMenu() {
        if (menuAbierto) cerrarMenu();
        else abrirMenu();
    }

    private void abrirMenu() {
        menuAbierto = true;
        seccionMenu = 0;
        filaIndice = 0;
        pintarSeccionMenu();
        if (overlayMenu != null) {
            overlayMenu.setVisibility(View.VISIBLE);
            overlayMenu.bringToFront();
        }
        if (mUnityPlayer != null) mUnityPlayer.pause();
    }

    private void cerrarMenu() {
        menuAbierto = false;
        if (overlayMenu != null) overlayMenu.setVisibility(View.GONE);
        if (mUnityPlayer != null) mUnityPlayer.resume();
        Estilo.pantallaCompleta(this);
        MardestrellaBridge.apply(this);
        actualizarHudAuxiliar();
    }

    private void aplicarLive() {
        MardestrellaBridge.apply(this);
        actualizarHudAuxiliar();
    }

    private void mostrarAvisoMenu(String msg) {
        if (avisoMenu == null) return;
        uiHandler.removeCallbacks(ocultarAviso);
        avisoMenu.setText(msg);
        avisoMenu.animate().cancel();
        avisoMenu.setAlpha(0f);
        avisoMenu.setVisibility(View.VISIBLE);
        avisoMenu.animate().alpha(1f).setDuration(180).start();
        uiHandler.postDelayed(ocultarAviso, 4000L);
    }

    private void pintarSeccionMenu() {
        if (pestanasMenu == null || filasMenu == null) return;
        scrollMenu.cancelarAnim();
        scrollMenu.scrollTo(0, 0);
        ayudaMenu.setText(Idioma.t(this, "Ⓐ / ◀ ▶ cambiar  ·  L1 / R1 sección  ·  Ⓑ volver"));

        boolean es43 = Estilo.esPantallaCuadrada(this);
        pestanasMenu.removeAllViews();
        for (int i = 0; i < SECCIONES.length; i++) {
            final int n = i;
            TextView t = Estilo.texto(this, Idioma.t(this, SECCIONES[i]), es43 ? 11.4f : 12.8f,
                    i == seccionMenu ? Estilo.AMBAR : Estilo.TENUE, true);
            t.setShadowLayer(4, 0, 1, Color.argb(200, 0, 0, 0));
            t.setPadding(Estilo.dp(this, es43 ? 8 : 14), Estilo.dp(this, 7), Estilo.dp(this, es43 ? 8 : 14), Estilo.dp(this, 7));
            t.setBackground(Estilo.pestana(this, i == seccionMenu));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
            tp.setMargins(Estilo.dp(this, 2), 0, Estilo.dp(this, 2), 0);
            t.setOnClickListener(v -> { seccionMenu = n; filaIndice = 0; pintarSeccionMenu(); });
            pestanasMenu.addView(t, tp);
        }

        filasMenu.removeAllViews();
        final Context c = this;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels);
        int sh = Math.min(dm.widthPixels, dm.heightPixels);

        switch (seccionMenu) {
            case 0: // Juego
                botonAccion(Idioma.t(c, "▶  Reanudar partida"), true, this::cerrarMenu);
                botonAccion(Idioma.t(c, "⌂  Volver al Launcher"), false, () -> {
                    if (mUnityPlayer != null) try { mUnityPlayer.pause(); } catch (Throwable ignored) {}
                    Intent i = new Intent(this, LanzadorActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    i.putExtra("desde_juego", true);
                    startActivity(i);
                    finish();
                });
                botonAccion(Idioma.t(c, "✕  Salir del juego"), false, () -> {
                    finishAffinity();
                    System.exit(0);
                });
                notaMenu(MardestrellaBridge.status());
                break;

            case 1: // Sistema
                filaOpcion(Idioma.t(c, "Idioma"), Idioma.opciones(c), new Valor() {
                    public int leer() { return Ajustes.language(c); }
                    public void poner(int v) { Ajustes.setLanguage(c, v); pintarSeccionMenu(); }
                });
                filaOpcion(Idioma.t(c, "Contador de FPS"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.fpsCounter(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setFpsCounter(c, v == 1); aplicarLive(); }
                });
                break;

            case 2: // Imagen
                final TextView[] prev = new TextView[1];
                filaOpcion(Idioma.t(c, "Relación de aspecto"),
                        Idioma.ta(c, "Auto (Pantalla)", "4:3 Real", "16:9", "16:10", "3:2"),
                        new Valor() {
                            public int leer() { return Ajustes.aspectMode(c); }
                            public void poner(int v) {
                                Ajustes.setAspectMode(c, v);
                                aplicarLive();
                                if (prev[0] != null) prev[0].setText(Ajustes.resumenResolucion(c, sw, sh));
                            }
                        });
                filaOpcion(Idioma.t(c, "Zoom / FOV"), Ajustes.FOV_LABELS, new Valor() {
                    public int leer() { return Ajustes.fovIndex(c); }
                    public void poner(int v) {
                        Ajustes.setFovIndex(c, v);
                        aplicarLive();
                        if (prev[0] != null) prev[0].setText(Ajustes.resumenResolucion(c, sw, sh));
                    }
                });
                filaOpcion(Idioma.t(c, "Barras de cinemática"), Idioma.ta(c, "Mostrar", "Ocultar"), new Valor() {
                    public int leer() { return Ajustes.hideCutsceneBars(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setHideCutsceneBars(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Ignorar Safe Area"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.ignoreSafeArea(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setIgnoreSafeArea(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Escalado Pixel-Perfect"), Idioma.ta(c, "Nítido", "Estirar"), new Valor() {
                    public int leer() { return Ajustes.pixelStretch(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setPixelStretch(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Frecuencia objetivo"), new String[] { "30 FPS", "60 FPS", "120 FPS" }, new Valor() {
                    public int leer() {
                        int cur = Ajustes.targetFps(c);
                        return cur == 30 ? 0 : (cur == 120 ? 2 : 1);
                    }
                    public void poner(int v) { Ajustes.setTargetFps(c, Ajustes.FPS_VALS[v]); aplicarLive(); }
                });
                prev[0] = notaMenu(Ajustes.resumenResolucion(c, sw, sh));
                break;

            default: // Controles
                filaOpcion(Idioma.t(c, "Controles táctiles"), Idioma.ta(c, "Auto", "Siempre", "Desactivados"), new Valor() {
                    public int leer() { return Ajustes.touchMode(c); }
                    public void poner(int v) { Ajustes.setTouchMode(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Vibración"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.vibracion(c) ? 1 : 0; }
                    public void poner(int v) {
                        Ajustes.setVibracion(c, v == 1);
                        if (v == 1) probarVibracion(c);
                    }
                });
                botonAccion(Idioma.t(c, "📳  Probar vibración"), false, () -> {
                    probarVibracion(c);
                    mostrarAvisoMenu(diagnosticarVibracion(c));
                });
                notaMenu(diagnosticarVibracion(c));
                break;
        }

        enfocarFilaActual();
    }

    private void enfocarFilaActual() {
        int focusables = 0;
        View chosen = null;
        for (int i = 0; i < filasMenu.getChildCount(); i++) {
            View ch = filasMenu.getChildAt(i);
            if (!ch.isFocusable()) continue;
            if (focusables == filaIndice) chosen = ch;
            focusables++;
        }
        if (chosen == null && focusables > 0) {
            filaIndice = 0;
            for (int i = 0; i < filasMenu.getChildCount(); i++) {
                View ch = filasMenu.getChildAt(i);
                if (ch.isFocusable()) { chosen = ch; break; }
            }
        }
        if (chosen != null) {
            chosen.requestFocus();
            scrollMenu.centrarSuave(chosen);
        }
    }

    private void filaOpcion(String label, String[] opciones, Valor val) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Estilo.fila(this));
        row.setPadding(Estilo.dp(this, 16), Estilo.dp(this, 9), Estilo.dp(this, 16), Estilo.dp(this, 9));

        row.addView(Estilo.texto(this, label, 13f, Estilo.TEXTO, true), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView tvVal = Estilo.texto(this, "", 12.5f, Estilo.AMBAR, true);
        Runnable ref = () -> {
            int cur = Math.max(0, Math.min(opciones.length - 1, val.leer()));
            tvVal.setText("◀  " + opciones[cur] + "  ▶");
        };
        ref.run();
        row.addView(tvVal, new LinearLayout.LayoutParams(-2, -2));

        row.setOnClickListener(v -> { val.poner((val.leer() + 1) % opciones.length); ref.run(); });
        row.setOnKeyListener((v, kc, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (kc == KeyEvent.KEYCODE_DPAD_RIGHT) { val.poner((val.leer() + 1) % opciones.length); ref.run(); return true; }
            if (kc == KeyEvent.KEYCODE_DPAD_LEFT) { val.poner((val.leer() + opciones.length - 1) % opciones.length); ref.run(); return true; }
            if (kc == KeyEvent.KEYCODE_BUTTON_A || kc == KeyEvent.KEYCODE_ENTER) { val.poner((val.leer() + 1) % opciones.length); ref.run(); return true; }
            return false;
        });
        Estilo.foco(row, 8, () -> scrollMenu.centrarSuave(row));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 4);
        lp.bottomMargin = Estilo.dp(this, 4);
        filasMenu.addView(row, lp);
    }

    private void botonAccion(String label, boolean acento, Runnable accion) {
        Button b = Estilo.boton(this, label, acento);
        b.setOnClickListener(v -> accion.run());
        Estilo.foco(b, 8, () -> scrollMenu.centrarSuave(b));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 5);
        lp.bottomMargin = Estilo.dp(this, 5);
        filasMenu.addView(b, lp);
    }

    private TextView notaMenu(String msg) {
        TextView t = Estilo.texto(this, msg, 11f, Estilo.TENUE, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Estilo.dp(this, 8), Estilo.dp(this, 5), Estilo.dp(this, 8), Estilo.dp(this, 2));
        filasMenu.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event == null) return super.dispatchKeyEvent(null);
        int kc = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean primerPulso = event.getRepeatCount() == 0;

        if (down && primerPulso && (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_BUTTON_MODE)) {
            toggleMenu();
            return true;
        }
        if (menuAbierto) {
            if (down) {
                long now = SystemClock.uptimeMillis();
                if (kc == KeyEvent.KEYCODE_BUTTON_R1 || kc == KeyEvent.KEYCODE_BUTTON_L1) {
                    if (primerPulso && now - ultimoAccionMs >= 90L) {
                        ultimoAccionMs = now;
                        int delta = (kc == KeyEvent.KEYCODE_BUTTON_R1) ? 1 : (SECCIONES.length - 1);
                        seccionMenu = (seccionMenu + delta) % SECCIONES.length;
                        filaIndice = 0;
                        pintarSeccionMenu();
                    }
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_BUTTON_B) {
                    if (primerPulso) cerrarMenu();
                    return true;
                }
            }
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_MULTIPLE && mUnityPlayer != null) {
            return mUnityPlayer.injectEvent(event);
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (!menuAbierto && mUnityPlayer != null) return mUnityPlayer.onKeyUp(keyCode, event);
        return super.onKeyUp(keyCode, event);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!menuAbierto && mUnityPlayer != null) return mUnityPlayer.onKeyDown(keyCode, event);
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!menuAbierto && mUnityPlayer != null) return mUnityPlayer.onTouchEvent(event);
        return super.onTouchEvent(event);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (menuAbierto && (event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            float y = Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_Y)) > 0.5f
                    ? event.getAxisValue(MotionEvent.AXIS_HAT_Y) : event.getAxisValue(MotionEvent.AXIS_Y);
            long now = SystemClock.uptimeMillis();
            if (Math.abs(y) > 0.6f && now - ultimoStickMs > 180L) {
                ultimoStickMs = now;
                int count = 0;
                for (int i = 0; i < filasMenu.getChildCount(); i++) if (filasMenu.getChildAt(i).isFocusable()) count++;
                if (count > 0) {
                    filaIndice = (filaIndice + (y > 0 ? 1 : count - 1)) % count;
                    enfocarFilaActual();
                }
            }
            return true;
        }
        if (!menuAbierto && mUnityPlayer != null) return mUnityPlayer.onGenericMotionEvent(event);
        return super.onGenericMotionEvent(event);
    }

    // ---- Vibración (portado de País Coronario) ----
    static void probarVibracion(Context ctx) {
        if (ctx == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) {
                    Vibrator v = vm.getDefaultVibrator();
                    if (v != null && v.hasVibrator()) {
                        v.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE));
                        return;
                    }
                }
            }
            @SuppressWarnings("deprecation")
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    v.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    v.vibrate(180);
                }
            }
        } catch (Throwable ignored) {}
    }

    static String diagnosticarVibracion(Context ctx) {
        int mandosMotor = 0;
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                int src = d.getSources();
                if ((src & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
                        && (src & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) continue;
                if (Build.VERSION.SDK_INT >= 31) {
                    VibratorManager vm = d.getVibratorManager();
                    if (vm != null && (vm.getVibratorIds().length > 0 || vm.getDefaultVibrator().hasVibrator())) {
                        mandosMotor++;
                    }
                } else {
                    @SuppressWarnings("deprecation")
                    Vibrator dv = d.getVibrator();
                    if (dv != null && dv.hasVibrator()) mandosMotor++;
                }
            }
        } catch (Throwable ignored) {}
        boolean sisOk = false;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                sisOk = vm != null && vm.getDefaultVibrator().hasVibrator();
            } else {
                @SuppressWarnings("deprecation")
                Vibrator sv = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                sisOk = sv != null && sv.hasVibrator();
            }
        } catch (Throwable ignored) {}
        return "Motor consola: " + (sisOk ? "OK" : "No") + " · Mando con motor: " + mandosMotor;
    }
}
