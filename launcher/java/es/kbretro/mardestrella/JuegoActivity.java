package es.kbretro.mardestrella;

import android.app.Activity;
import android.app.AlertDialog;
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
import java.util.ArrayList;
import java.util.List;

/** Activity de juego: aloja UnityPlayer directamente, carga libmardestrella.so, filtros visuales y Menú Rápido. */
public class JuegoActivity extends Activity implements IUnityPlayerLifecycleEvents {
    private static final String[] SECCIONES = { "Juego", "Sistema", "Imagen", "Controles" };

    private static final class MenuItem {
        final View view;
        final Runnable onActivate;
        final Runnable onPrev;
        final Runnable onNext;
        MenuItem(View view, Runnable onActivate, Runnable onPrev, Runnable onNext) {
            this.view = view;
            this.onActivate = onActivate;
            this.onPrev = onPrev;
            this.onNext = onNext;
        }
    }

    protected UnityPlayer mUnityPlayer;

    private FiltroOverlayView filtroOverlay;
    private FrameLayout overlayMenu;
    private LinearLayout pestanasMenu, filasMenu;
    private Estilo.SmoothScrollView scrollMenu;
    private View btnVolverMenu;
    private TextView btnAjustesFlotante, txtFps, avisoMenu, ayudaMenu;

    private final List<MenuItem> itemsMenu = new ArrayList<>();
    private int seccionMenu = 0;
    private int filaIndice = 0;
    private boolean menuAbierto = false;
    private boolean bridgeIniciado = false;
    private Object backCallbackToken = null;
    private Thread.UncaughtExceptionHandler handlerPropio = null;
    private long ultimoToggleMenuMs = 0L;
    private long ultimoAccionMs = 0L;
    private long ultimoMovKeyMs = 0L;
    private long ultimoStickMs = 0L;
    private long ultimoStickHMs = 0L;
    private boolean selectPulsado = false;
    private boolean startPulsado = false;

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
    private final Runnable iniciarBridgeDiferido = () -> {
        if (bridgeIniciado || isFinishing() || isDestroyed() || Ajustes.safeMode(this)) return;
        bridgeIniciado = true;
        Ajustes.anotarTrace(this, "11: MardestrellaBridge.init (delayed)");
        try {
            MardestrellaBridge.init(this);
        } catch (Throwable t) {
            registrarError("MardestrellaBridge.init", t);
        }
    };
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

    private void instalarCrashHandlerJava() {
        final Thread.UncaughtExceptionHandler cur = Thread.getDefaultUncaughtExceptionHandler();
        if (handlerPropio != null && cur == handlerPropio) return;
        final Thread.UncaughtExceptionHandler prev = cur;
        handlerPropio = (thread, throwable) -> {
            registrarError("uncaught:" + (thread != null ? thread.getName() : "?"), throwable);
            Ajustes.anotarTrace(this, "JAVA_UNCAUGHT: " + (throwable != null ? throwable.getClass().getSimpleName() : "?"));
            if (prev != null) prev.uncaughtException(thread, throwable);
        };
        Thread.setDefaultUncaughtExceptionHandler(handlerPropio);
    }

    private void registrarError(String stage, Throwable t) {
        try {
            File out = Ajustes.archivoError(this);
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("[" + stage + "] Mardestrella v" + Ajustes.VERSION);
            if (t != null) t.printStackTrace(pw);
            pw.flush();
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(sw.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
                fos.getFD().sync();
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
            Ajustes.anotarTrace(this, "CLEAN_EXIT: error screen back");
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
        Ajustes.migrarVersion(this);
        Ajustes.anotarTrace(this, "01: JuegoActivity.onCreate enter safeMode=" + Ajustes.safeMode(this));
        instalarCrashHandlerJava();
        Ajustes.sincronizarIni(this);

        try {
            Intent intent = getIntent();
            if (intent != null) {
                String cmdLine = updateUnityCommandLineArguments(intent.getStringExtra("unity"));
                intent.putExtra("unity", cmdLine);
            }
            Ajustes.anotarTrace(this, "02: before new UnityPlayer");
            mUnityPlayer = new UnityPlayer(this, this);
            Ajustes.anotarTrace(this, "03: after new UnityPlayer");
            // UnityPlayer.<clinit> instala com.unity3d.player.g0 como handler; re-encadenamos el nuestro encima
            instalarCrashHandlerJava();
            setContentView(mUnityPlayer);
            mUnityPlayer.requestFocus();
            // PRIORITY_OVERLAY para interceptar Atrás/Back por encima del callback de UnityPlayer en Android 14+
            backCallbackToken = Estilo.registrarBack(this, this::toggleMenu);
            Ajustes.anotarTrace(this, "04: after setContentView + requestFocus");
        } catch (Throwable t) {
            mostrarPantallaError("UnityPlayer.<init>", t);
            return;
        }

        try {
            Estilo.pantallaCompleta(this);
            construirOverlays();
            actualizarHudAuxiliar();
            Ajustes.anotarTrace(this, "05: after construirOverlays");
        } catch (Throwable t) {
            registrarError("construirOverlays", t);
        }
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        toggleMenu();
    }

    @Override public void onUnityPlayerUnloaded() {
        Ajustes.anotarTrace(this, "EVENT: onUnityPlayerUnloaded");
        moveTaskToBack(true);
    }

    @Override public void onUnityPlayerQuitted() {
        Ajustes.anotarTrace(this, "EVENT: onUnityPlayerQuitted");
        finish();
    }

    @Override protected void onNewIntent(Intent intent) {
        setIntent(intent);
        try {
            if (mUnityPlayer != null) mUnityPlayer.newIntent(intent);
        } catch (Throwable t) {
            registrarError("onNewIntent", t);
        }
    }

    @Override protected void onDestroy() {
        fpsLoopActivo = false;
        uiHandler.removeCallbacks(iniciarBridgeDiferido);
        Estilo.desregistrarBack(this, backCallbackToken);
        backCallbackToken = null;
        if (filtroOverlay != null) filtroOverlay.detener();
        try {
            if (mUnityPlayer != null) mUnityPlayer.destroy();
        } catch (Throwable t) {
            registrarError("onDestroy", t);
        }
        super.onDestroy();
    }

    @Override protected void onStop() {
        super.onStop();
        try {
            if (mUnityPlayer != null) mUnityPlayer.onStop();
        } catch (Throwable t) {
            registrarError("onStop", t);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        Ajustes.anotarTrace(this, "06: onStart enter");
        try {
            if (mUnityPlayer != null) mUnityPlayer.onStart();
            Ajustes.anotarTrace(this, "07: onStart done");
        } catch (Throwable t) {
            registrarError("onStart", t);
        }
    }

    @Override protected void onPause() {
        fpsLoopActivo = false;
        if (filtroOverlay != null) filtroOverlay.detener();
        super.onPause();
        try {
            if (mUnityPlayer != null) mUnityPlayer.onPause();
        } catch (Throwable t) {
            registrarError("onPause", t);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        Ajustes.anotarTrace(this, "08: onResume enter");
        try {
            Estilo.pantallaCompleta(this);
            if (mUnityPlayer != null) mUnityPlayer.onResume();
            if (bridgeIniciado && !Ajustes.safeMode(this)) MardestrellaBridge.apply(this);
            actualizarHudAuxiliar();
            if (menuAbierto && mUnityPlayer != null) {
                mUnityPlayer.pause();
            }
            Ajustes.anotarTrace(this, "09: onResume done");
            if (!bridgeIniciado && !Ajustes.safeMode(this)) {
                uiHandler.removeCallbacks(iniciarBridgeDiferido);
                uiHandler.postDelayed(iniciarBridgeDiferido, 2500L);
            }
        } catch (Throwable t) {
            registrarError("onResume", t);
        }
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        try {
            if (mUnityPlayer != null) mUnityPlayer.lowMemory();
        } catch (Throwable t) {
            registrarError("onLowMemory", t);
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        try {
            if (level == TRIM_MEMORY_RUNNING_CRITICAL && mUnityPlayer != null) {
                mUnityPlayer.lowMemory();
            }
        } catch (Throwable t) {
            registrarError("onTrimMemory", t);
        }
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        try {
            if (mUnityPlayer != null) mUnityPlayer.configurationChanged(newConfig);
        } catch (Throwable t) {
            registrarError("onConfigurationChanged", t);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        try {
            if (hasFocus) {
                Estilo.pantallaCompleta(this);
                Ajustes.anotarTrace(this, "10: onWindowFocusChanged(true)");
            }
            if (mUnityPlayer != null) mUnityPlayer.windowFocusChanged(hasFocus);
        } catch (Throwable t) {
            registrarError("onWindowFocusChanged", t);
        }
    }

    private void construirOverlays() {
        // 1. Filtro / shader visual en tiempo real (no interactivo, debajo de HUD y Menú Rápido)
        filtroOverlay = new FiltroOverlayView(this);
        addContentView(filtroOverlay, new ViewGroup.LayoutParams(-1, -1));

        // 2. Contador FPS arriba-izquierda
        txtFps = Estilo.texto(this, "60 FPS", 11.5f, Estilo.AMBAR, true);
        txtFps.setBackground(Estilo.redondeado(Color.argb(175, 10, 15, 30), Estilo.dp(this, 6), Estilo.AMBAR, 1));
        txtFps.setPadding(Estilo.dp(this, 8), Estilo.dp(this, 3), Estilo.dp(this, 8), Estilo.dp(this, 3));
        FrameLayout.LayoutParams lpFps = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lpFps.topMargin = Estilo.dp(this, 10);
        lpFps.leftMargin = Estilo.dp(this, 12);
        addContentView(txtFps, lpFps);

        // 3. Botón táctil discreto ⚙ arriba-derecha (se oculta si touchMode == Desactivados)
        btnAjustesFlotante = Estilo.texto(this, "⚙", 18, Estilo.AMBAR, true);
        btnAjustesFlotante.setGravity(Gravity.CENTER);
        btnAjustesFlotante.setBackground(Estilo.redondeado(Color.argb(145, 12, 19, 38), Estilo.dp(this, 18), Color.argb(190, 242, 193, 90), Estilo.dp(this, 1.5f)));
        btnAjustesFlotante.setOnClickListener(v -> toggleMenu());
        int szBtn = Estilo.dp(this, 36);
        FrameLayout.LayoutParams lpGear = new FrameLayout.LayoutParams(szBtn, szBtn, Gravity.TOP | Gravity.END);
        lpGear.topMargin = Estilo.dp(this, 10);
        lpGear.rightMargin = Estilo.dp(this, 12);
        addContentView(btnAjustesFlotante, lpGear);

        // 4. Overlay Menú Rápido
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

        ayudaMenu = Estilo.texto(this, Ajustes.ayudaOpciones(this), 11, Estilo.TEXTO, false);
        ayudaMenu.setGravity(Gravity.CENTER);
        ayudaMenu.setBackground(Estilo.barra(this));
        ayudaMenu.setPadding(Estilo.dp(this, 16), Estilo.dp(this, 6), Estilo.dp(this, 16), Estilo.dp(this, 6));
        card.addView(ayudaMenu, new LinearLayout.LayoutParams(-1, -2));

        int[] tam = Estilo.tamanoPanel(this, true);
        overlayMenu.addView(card, new FrameLayout.LayoutParams(tam[0], tam[1], Gravity.CENTER));
        addContentView(overlayMenu, new ViewGroup.LayoutParams(-1, -1));
    }

    private void actualizarHudAuxiliar() {
        if (filtroOverlay != null) {
            filtroOverlay.aplicar(this);
        }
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
        long now = SystemClock.uptimeMillis();
        if (now - ultimoToggleMenuMs < 260L) return;
        ultimoToggleMenuMs = now;
        if (menuAbierto) cerrarMenu();
        else abrirMenu();
    }

    private void abrirMenu() {
        menuAbierto = true;
        seccionMenu = 0;
        filaIndice = 0;
        if (mUnityPlayer != null) {
            mUnityPlayer.setFocusable(false);
            mUnityPlayer.setFocusableInTouchMode(false);
        }
        pintarSeccionMenu();
        if (overlayMenu != null) {
            overlayMenu.setVisibility(View.VISIBLE);
            overlayMenu.bringToFront();
        }
        try {
            if (mUnityPlayer != null) mUnityPlayer.pause();
        } catch (Throwable ignored) {}
    }

    private void cerrarMenu() {
        menuAbierto = false;
        if (overlayMenu != null) overlayMenu.setVisibility(View.GONE);
        if (mUnityPlayer != null) {
            mUnityPlayer.setFocusable(true);
            mUnityPlayer.setFocusableInTouchMode(true);
            mUnityPlayer.requestFocus();
        }
        try {
            if (mUnityPlayer != null) mUnityPlayer.resume();
        } catch (Throwable ignored) {}
        Estilo.pantallaCompleta(this);
        aplicarLive();
    }

    private void aplicarLive() {
        try {
            if (!Ajustes.safeMode(this)) MardestrellaBridge.apply(this);
            actualizarHudAuxiliar();
        } catch (Throwable t) {
            registrarError("aplicarLive", t);
        }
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

    private void confirmarRestablecer(boolean todo, Runnable accion, String avisoOk) {
        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(Idioma.t(this, todo ? "¿Restablecer todos los ajustes?" : "¿Restablecer esta sección?"))
                .setMessage(Idioma.t(this, todo
                        ? "Se restaurarán todos los ajustes a sus valores por defecto."
                        : "Se restaurarán los valores por defecto de esta sección."))
                .setNegativeButton(Idioma.t(this, "Cancelar"), null)
                .setPositiveButton(Idioma.t(this, "Restablecer"), (d, w) -> {
                    accion.run();
                    aplicarLive();
                    pintarSeccionMenu();
                    mostrarAvisoMenu(Idioma.t(this, avisoOk));
                })
                .create();
        dlg.setOnDismissListener(d -> Estilo.pantallaCompleta(this));
        dlg.show();
    }

    private void pintarSeccionMenu() {
        if (pestanasMenu == null || filasMenu == null) return;
        scrollMenu.cancelarAnim();
        scrollMenu.scrollTo(0, 0);
        itemsMenu.clear();
        ayudaMenu.setText(Ajustes.ayudaOpciones(this));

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
                    Ajustes.anotarTrace(c, "CLEAN_EXIT: quick menu back");
                    if (mUnityPlayer != null) try { mUnityPlayer.pause(); } catch (Throwable ignored) {}
                    Intent i = new Intent(this, LanzadorActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    i.putExtra("desde_juego", true);
                    startActivity(i);
                    finish();
                });
                botonAccion(Idioma.t(c, "✕  Salir del juego"), false, () -> {
                    Ajustes.anotarTrace(c, "CLEAN_EXIT: quick menu quit");
                    finishAffinity();
                    System.exit(0);
                });
                botonAccion(Idioma.t(c, "↺  Restablecer todos los ajustes"), false, () ->
                        confirmarRestablecer(true, () -> Ajustes.restablecerTodo(c), "Todos los ajustes restablecidos."));
                notaMenu(Ajustes.safeMode(c)
                        ? Idioma.t(c, "Modo seguro activo (sin hooks nativos)")
                        : MardestrellaBridge.status());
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
                filaOpcion(Idioma.t(c, "Modo seguro (sin hooks)"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.safeMode(c) ? 1 : 0; }
                    public void poner(int v) {
                        boolean safe = (v == 1);
                        Ajustes.setSafeMode(c, safe);
                        if (!safe && !bridgeIniciado) {
                            bridgeIniciado = true;
                            try {
                                MardestrellaBridge.init(c);
                            } catch (Throwable t) {
                                registrarError("MardestrellaBridge.init(menu)", t);
                            }
                            mostrarAvisoMenu(Idioma.t(c, "Hooks nativos activados."));
                        } else if (safe) {
                            mostrarAvisoMenu(Idioma.t(c, "Modo seguro: reinicia el juego para aplicar."));
                        }
                    }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerSistema(c), "Ajustes de la sección restablecidos."));
                break;

            case 2: // Imagen (con filtros y shaders tipo País Coronario)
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
                filaOpcion(Idioma.t(c, "Filtro visual"), Idioma.ta(c, Ajustes.FILTROS_ES), new Valor() {
                    public int leer() { return Ajustes.visualFilter(c); }
                    public void poner(int v) { Ajustes.setVisualFilter(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Filtro CRT"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.crtEnabled(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setCrtEnabled(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Dithering PSX"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.ditherEnabled(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setDitherEnabled(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Antialiasing / Reescalado"), Idioma.ta(c, Ajustes.UPSCALER_ES), new Valor() {
                    public int leer() { return Ajustes.upscalerMode(c); }
                    public void poner(int v) { Ajustes.setUpscalerMode(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Nitidez FSR / CAS"), Idioma.ta(c, Ajustes.NITIDEZ_ES), new Valor() {
                    public int leer() { return Ajustes.sharpness(c); }
                    public void poner(int v) { Ajustes.setSharpness(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Escala de resolución"), Idioma.ta(c, Ajustes.RES_SCALE_ES), new Valor() {
                    public int leer() { return Ajustes.resScale(c); }
                    public void poner(int v) { Ajustes.setResScale(c, v); aplicarLive(); }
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
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerImagen(c), "Ajustes de la sección restablecidos."));
                prev[0] = notaMenu(Ajustes.resumenResolucion(c, sw, sh));
                break;

            default: // Controles
                filaOpcion(Idioma.t(c, "Controles táctiles"), Idioma.ta(c, "Auto", "Siempre", "Desactivados"), new Valor() {
                    public int leer() { return Ajustes.touchMode(c); }
                    public void poner(int v) { Ajustes.setTouchMode(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Disposición de mando"), Idioma.ta(c, Ajustes.PAD_LAYOUT_ES), new Valor() {
                    public int leer() { return Ajustes.padLayout(c); }
                    public void poner(int v) {
                        Ajustes.setPadLayout(c, v);
                        if (ayudaMenu != null) ayudaMenu.setText(Ajustes.ayudaOpciones(c));
                    }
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
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerControles(c), "Ajustes de la sección restablecidos."));
                notaMenu(Idioma.t(c, "Xbox: botón inferior confirma · Nintendo: botón derecho confirma (A/B y X/Y intercambiados).")
                        + "\n" + diagnosticarVibracion(c));
                break;
        }

        enfocarFilaActual();
    }

    private void enfocarFilaActual() {
        int count = itemsMenu.size();
        if (count == 0) return;
        if (filaIndice < 0) filaIndice = 0;
        if (filaIndice >= count) filaIndice = count - 1;
        View chosen = null;
        for (int i = 0; i < count; i++) {
            View v = itemsMenu.get(i).view;
            boolean sel = (i == filaIndice);
            Estilo.marcarEnfocado(v, sel);
            if (sel) chosen = v;
        }
        if (chosen != null) {
            chosen.requestFocus();
            scrollMenu.centrarSuave(chosen);
        }
    }

    private void moverSeleccion(int delta) {
        int count = itemsMenu.size();
        if (count == 0) return;
        filaIndice = (filaIndice + delta + count) % count;
        enfocarFilaActual();
    }

    private void cambiarFilaActual(int delta) {
        if (itemsMenu.isEmpty() || filaIndice < 0 || filaIndice >= itemsMenu.size()) return;
        MenuItem it = itemsMenu.get(filaIndice);
        if (delta > 0 && it.onNext != null) it.onNext.run();
        else if (delta < 0 && it.onPrev != null) it.onPrev.run();
    }

    private void activarFilaActual() {
        if (itemsMenu.isEmpty() || filaIndice < 0 || filaIndice >= itemsMenu.size()) return;
        MenuItem it = itemsMenu.get(filaIndice);
        if (it.onActivate != null) it.onActivate.run();
    }

    private void filaOpcion(String label, String[] opciones, Valor val) {
        final int idx = itemsMenu.size();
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

        Runnable next = () -> { val.poner((val.leer() + 1) % opciones.length); ref.run(); };
        Runnable prev = () -> { val.poner((val.leer() + opciones.length - 1) % opciones.length); ref.run(); };

        row.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
            next.run();
        });
        Estilo.foco(row, 8, () -> {
            filaIndice = idx;
            scrollMenu.centrarSuave(row);
        });
        itemsMenu.add(new MenuItem(row, next, prev, next));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 4);
        lp.bottomMargin = Estilo.dp(this, 4);
        filasMenu.addView(row, lp);
    }

    private void botonAccion(String label, boolean acento, Runnable accion) {
        final int idx = itemsMenu.size();
        Button b = Estilo.boton(this, label, acento);
        b.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
            accion.run();
        });
        Estilo.foco(b, 8, () -> {
            filaIndice = idx;
            scrollMenu.centrarSuave(b);
        });
        itemsMenu.add(new MenuItem(b, accion, null, null));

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

    private int remapNintendoKey(int kc) {
        switch (kc) {
            case KeyEvent.KEYCODE_BUTTON_A: return KeyEvent.KEYCODE_BUTTON_B;
            case KeyEvent.KEYCODE_BUTTON_B: return KeyEvent.KEYCODE_BUTTON_A;
            case KeyEvent.KEYCODE_BUTTON_X: return KeyEvent.KEYCODE_BUTTON_Y;
            case KeyEvent.KEYCODE_BUTTON_Y: return KeyEvent.KEYCODE_BUTTON_X;
            default: return kc;
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event == null) return super.dispatchKeyEvent(null);
        int kc = event.getKeyCode();
        int action = event.getAction();
        boolean down = action == KeyEvent.ACTION_DOWN;
        boolean primerPulso = event.getRepeatCount() == 0;

        if (kc == KeyEvent.KEYCODE_BUTTON_SELECT) {
            selectPulsado = down;
        } else if (kc == KeyEvent.KEYCODE_BUTTON_START) {
            startPulsado = down;
        }

        if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (down && primerPulso) {
                toggleMenu();
            }
            return true;
        }
        if (!menuAbierto && down && primerPulso
                && ((kc == KeyEvent.KEYCODE_BUTTON_START && selectPulsado)
                || (kc == KeyEvent.KEYCODE_BUTTON_SELECT && startPulsado))) {
            toggleMenu();
            return true;
        }

        if (menuAbierto) {
            if (kc == KeyEvent.KEYCODE_VOLUME_UP
                    || kc == KeyEvent.KEYCODE_VOLUME_DOWN
                    || kc == KeyEvent.KEYCODE_VOLUME_MUTE) {
                return super.dispatchKeyEvent(event);
            }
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
                if (kc == KeyEvent.KEYCODE_DPAD_UP || kc == KeyEvent.KEYCODE_W) {
                    if (primerPulso || now - ultimoMovKeyMs >= 170L) {
                        ultimoMovKeyMs = now;
                        moverSeleccion(-1);
                    }
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_DPAD_DOWN || kc == KeyEvent.KEYCODE_S) {
                    if (primerPulso || now - ultimoMovKeyMs >= 170L) {
                        ultimoMovKeyMs = now;
                        moverSeleccion(1);
                    }
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_A) {
                    if (primerPulso || now - ultimoAccionMs >= 90L) {
                        ultimoAccionMs = now;
                        cambiarFilaActual(-1);
                    }
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_DPAD_RIGHT || kc == KeyEvent.KEYCODE_D) {
                    if (primerPulso || now - ultimoAccionMs >= 90L) {
                        ultimoAccionMs = now;
                        cambiarFilaActual(1);
                    }
                    return true;
                }
                if (Ajustes.esBotonConfirmar(this, kc) || kc == KeyEvent.KEYCODE_SPACE) {
                    if (primerPulso && now - ultimoAccionMs >= 110L) {
                        ultimoAccionMs = now;
                        activarFilaActual();
                    }
                    return true;
                }
                if (Ajustes.esBotonCancelar(this, kc)) {
                    if (primerPulso) cerrarMenu();
                    return true;
                }
            }
            return true;
        }

        if (mUnityPlayer != null && Ajustes.esLayoutNintendo(this)) {
            int remapped = remapNintendoKey(kc);
            if (remapped != kc && (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP)) {
                KeyEvent swapped = new KeyEvent(
                        event.getDownTime(),
                        event.getEventTime(),
                        action,
                        remapped,
                        event.getRepeatCount(),
                        event.getMetaState(),
                        event.getDeviceId(),
                        event.getScanCode(),
                        event.getFlags(),
                        event.getSource());
                return mUnityPlayer.injectEvent(swapped);
            }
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

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (menuAbierto && event != null) {
            int src = event.getSource();
            boolean esMando = (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    || (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
            if (esMando) {
                float y = Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_Y)) > Math.abs(event.getAxisValue(MotionEvent.AXIS_Y))
                        ? event.getAxisValue(MotionEvent.AXIS_HAT_Y) : event.getAxisValue(MotionEvent.AXIS_Y);
                float x = Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_X)) > Math.abs(event.getAxisValue(MotionEvent.AXIS_X))
                        ? event.getAxisValue(MotionEvent.AXIS_HAT_X) : event.getAxisValue(MotionEvent.AXIS_X);
                long now = SystemClock.uptimeMillis();
                if (Math.abs(y) > 0.55f && now - ultimoStickMs >= 190L) {
                    ultimoStickMs = now;
                    moverSeleccion(y > 0f ? 1 : -1);
                } else if (Math.abs(y) < 0.25f) {
                    ultimoStickMs = 0L;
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
