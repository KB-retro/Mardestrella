package es.kbretro.mardestrella;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationAttributes;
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
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Activity de juego: aloja UnityPlayer directamente, carga libmardestrella.so, filtros visuales y Menú Rápido. */
public class JuegoActivity extends Activity implements IUnityPlayerLifecycleEvents {
    private static final String[] SECCIONES = { "Juego", "Imagen", "Audio", "Controles", "Extras", "Logros", "Sistema" };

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

    // Estado compartido de vibración (RG477M / mandos USB-BT / JNI desde libmardestrella.so)
    private static volatile JuegoActivity instancia;
    private static volatile boolean vibracionPrefCache = true;
    private static Boolean cacheConsolaBinaria = null;
    private static final float[] motorNivel = { 0f, 0f };
    private static final long[] motorFinMs = { 0L, 0L };
    private static long ultimaVibraMs = 0L;
    private static float ultimaVibraInt = 0f;

    private View cortinaInicio;
    private boolean cortinaOculta = false;
    private FiltroOverlayView filtroOverlay;
    private FrameLayout overlayMenu;
    // Vista previa con mando: el menú se oculta y solo queda la opción que se está cambiando
    private FrameLayout capaPrevia;
    private TextView previaNombre, previaValor;
    private boolean comparandoOriginal = false;
    private LinearLayout pestanasMenu, filasMenu;
    private HorizontalScrollView hsvPestanasMenu;
    private Estilo.SmoothScrollView scrollMenu;
    private View btnVolverMenu;
    private TextView btnAjustesFlotante, txtFps, txtTurbo, txtEstadoMenu, avisoMenu, ayudaMenu, avisoJuego;

    private final List<MenuItem> itemsMenu = new ArrayList<>();
    private int seccionMenu = 0;
    private int vistaJuego = 0; // 0=principal, 1=guardar ranuras, 2=cargar ranuras
    private int filaIndice = 0;
    private int quickLoadOnStart = -1;
    private long inicioSesionMs = 0L;
    private long ultimoAutoBackupMs = 0L;
    private boolean menuAbierto = false;
    private boolean bridgeIniciado = false;
    private boolean saliendoAlLauncher = false;
    private boolean saliendoApp = false;
    private static volatile int instanciasActivas = 0;
    private Object backCallbackToken = null;
    private Thread.UncaughtExceptionHandler handlerPropio = null;
    private long ultimoToggleMenuMs = 0L;
    private long ultimoAccionMs = 0L;
    private long ultimoMovKeyMs = 0L;
    private long ultimoStickMs = 0L;
    private long ultimoStickHMs = 0L;
    private boolean selectPulsado = false;
    private boolean startPulsado = false;
    private final Runnable quitarCortinaTimeout = this::quitarCortinaInicioUi;

    // Contador FPS (Choreographer)
    private int frames = 0;
    private long lastFpsNs = 0L;
    private int lastGameFrame = -1;
    private boolean fpsLoopActivo = false;
    private final Choreographer.FrameCallback fpsCb = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!fpsLoopActivo) return;
            if (lastFpsNs == 0L) {
                lastFpsNs = frameTimeNanos;
                lastGameFrame = MardestrellaBridge.frameCount();
            }
            long diff = frameTimeNanos - lastFpsNs;
            if (diff >= 500_000_000L) {
                final int actual = MardestrellaBridge.frameCount();
                final int dibujados = actual - lastGameFrame;
                float fps = dibujados * 1_000_000_000f / diff;
                lastGameFrame = actual;
                lastFpsNs = frameTimeNanos;
                if (txtFps != null) {
                    txtFps.setText(dibujados > 0 ? Math.round(fps) + " FPS" : "-- FPS");
                }
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable iniciarBridgeDiferido = () -> {
        if (bridgeIniciado || isFinishing() || isDestroyed()) return;
        bridgeIniciado = true;
        Ajustes.anotarTrace(this, "11: MardestrellaBridge.init (delayed)");
        try {
            MardestrellaBridge.init(this);
            if (quickLoadOnStart >= 0) {
                MardestrellaBridge.setQuickLoad(quickLoadOnStart);
                Ajustes.setPendingQuickLoad(this, -1);
                quickLoadOnStart = -1;
            }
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
    private final Runnable ocultarAvisoJuego = () -> {
        if (avisoJuego != null) {
            avisoJuego.animate().alpha(0f).setDuration(220)
                    .withEndAction(() -> avisoJuego.setVisibility(View.GONE)).start();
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
        back.setOnClickListener(v -> volverAlLauncher(false, "CLEAN_EXIT: error screen back"));
        root.addView(back, new LinearLayout.LayoutParams(-2, -2));
        setContentView(root);
        Estilo.pantallaCompleta(this);
    }

    private void volverAlLauncher(boolean guardarAutoBackup, String traceMsg) {
        if (saliendoAlLauncher || saliendoApp) return;
        saliendoAlLauncher = true;
        detenerVibracion();
        fpsLoopActivo = false;
        if (filtroOverlay != null) filtroOverlay.detener();
        uiHandler.removeCallbacks(iniciarBridgeDiferido);
        if (guardarAutoBackup && Ajustes.autoBackup(this)) {
            ultimoAutoBackupMs = SystemClock.uptimeMillis();
            Ajustes.crearAutoBackup(this);
        }
        Ajustes.sincronizarIni(this);
        Ajustes.anotarTrace(this, traceMsg);
        if (mUnityPlayer != null) {
            try { mUnityPlayer.pause(); } catch (Throwable ignored) {}
        }
        Intent i = new Intent(this, LanzadorActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("desde_juego", true);
        startActivity(i);
        overridePendingTransition(0, 0);
        finish();
    }

    /**
     * Cargar sobre una partida en marcha arrastra su estado (grupo, escenas), así que se
     * reinicia el proceso del juego y se carga desde el título.
     */
    private void cargarDesdeTitulo(int ranura) {
        if (saliendoAlLauncher || saliendoApp) return;
        saliendoApp = true;
        detenerVibracion();
        fpsLoopActivo = false;
        if (filtroOverlay != null) filtroOverlay.detener();
        uiHandler.removeCallbacks(iniciarBridgeDiferido);
        Ajustes.setPendingQuickLoad(this, ranura);
        Ajustes.sincronizarIni(this);
        Ajustes.anotarTrace(this, "CLEAN_EXIT: reload slot " + ranura);
        Intent i = new Intent(this, LanzadorActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("desde_juego", true);
        i.putExtra("recargar_ranura", ranura);
        startActivity(i);
        overridePendingTransition(0, 0);
        finish();
        uiHandler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 150L);
    }

    private void salirDelJuego() {
        if (saliendoApp) return;
        saliendoApp = true;
        detenerVibracion();
        fpsLoopActivo = false;
        if (filtroOverlay != null) filtroOverlay.detener();
        uiHandler.removeCallbacks(iniciarBridgeDiferido);
        if (Ajustes.autoBackup(this)) {
            ultimoAutoBackupMs = SystemClock.uptimeMillis();
            Ajustes.crearAutoBackup(this);
        }
        Ajustes.sincronizarIni(this);
        Ajustes.anotarTrace(this, "CLEAN_EXIT: quick menu quit");
        if (mUnityPlayer != null) {
            try { mUnityPlayer.pause(); } catch (Throwable ignored) {}
        }
        finishAffinity();
        try { finishAndRemoveTask(); } catch (Throwable ignored) {}
        uiHandler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 150L);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        instancia = this;
        instanciasActivas++;
        inicioSesionMs = SystemClock.elapsedRealtime();
        Ajustes.recargarDesdeIni(this);
        vibracionPrefCache = Ajustes.vibracion(this);
        Ajustes.migrarVersion(this);
        quickLoadOnStart = getIntent() != null ? getIntent().getIntExtra("quick_load_slot", -1) : -1;
        if (quickLoadOnStart < 0) {
            quickLoadOnStart = Ajustes.pendingQuickLoad(this);
        }
        Ajustes.setPendingQuickLoad(this, quickLoadOnStart);
        Ajustes.anotarTrace(this, "01: JuegoActivity.onCreate enter ql=" + quickLoadOnStart);
        instalarCrashHandlerJava();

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
            Estilo.sinResaltadoFocus(mUnityPlayer);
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
            aplicarFrecuenciaPantalla();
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
        detenerVibracion();
        MardestrellaBridge.setQuickMenuOpen(false);
        if (instancia == this) instancia = null;
        instanciasActivas = Math.max(0, instanciasActivas - 1);
        fpsLoopActivo = false;
        uiHandler.removeCallbacks(quitarCortinaTimeout);
        uiHandler.removeCallbacks(iniciarBridgeDiferido);
        Estilo.desregistrarBack(this, backCallbackToken);
        backCallbackToken = null;
        if (filtroOverlay != null) filtroOverlay.detener();
        if (saliendoAlLauncher || saliendoApp || isFinishing()) {
            // En proceso :game aislado, evitar mUnityPlayer.destroy() (puede causar SIGSEGV con hooks Dobby)
            super.onDestroy();
            if (instanciasActivas == 0) {
                android.os.Process.killProcess(android.os.Process.myPid());
            }
            return;
        }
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
        cerrarVistaPrevia();
        detenerVibracion();
        fpsLoopActivo = false;
        if (filtroOverlay != null) filtroOverlay.detener();
        if (!saliendoAlLauncher && !saliendoApp && Ajustes.autoBackup(this)) {
            long now = SystemClock.uptimeMillis();
            if (now - ultimoAutoBackupMs >= 60_000L) {
                ultimoAutoBackupMs = now;
                Ajustes.crearAutoBackup(this);
            }
        }
        super.onPause();
        try {
            if (mUnityPlayer != null) mUnityPlayer.onPause();
        } catch (Throwable t) {
            registrarError("onPause", t);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        vibracionPrefCache = Ajustes.vibracion(this);
        Ajustes.anotarTrace(this, "08: onResume enter");
        try {
            Estilo.pantallaCompleta(this);
            aplicarFrecuenciaPantalla();
            if (mUnityPlayer != null) {
                mUnityPlayer.onResume();
                Estilo.sinResaltadoFocus(mUnityPlayer);
            }
            if (bridgeIniciado) MardestrellaBridge.apply(this);
            actualizarHudAuxiliar();
            if (menuAbierto && mUnityPlayer != null) {
                MardestrellaBridge.setQuickMenuOpen(true);
                mUnityPlayer.pause();
            }
            Ajustes.anotarTrace(this, "09: onResume done");
            if (!bridgeIniciado) {
                uiHandler.removeCallbacks(iniciarBridgeDiferido);
                uiHandler.postDelayed(iniciarBridgeDiferido, 150L);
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
                if (menuAbierto) enfocarFilaActual();
            }
            // Los diálogos del menú quitan el foco: Unity no debe enterarse de esa pérdida
            // y siempre tiene que recibir la recuperación, o se queda congelado.
            if (mUnityPlayer != null && (hasFocus || !menuAbierto)) {
                mUnityPlayer.windowFocusChanged(hasFocus);
            }
        } catch (Throwable t) {
            registrarError("onWindowFocusChanged", t);
        }
    }

    private void construirOverlays() {
        // 0. Cortina negra inicial para ocultar el keyart/splash de Unity hasta que arranque el logo o título
        cortinaInicio = new View(this);
        cortinaInicio.setBackgroundColor(Color.BLACK);
        cortinaInicio.setClickable(false);
        cortinaInicio.setFocusable(false);
        cortinaInicio.setFocusableInTouchMode(false);
        Estilo.sinResaltadoFocus(cortinaInicio);
        addContentView(cortinaInicio, new ViewGroup.LayoutParams(-1, -1));
        uiHandler.removeCallbacks(quitarCortinaTimeout);
        uiHandler.postDelayed(quitarCortinaTimeout, 2400L);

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

        // 2a. Indicador flotante de Turbo arriba-izquierda (junto al contador FPS)
        txtTurbo = Estilo.texto(this, "⚡ 2x", 11.5f, Color.rgb(255, 240, 185), true);
        txtTurbo.setBackground(Estilo.redondeado(Color.argb(185, 62, 34, 12), Estilo.dp(this, 6), Estilo.AMBAR, 1));
        txtTurbo.setPadding(Estilo.dp(this, 8), Estilo.dp(this, 3), Estilo.dp(this, 8), Estilo.dp(this, 3));
        txtTurbo.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpTurbo = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lpTurbo.topMargin = Estilo.dp(this, 10);
        lpTurbo.leftMargin = Estilo.dp(this, 78);
        addContentView(txtTurbo, lpTurbo);

        // 2b. Aviso flotante superior centrado (guardado / carga / inicio rápido)
        avisoJuego = Estilo.avisoBanner(this, "");
        avisoJuego.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpAvJ = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lpAvJ.topMargin = Estilo.dp(this, 14);
        addContentView(avisoJuego, lpAvJ);

        // 3. Botón táctil discreto ⚙ arriba-derecha (se oculta si touchMode == Desactivados)
        btnAjustesFlotante = Estilo.texto(this, "⚙", 18, Estilo.AMBAR, true);
        btnAjustesFlotante.setGravity(Gravity.CENTER);
        btnAjustesFlotante.setBackground(Estilo.redondeado(Color.argb(145, 12, 19, 38), Estilo.dp(this, 18), Color.argb(190, 242, 193, 90), Estilo.dp(this, 1.5f)));
        btnAjustesFlotante.setFocusable(false);
        btnAjustesFlotante.setFocusableInTouchMode(false);
        Estilo.sinResaltadoFocus(btnAjustesFlotante);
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
        overlayMenu.setFocusable(false);
        overlayMenu.setFocusableInTouchMode(false);
        overlayMenu.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        Estilo.sinResaltadoFocus(overlayMenu);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Estilo.panel(this));
        card.setClipChildren(true);
        card.setClipToPadding(true);
        Estilo.aplicarPaddingPanel(card, this);

        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        cab.setClipChildren(false);
        cab.setClipToPadding(false);
        btnVolverMenu = Estilo.botonVolver(this, this::manejarBackMenu);
        LinearLayout.LayoutParams lpBack = new LinearLayout.LayoutParams(Estilo.dp(this, 42), Estilo.dp(this, 34));
        lpBack.rightMargin = Estilo.dp(this, 6);
        cab.addView(btnVolverMenu, lpBack);

        hsvPestanasMenu = new HorizontalScrollView(this);
        hsvPestanasMenu.setHorizontalScrollBarEnabled(false);
        hsvPestanasMenu.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hsvPestanasMenu.setFillViewport(true);
        hsvPestanasMenu.setFocusable(false);
        hsvPestanasMenu.setClipChildren(true);
        hsvPestanasMenu.setClipToPadding(true);
        pestanasMenu = new LinearLayout(this);
        pestanasMenu.setGravity(Gravity.CENTER_HORIZONTAL);
        pestanasMenu.setClipChildren(false);
        pestanasMenu.setClipToPadding(false);
        pestanasMenu.setPadding(0, Estilo.dp(this, 4), 0, Estilo.dp(this, 4));
        hsvPestanasMenu.addView(pestanasMenu, new FrameLayout.LayoutParams(-2, -2));
        cab.addView(hsvPestanasMenu, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(cab, new LinearLayout.LayoutParams(-1, -2));

        txtEstadoMenu = Estilo.texto(this, "", 10.5f, Estilo.TENUE, false);
        txtEstadoMenu.setGravity(Gravity.CENTER);
        txtEstadoMenu.setSingleLine(true);
        LinearLayout.LayoutParams lpEst = new LinearLayout.LayoutParams(-1, -2);
        lpEst.topMargin = Estilo.dp(this, 3);
        card.addView(txtEstadoMenu, lpEst);

        scrollMenu = new Estilo.SmoothScrollView(this);
        filasMenu = new LinearLayout(this);
        filasMenu.setOrientation(LinearLayout.VERTICAL);
        filasMenu.setClipChildren(false);
        filasMenu.setClipToPadding(false);
        int fp = Estilo.dp(this, 14);
        filasMenu.setPadding(fp, Estilo.dp(this, 8), fp, Estilo.dp(this, 8));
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
        ayudaMenu.setPadding(Estilo.dp(this, 22), Estilo.dp(this, 7), Estilo.dp(this, 22), Estilo.dp(this, 7));
        card.addView(ayudaMenu, new LinearLayout.LayoutParams(-1, -2));

        int[] tam = Estilo.tamanoPanel(this, true);
        overlayMenu.addView(card, new FrameLayout.LayoutParams(tam[0], tam[1], Gravity.CENTER));
        addContentView(overlayMenu, new ViewGroup.LayoutParams(-1, -1));
    }

    /** Oculta la cortina negra de arranque en cuanto Unity inicia el logo o la pantalla de título. */
    public static void ocultarCortinaInicio() {
        JuegoActivity act = instancia;
        if (act == null) return;
        act.uiHandler.post(act::quitarCortinaInicioUi);
    }

    private void quitarCortinaInicioUi() {
        if (cortinaOculta) return;
        cortinaOculta = true;
        uiHandler.removeCallbacks(quitarCortinaTimeout);
        if (cortinaInicio == null) return;
        cortinaInicio.animate().cancel();
        cortinaInicio.animate().alpha(0f).setDuration(160L)
                .withEndAction(() -> {
                    if (cortinaInicio != null) cortinaInicio.setVisibility(View.GONE);
                }).start();
    }

    private void actualizarEstadoMenu() {
        if (txtEstadoMenu == null) return;
        int batPct = -1;
        try {
            android.os.BatteryManager bm = (android.os.BatteryManager) getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int p = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (p >= 0 && p <= 100) batPct = p;
            }
        } catch (Throwable ignored) {}
        String hora = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(new java.util.Date());
        long mins = Math.max(0L, (SystemClock.elapsedRealtime() - inicioSesionMs) / 60_000L);
        StringBuilder sb = new StringBuilder();
        if (batPct >= 0) sb.append("🔋 ").append(batPct).append("%  ·  ");
        sb.append(hora).append("  ·  ⏱ ").append(mins).append('m');
        txtEstadoMenu.setText(sb.toString());
    }

    /** Muestra un aviso breve flotante en la parte superior desde libmardestrella.so (JNI). */
    public static void mostrarAvisoJuego(String msg) {
        JuegoActivity act = instancia;
        if (act == null || msg == null || msg.isEmpty()) return;
        act.uiHandler.post(() -> {
            if (act.avisoJuego == null) return;
            act.uiHandler.removeCallbacks(act.ocultarAvisoJuego);
            act.avisoJuego.setText(msg);
            act.avisoJuego.animate().cancel();
            act.avisoJuego.setAlpha(0f);
            act.avisoJuego.setVisibility(View.VISIBLE);
            act.avisoJuego.bringToFront();
            act.avisoJuego.animate().alpha(1f).setDuration(180).start();
            act.uiHandler.postDelayed(act.ocultarAvisoJuego, 2800L);
        });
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
        if (txtTurbo != null) {
            int tm = Ajustes.turboMode(this);
            if (tm > 0) {
                txtTurbo.setText("⚡ " + Ajustes.TURBO_SHORT[tm]);
                FrameLayout.LayoutParams lpT = (FrameLayout.LayoutParams) txtTurbo.getLayoutParams();
                if (lpT != null) {
                    int wantLeft = Estilo.dp(this, verFps ? 78 : 12);
                    if (lpT.leftMargin != wantLeft) {
                        lpT.leftMargin = wantLeft;
                        txtTurbo.setLayoutParams(lpT);
                    }
                }
                txtTurbo.setVisibility(View.VISIBLE);
            } else {
                txtTurbo.setVisibility(View.GONE);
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

    private void manejarBackMenu() {
        if (seccionMenu == 0 && vistaJuego != 0) {
            vistaJuego = 0;
            filaIndice = 0;
            pintarSeccionMenu();
        } else {
            cerrarMenu();
        }
    }

    private void abrirMenu() {
        detenerVibracion();
        menuAbierto = true;
        seccionMenu = 0;
        vistaJuego = 0;
        filaIndice = 0;
        if (mUnityPlayer != null) {
            mUnityPlayer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            mUnityPlayer.setFocusable(false);
            mUnityPlayer.setFocusableInTouchMode(false);
            mUnityPlayer.clearFocus();
        }
        if (overlayMenu != null) {
            overlayMenu.setVisibility(View.VISIBLE);
            overlayMenu.bringToFront();
        }
        actualizarEstadoMenu();
        pintarSeccionMenu();
        if (overlayMenu != null) {
            overlayMenu.post(() -> {
                if (menuAbierto) enfocarFilaActual();
            });
        }
        try {
            MardestrellaBridge.setQuickMenuOpen(true);
            if (mUnityPlayer != null) mUnityPlayer.pause();
        } catch (Throwable ignored) {}
    }

    private void cerrarMenu() {
        menuAbierto = false;
        cerrarVistaPrevia();
        if (overlayMenu != null) {
            overlayMenu.clearFocus();
            overlayMenu.setVisibility(View.GONE);
        }
        if (mUnityPlayer != null) {
            mUnityPlayer.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            mUnityPlayer.setFocusable(true);
            mUnityPlayer.setFocusableInTouchMode(true);
            Estilo.sinResaltadoFocus(mUnityPlayer);
            if (getWindow() != null) Estilo.sinResaltadoFocus(getWindow().getDecorView());
            mUnityPlayer.requestFocus();
        }
        try {
            if (mUnityPlayer != null) mUnityPlayer.resume();
        } catch (Throwable ignored) {}
        MardestrellaBridge.setQuickMenuOpen(false);
        Estilo.pantallaCompleta(this);
        aplicarLive();
    }

    private void aplicarFrecuenciaPantalla() {
        try {
            int fps = Ajustes.targetFps(this);
            float targetHz = (fps >= 120) ? 120f : 60f;
            Window w = getWindow();
            if (w == null) return;
            WindowManager.LayoutParams lp = w.getAttributes();
            boolean changed = Math.abs(lp.preferredRefreshRate - targetHz) > 0.5f;
            lp.preferredRefreshRate = targetHz;
            if (Build.VERSION.SDK_INT >= 23) {
                Display disp = null;
                if (Build.VERSION.SDK_INT >= 30) {
                    try { disp = getDisplay(); } catch (Throwable ignored) {}
                }
                if (disp == null && getWindowManager() != null) {
                    disp = getWindowManager().getDefaultDisplay();
                }
                if (disp != null) {
                    Display.Mode cur = disp.getMode();
                    Display.Mode[] modes = disp.getSupportedModes();
                    Display.Mode best = null;
                    float bestDiff = Float.MAX_VALUE;
                    for (Display.Mode m : modes) {
                        if (m.getPhysicalWidth() == cur.getPhysicalWidth()
                                && m.getPhysicalHeight() == cur.getPhysicalHeight()) {
                            float hz = m.getRefreshRate();
                            float diff = Math.abs(hz - targetHz);
                            if (hz <= targetHz + 2f && diff < bestDiff) {
                                bestDiff = diff;
                                best = m;
                            }
                        }
                    }
                    if (best == null) {
                        for (Display.Mode m : modes) {
                            if (m.getPhysicalWidth() == cur.getPhysicalWidth()
                                    && m.getPhysicalHeight() == cur.getPhysicalHeight()) {
                                float diff = Math.abs(m.getRefreshRate() - targetHz);
                                if (diff < bestDiff) {
                                    bestDiff = diff;
                                    best = m;
                                }
                            }
                        }
                    }
                    if (best != null && lp.preferredDisplayModeId != best.getModeId()) {
                        lp.preferredDisplayModeId = best.getModeId();
                        changed = true;
                    }
                }
            }
            if (changed) {
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) {}
    }

    private void aplicarLive() {
        try {
            aplicarFrecuenciaPantalla();
            MardestrellaBridge.apply(this);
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
        dlg.setOnDismissListener(d -> {
            Estilo.pantallaCompleta(this);
            if (menuAbierto) enfocarFilaActual();
        });
        dlg.show();
    }

    private void pintarSeccionMenu() {
        if (pestanasMenu == null || filasMenu == null) return;
        scrollMenu.cancelarAnim();
        scrollMenu.scrollTo(0, 0);
        itemsMenu.clear();
        ayudaMenu.setText(Ajustes.ayudaOpciones(this));

        boolean es11 = Estilo.esPantallaUnoAUno(this);
        boolean es43 = Estilo.esPantallaCuadrada(this);
        int tabH = Estilo.dp(this, 34);
        int tabPadH = Estilo.dp(this, es11 ? 8 : (es43 ? 11 : 15));
        pestanasMenu.removeAllViews();
        View tabActivaView = null;
        for (int i = 0; i < SECCIONES.length; i++) {
            final int n = i;
            boolean activa = (i == seccionMenu);
            TextView t = Estilo.texto(this, Idioma.t(this, SECCIONES[i]), es11 ? 10.6f : (es43 ? 11.4f : 12.6f),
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
            t.setOnClickListener(v -> { seccionMenu = n; vistaJuego = 0; filaIndice = 0; pintarSeccionMenu(); });
            t.setFocusable(false);
            pestanasMenu.addView(t, tp);
            if (activa) tabActivaView = t;
        }
        if (hsvPestanasMenu != null && tabActivaView != null) {
            final View targetTab = tabActivaView;
            hsvPestanasMenu.post(() -> {
                int x = targetTab.getLeft() - (hsvPestanasMenu.getWidth() - targetTab.getWidth()) / 2;
                hsvPestanasMenu.smoothScrollTo(Math.max(0, x), 0);
            });
        }

        filasMenu.removeAllViews();
        final Context c = this;

        switch (seccionMenu) {
            case 0: // Juego
                if (vistaJuego == 1) {
                    pintarSelectorRanuras(true);
                } else if (vistaJuego == 2) {
                    pintarSelectorRanuras(false);
                } else {
                    botonAccion(Idioma.t(c, "▶  Reanudar partida"), true, this::cerrarMenu);
                    botonAccion(Idioma.t(c, "💾  Guardar partida"), false, () -> {
                        vistaJuego = 1;
                        filaIndice = 0;
                        pintarSeccionMenu();
                    });
                    botonAccion(Idioma.t(c, "📂  Cargar partida"), false, () -> {
                        vistaJuego = 2;
                        filaIndice = 0;
                        pintarSeccionMenu();
                    });
                    filaOpcion(Idioma.t(c, "Velocidad Turbo"), Idioma.ta(c, Ajustes.TURBO_ES), new Valor() {
                        public int leer() { return Ajustes.turboMode(c); }
                        public void poner(int v) { Ajustes.setTurboMode(c, v); aplicarLive(); }
                    });
                    filaOpcion(Idioma.t(c, "Idioma"), Idioma.opciones(c), new Valor() {
                        public int leer() { return Ajustes.language(c); }
                        public void poner(int v) {
                            Ajustes.setLanguage(c, v);
                            aplicarLive();
                            uiHandler.post(JuegoActivity.this::pintarSeccionMenu);
                        }
                    });
                }
                break;

            case 1: // Imagen (sincronizada con Launcher)
                filaOpcion(Idioma.t(c, "Relación de aspecto"),
                        Idioma.ta(c, "Auto (Pantalla)", "4:3 Real", "16:9", "16:10", "3:2", "1:1 (Cuadrado)"),
                        new Valor() {
                            public int leer() { return Ajustes.aspectMode(c); }
                            public void poner(int v) {
                                Ajustes.setAspectMode(c, v);
                                aplicarLive();
                            }
                        });
                filaOpcion(Idioma.t(c, "Zoom de cámara"), Idioma.ta(c, Ajustes.FOV_LABELS_ES), new Valor() {
                    public int leer() { return Ajustes.fovIndex(c); }
                    public void poner(int v) {
                        Ajustes.setFovIndex(c, v);
                        aplicarLive();
                    }
                });
                filaOpcion(Idioma.t(c, "Brillo"), Idioma.ta(c, Ajustes.BRIGHT_ES), new Valor() {
                    public int leer() { return Ajustes.brightnessIdx(c); }
                    public void poner(int v) {
                        Ajustes.setBrightnessIdx(c, v);
                        aplicarLive();
                    }
                });
                filaOpcion(Idioma.t(c, "Saturación (GPU)"), Idioma.ta(c, Ajustes.PP_SAT_ES), new Valor() {
                    public int leer() { return Ajustes.ppSaturationIdx(c); }
                    public void poner(int v) { Ajustes.setPpSaturationIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Contraste (GPU)"), Idioma.ta(c, Ajustes.PP_CON_ES), new Valor() {
                    public int leer() { return Ajustes.ppContrastIdx(c); }
                    public void poner(int v) { Ajustes.setPpContrastIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Bloom mágico (GPU)"), Idioma.ta(c, Ajustes.PP_BLOOM_ES), new Valor() {
                    public int leer() { return Ajustes.ppBloomIdx(c); }
                    public void poner(int v) { Ajustes.setPpBloomIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Filtrado de píxel"), Idioma.ta(c, Ajustes.UPSCALER_ES), new Valor() {
                    public int leer() { return Ajustes.upscalerMode(c); }
                    public void poner(int v) { Ajustes.setUpscalerMode(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Ajuste de pantalla"), Idioma.ta(c, "Escala entera (Bordes)", "Llenar pantalla"), new Valor() {
                    public int leer() { return Ajustes.pixelStretch(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setPixelStretch(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Perfil visual rápido"), Idioma.ta(c, Ajustes.PERFIL_VISUAL_ES), new Valor() {
                    public int leer() { return Ajustes.detectarPerfilVisual(c); }
                    public void poner(int v) {
                        if (v > 0) {
                            Ajustes.aplicarPerfilVisual(c, v);
                            aplicarLive();
                            uiHandler.post(() -> {
                                pintarSeccionMenu();
                                actualizarVistaPrevia();
                            });
                        }
                    }
                });
                filaOpcion(Idioma.t(c, "Filtro visual"), Idioma.ta(c, Ajustes.FILTROS_ES), new Valor() {
                    public int leer() { return Ajustes.visualFilter(c); }
                    public void poner(int v) { Ajustes.setVisualFilter(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Intensidad del filtro"), Idioma.ta(c, Ajustes.INTENSIDAD_ES), new Valor() {
                    public int leer() { return Ajustes.sharpness(c); }
                    public void poner(int v) { Ajustes.setSharpness(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Barras de cinemática"), Idioma.ta(c, "Mostrar", "Ocultar"), new Valor() {
                    public int leer() { return Ajustes.hideCutsceneBars(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setHideCutsceneBars(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Ignorar Safe Area"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.ignoreSafeArea(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setIgnoreSafeArea(c, v == 1); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Frecuencia objetivo"), new String[] { "30 FPS", "60 FPS", "120 FPS" }, new Valor() {
                    public int leer() {
                        int cur = Ajustes.targetFps(c);
                        return cur == 30 ? 0 : (cur == 120 ? 2 : 1);
                    }
                    public void poner(int v) { Ajustes.setTargetFps(c, Ajustes.FPS_VALS[v]); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Contador de FPS"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.fpsCounter(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setFpsCounter(c, v == 1); aplicarLive(); }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerImagen(c), "Ajustes de la sección restablecidos."));
                break;

            case 2: // Audio (sincronizado con Launcher)
                filaOpcion(Idioma.t(c, "Volumen general"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volMasterIdx(c); }
                    public void poner(int v) { Ajustes.setVolMasterIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Volumen de la música"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volMusicIdx(c); }
                    public void poner(int v) { Ajustes.setVolMusicIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Volumen de los efectos"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volSfxIdx(c); }
                    public void poner(int v) { Ajustes.setVolSfxIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Volumen ambiental"), Ajustes.VOL_ES, new Valor() {
                    public int leer() { return Ajustes.volAmbienceIdx(c); }
                    public void poner(int v) { Ajustes.setVolAmbienceIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Música del lanzador"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.musicaLanzador(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setMusicaLanzador(c, v == 1); }
                });
                filaOpcion(Idioma.t(c, "Pista de música"), Idioma.ta(c, Ajustes.BGM_TRACKS_ES), new Valor() {
                    public int leer() { return Ajustes.bgmTrack(c); }
                    public void poner(int v) {
                        Ajustes.setBsoUri(c, "");
                        Ajustes.setBgmTrack(c, v);
                    }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> {
                            Ajustes.restablecerAudio(c);
                            aplicarLive();
                        }, "Ajustes de la sección restablecidos."));
                break;

            case 3: // Controles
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
                filaOpcion(Idioma.t(c, "Asistencia golpes rítmicos"), Idioma.ta(c, Ajustes.TIMED_HIT_ES), new Valor() {
                    public int leer() { return Ajustes.timedHitAssist(c); }
                    public void poner(int v) { Ajustes.setTimedHitAssist(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Zona muerta del stick"), Idioma.ta(c, Ajustes.STICK_DZ_ES), new Valor() {
                    public int leer() { return Ajustes.stickDeadzoneIdx(c); }
                    public void poner(int v) { Ajustes.setStickDeadzoneIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Sensibilidad del stick"), Idioma.ta(c, Ajustes.STICK_SENS_ES), new Valor() {
                    public int leer() { return Ajustes.stickSensIdx(c); }
                    public void poner(int v) { Ajustes.setStickSensIdx(c, v); aplicarLive(); }
                });
                filaOpcion(Idioma.t(c, "Atajo Turbo"), Idioma.ta(c, Ajustes.TURBO_KEY_ES), new Valor() {
                    public int leer() { return Ajustes.turboKey(c); }
                    public void poner(int v) { Ajustes.setTurboKey(c, v); }
                });
                filaOpcion(Idioma.t(c, "Atajos Select + L1/R1"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.atajosGuardado(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setAtajosGuardado(c, v == 1); }
                });
                filaOpcion(Idioma.t(c, "Vibración"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.vibracion(c) ? 1 : 0; }
                    public void poner(int v) {
                        boolean on = (v == 1);
                        Ajustes.setVibracion(c, on);
                        setVibracionActiva(on);
                        if (on) probarVibracion(c);
                        else detenerVibracion();
                    }
                });
                botonAccion(Idioma.t(c, "📳  Probar vibración"), false, () -> {
                    probarVibracion(c);
                    mostrarAvisoMenu(diagnosticarVibracion(c));
                });
                botonAccion(Idioma.t(c, "↺  Restablecer esta sección"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerControles(c), "Ajustes de la sección restablecidos."));
                break;

            case 4: // Extras (Curar, Trucos y Reliquias)
                botonAccion(Idioma.t(c, "♥  Curar grupo al 100% (HP y MP)"), true, () -> {
                    cerrarMenu();
                    MardestrellaBridge.healParty();
                });
                filaOpcion(Idioma.t(c, "Invencibilidad (Sin daño)"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.godMode(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setGodMode(c, v == 1); MardestrellaBridge.applyExtras(c); }
                });
                filaOpcion(Idioma.t(c, "Multiplicador de daño"), Idioma.ta(c, Ajustes.DMG_MULT_ES), new Valor() {
                    public int leer() { return Ajustes.damageMult(c); }
                    public void poner(int v) { Ajustes.setDamageMult(c, v); MardestrellaBridge.applyExtras(c); }
                });
                filaOpcion(Idioma.t(c, "Multiplicador de EXP"), Idioma.ta(c, Ajustes.XP_MULT_ES), new Valor() {
                    public int leer() { return Ajustes.xpMult(c); }
                    public void poner(int v) { Ajustes.setXpMult(c, v); MardestrellaBridge.applyExtras(c); }
                });
                filaOpcion(Idioma.t(c, "Multiplicador de Oro"), Idioma.ta(c, Ajustes.GOLD_MULT_ES), new Valor() {
                    public int leer() { return Ajustes.goldMult(c); }
                    public void poner(int v) { Ajustes.setGoldMult(c, v); MardestrellaBridge.applyExtras(c); }
                });
                filaOpcion(Idioma.t(c, "MP infinito"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.infiniteMp(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setInfiniteMp(c, v == 1); MardestrellaBridge.applyExtras(c); }
                });
                filaOpcion(Idioma.t(c, "Combo y Definitiva infinitos"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.infiniteComboUlt(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setInfiniteComboUlt(c, v == 1); MardestrellaBridge.applyExtras(c); }
                });
                final int[] diffSel = { 0 };
                String[] diffOpts = Idioma.ta(c, "Historia (Fácil)", "Normal", "Difícil", "Quitar reliquias");
                filaOpcion(Idioma.t(c, "Reliquias / Dificultad"), diffOpts, new Valor() {
                    public int leer() { return diffSel[0]; }
                    public void poner(int v) {
                        diffSel[0] = v;
                        MardestrellaBridge.setDifficulty(v);
                        mostrarAvisoMenu(diffOpts[v]);
                    }
                });
                botonAccion(Idioma.t(c, "↺  Restablecer trucos y Turbo"), false, () ->
                        confirmarRestablecer(false, () -> Ajustes.restablecerExtras(c), "Ajustes de la sección restablecidos."));
                break;

            case 5: // Logros
                pintarLogrosMenu();
                break;

            default: { // Sistema (última pestaña)
                Ajustes.PerfilConsola perfil = Ajustes.detectarConsola(c);
                botonAccion(Idioma.t(c, "⌂  Volver al Launcher"), true, () ->
                        volverAlLauncher(true, "CLEAN_EXIT: quick menu back"));
                botonAccion(Idioma.t(c, "✕  Salir del juego"), false, this::salirDelJuego);
                filaOpcion(Idioma.t(c, "Auto-backup al salir"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.autoBackup(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setAutoBackup(c, v == 1); }
                });
                filaOpcion(Idioma.t(c, "Fondo animado del lanzador"), Idioma.ta(c, "No", "Sí"), new Valor() {
                    public int leer() { return Ajustes.fondoAnimado(c) ? 1 : 0; }
                    public void poner(int v) { Ajustes.setFondoAnimado(c, v == 1); }
                });
                botonAccion(Idioma.t(c, "📱  Aplicar perfil detectado") + " (" + perfil.nombre + ")", false, () -> {
                    Ajustes.aplicarPerfilDetectado(c);
                    aplicarLive();
                    pintarSeccionMenu();
                    mostrarAvisoMenu(Idioma.t(c, "Perfil aplicado:") + " " + perfil.nombre);
                });
                botonAccion(Idioma.t(c, "↺  Restablecer todos los ajustes"), false, () ->
                        confirmarRestablecer(true, () -> {
                            Ajustes.restablecerTodo(c);
                            aplicarLive();
                        }, "Todos los ajustes restablecidos."));
                break;
            }
        }

        enfocarFilaActual();
        if (overlayMenu != null) {
            overlayMenu.post(() -> {
                if (menuAbierto) enfocarFilaActual();
            });
        }
    }

    private void pintarLogrosMenu() {
        final Context c = this;
        java.util.Map<String, String> st = new java.util.HashMap<>(Ajustes.leerStatsGuardado(c));
        String live = MardestrellaBridge.gameStats();
        if (live != null && !live.isEmpty()) {
            for (String line : live.split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if (!v.isEmpty() && !"0".equals(v)) st.put(k, v);
                }
            }
        }
        List<Ajustes.LogroInfo> logros = Ajustes.leerLogros(c, MardestrellaBridge.achievements());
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
        filaOpcion(Idioma.t(c, "Mostrar logros ocultos"), Idioma.ta(c, "No", "Sí"), new Valor() {
            public int leer() { return Ajustes.mostrarLogrosOcultos(c) ? 1 : 0; }
            public void poner(int v) {
                Ajustes.setMostrarLogrosOcultos(c, v == 1);
                uiHandler.post(JuegoActivity.this::pintarSeccionMenu);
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
            filasMenu.addView(card, lp);
        } else {
            for (Ajustes.LogroInfo a : logros) {
                filaLogro(a);
            }
        }
    }

    private void filaLogro(Ajustes.LogroInfo a) {
        final int idx = itemsMenu.size();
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
            scrollMenu.centrarSuave(row);
        });
        row.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
        });
        itemsMenu.add(new MenuItem(row, null, null, null));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 3);
        lp.bottomMargin = Estilo.dp(this, 3);
        filasMenu.addView(row, lp);
    }

    private void filaInfo(String label, String valor) {
        final int idx = itemsMenu.size();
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
            scrollMenu.centrarSuave(row);
        });
        row.setOnClickListener(v -> {
            filaIndice = idx;
            enfocarFilaActual();
        });
        itemsMenu.add(new MenuItem(row, null, null, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Estilo.dp(this, 3);
        lp.bottomMargin = Estilo.dp(this, 3);
        filasMenu.addView(row, lp);
    }

    private boolean enVistaPrevia() {
        return capaPrevia != null;
    }

    private static boolean vieneDeMando(KeyEvent e) {
        return KeyEvent.isGamepadButton(e.getKeyCode())
                || (e.getSource() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private boolean filaEsOpcion(int i) {
        return i >= 0 && i < itemsMenu.size() && itemsMenu.get(i).onNext != null;
    }

    private void abrirVistaPrevia() {
        if (enVistaPrevia() || overlayMenu == null || !filaEsOpcion(filaIndice)) return;
        capaPrevia = new FrameLayout(this);
        capaPrevia.setOnClickListener(v -> cerrarVistaPrevia()); // tocar la pantalla vuelve al menú

        LinearLayout tarjeta = new LinearLayout(this);
        tarjeta.setOrientation(LinearLayout.VERTICAL);
        tarjeta.setBackground(Estilo.redondeado(Color.argb(205, 10, 15, 30), Estilo.dp(this, 10),
                Estilo.AMBAR, Estilo.dp(this, 1.5f)));
        tarjeta.setPadding(Estilo.dp(this, 20), Estilo.dp(this, 10), Estilo.dp(this, 20), Estilo.dp(this, 8));

        LinearLayout linea = new LinearLayout(this);
        linea.setGravity(Gravity.CENTER_VERTICAL);
        previaNombre = Estilo.texto(this, "", 13f, Estilo.TEXTO, true);
        previaValor = Estilo.texto(this, "", 13f, Estilo.AMBAR, true);
        linea.addView(previaNombre, new LinearLayout.LayoutParams(0, -2, 1f));
        linea.addView(previaValor, new LinearLayout.LayoutParams(-2, -2));
        tarjeta.addView(linea, new LinearLayout.LayoutParams(-1, -2));

        TextView ayuda = Estilo.texto(this, Idioma.t(this, "◀▶ Cambiar   ▲▼ Otra opción   X/Y Original   A/B Volver"),
                10f, Color.rgb(206, 216, 232), false);
        ayuda.setGravity(Gravity.CENTER);
        tarjeta.addView(ayuda, new LinearLayout.LayoutParams(-1, -2));

        int ancho = Math.min(Estilo.dp(this, 420),
                getResources().getDisplayMetrics().widthPixels - Estilo.dp(this, 24));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ancho, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Estilo.dp(this, 14);
        capaPrevia.addView(tarjeta, lp);
        addContentView(capaPrevia, new ViewGroup.LayoutParams(-1, -1));
        overlayMenu.setVisibility(View.INVISIBLE);
        comparandoOriginal = false;
        actualizarVistaPrevia();
        // El juego tiene que dibujar para que se vean los cambios; los controles siguen bloqueados
        try {
            if (mUnityPlayer != null) mUnityPlayer.resume();
        } catch (Throwable ignored) {}
    }

    private void cerrarVistaPrevia() {
        if (!enVistaPrevia()) return;
        if (comparandoOriginal) {
            comparandoOriginal = false;
            if (filtroOverlay != null) filtroOverlay.setVisibility(View.VISIBLE);
            aplicarLive();
        }
        ViewGroup padre = (ViewGroup) capaPrevia.getParent();
        if (padre != null) padre.removeView(capaPrevia);
        capaPrevia = null;
        if (!menuAbierto) return;
        if (overlayMenu != null) overlayMenu.setVisibility(View.VISIBLE);
        try {
            if (mUnityPlayer != null) mUnityPlayer.pause();
        } catch (Throwable ignored) {}
        enfocarFilaActual();
    }

    private void actualizarVistaPrevia() {
        if (!enVistaPrevia() || !filaEsOpcion(filaIndice)) return;
        ViewGroup fila = (ViewGroup) itemsMenu.get(filaIndice).view;
        previaNombre.setText(((TextView) fila.getChildAt(0)).getText());
        previaValor.setText(comparandoOriginal
                ? Idioma.t(this, "ORIGINAL (X/Y volver)")
                : ((TextView) fila.getChildAt(1)).getText());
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
        do {
            filaIndice = (filaIndice + delta + count) % count;
        } while (enVistaPrevia() && !filaEsOpcion(filaIndice));
        if (enVistaPrevia()) actualizarVistaPrevia();
        else enfocarFilaActual();
    }

    private void cambiarFilaActual(int delta) {
        if (itemsMenu.isEmpty() || filaIndice < 0 || filaIndice >= itemsMenu.size()) return;
        if (comparandoOriginal) {
            comparandoOriginal = false;
            if (filtroOverlay != null) filtroOverlay.setVisibility(View.VISIBLE);
            aplicarLive();
        }
        MenuItem it = itemsMenu.get(filaIndice);
        if (delta > 0 && it.onNext != null) it.onNext.run();
        else if (delta < 0 && it.onPrev != null) it.onPrev.run();
        actualizarVistaPrevia();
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
        row.setMinimumHeight(Estilo.dp(this, 42));
        row.setPadding(Estilo.dp(this, 22), Estilo.dp(this, 10), Estilo.dp(this, 22), Estilo.dp(this, 10));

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

    private void pintarSelectorRanuras(boolean guardar) {
        final Context c = this;
        String baseAuto = guardar
                ? ("💾  " + Idioma.t(c, "Guardado rápido (Autoguardado)"))
                : ("⚡  " + Ajustes.descripcionRanura(c, 0));
        botonAccion(baseAuto, true, () -> {
            if (!guardar && !Ajustes.tienePartidasGuardadas(c)) {
                mostrarAvisoMenu(Idioma.t(c, "Esta ranura está vacía."));
                return;
            }
            cerrarMenu();
            if (guardar) MardestrellaBridge.quickSave(-1);
            else cargarDesdeTitulo(0);
        });
        for (int s = 1; s <= 3; s++) {
            final int slot1 = s;
            final boolean existe = Ajustes.buscarArchivoRanura(c, slot1) != null;
            String icono = guardar ? "💾  " : "📂  ";
            botonAccion(icono + Ajustes.descripcionRanura(c, slot1), false, () -> {
                if (!guardar && !existe) {
                    mostrarAvisoMenu(Idioma.t(c, "Esta ranura está vacía."));
                    return;
                }
                cerrarMenu();
                if (guardar) MardestrellaBridge.quickSave(slot1 - 1);
                else cargarDesdeTitulo(slot1);
            });
        }
        botonAccion(Idioma.t(c, "↩  Volver"), false, () -> {
            vistaJuego = 0;
            filaIndice = 0;
            pintarSeccionMenu();
        });
    }

    private int remapXboxKey(int kc) {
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
                if (enVistaPrevia()) cerrarVistaPrevia();
                else if (menuAbierto) manejarBackMenu();
                else toggleMenu();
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
                    if (!enVistaPrevia() && primerPulso && now - ultimoAccionMs >= 90L) {
                        ultimoAccionMs = now;
                        int delta = (kc == KeyEvent.KEYCODE_BUTTON_R1) ? 1 : (SECCIONES.length - 1);
                        seccionMenu = (seccionMenu + delta) % SECCIONES.length;
                        vistaJuego = 0;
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
                        if (enVistaPrevia()) cerrarVistaPrevia();
                        else if (seccionMenu == 1 && vieneDeMando(event) && filaEsOpcion(filaIndice)) abrirVistaPrevia();
                        else activarFilaActual();
                    }
                    return true;
                }
                if (Ajustes.esBotonCancelar(this, kc)) {
                    if (primerPulso) {
                        if (enVistaPrevia()) cerrarVistaPrevia();
                        else manejarBackMenu();
                    }
                    return true;
                }
                if (enVistaPrevia() && (kc == KeyEvent.KEYCODE_BUTTON_X || kc == KeyEvent.KEYCODE_BUTTON_Y)) {
                    if (primerPulso && now - ultimoAccionMs >= 110L) {
                        ultimoAccionMs = now;
                        comparandoOriginal = !comparandoOriginal;
                        if (filtroOverlay != null) {
                            filtroOverlay.setVisibility(comparandoOriginal ? View.GONE : View.VISIBLE);
                        }
                        if (comparandoOriginal) {
                            MardestrellaBridge.previewOriginal(this, true);
                        } else {
                            aplicarLive();
                        }
                        actualizarVistaPrevia();
                    }
                    return true;
                }
            }
            return true;
        }

        // Atajos rápidos de guardado / carga (Select + R1 / Select + L1)
        if (down && primerPulso && selectPulsado && Ajustes.atajosGuardado(this)) {
            if (kc == KeyEvent.KEYCODE_BUTTON_R1) {
                MardestrellaBridge.quickSave(-1);
                mostrarAvisoJuego("💾 " + Idioma.t(this, "Guardado rápido…"));
                return true;
            }
            if (kc == KeyEvent.KEYCODE_BUTTON_L1) {
                if (Ajustes.tienePartidasGuardadas(this)) cargarDesdeTitulo(0);
                else mostrarAvisoJuego(Idioma.t(this, "No hay partidas guardadas todavía."));
                return true;
            }
        }

        // Atajo rápido de Turbo en juego (L3 / R3 / L2)
        if (down && primerPulso) {
            int tk = Ajustes.turboKey(this);
            int targetKey = (tk == 1) ? KeyEvent.KEYCODE_BUTTON_THUMBL
                    : (tk == 2) ? KeyEvent.KEYCODE_BUTTON_THUMBR
                    : (tk == 3) ? KeyEvent.KEYCODE_BUTTON_L2 : -1;
            if (targetKey != -1 && kc == targetKey) {
                int next = (Ajustes.turboMode(this) == 0) ? 2 : 0;
                Ajustes.setTurboMode(this, next);
                MardestrellaBridge.applyExtras(this);
                actualizarHudAuxiliar();
                mostrarAvisoJuego("⚡ Turbo " + Idioma.t(this, Ajustes.TURBO_ES[next]));
                return true;
            }
        }

        if (mUnityPlayer != null && Ajustes.esLayoutInvertido(this)) {
            int remapped = remapXboxKey(kc);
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

    private static float[] rescaleStick(float x, float y, float dz, float sens) {
        float mag = (float) Math.hypot(x, y);
        if (mag <= dz || mag < 1e-5f) return new float[] { 0f, 0f };
        float norm = (mag - dz) / Math.max(0.01f, 1f - dz);
        float scaled = Math.min(1f, norm * sens);
        float k = scaled / mag;
        return new float[] { x * k, y * k };
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event != null) {
            int src = event.getSource();
            boolean esMando = (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    || (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
            if (menuAbierto && esMando) {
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
            if (!menuAbierto && mUnityPlayer != null && esMando && event.getAction() == MotionEvent.ACTION_MOVE) {
                int dzPct = Ajustes.stickDeadzonePct(this);
                int sensPct = Ajustes.stickSensPct(this);
                int pCount = event.getPointerCount();
                if ((dzPct != 15 || sensPct != 100) && pCount > 0) {
                    float dz = dzPct / 100f;
                    float sens = sensPct / 100f;
                    MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[pCount];
                    MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[pCount];
                    for (int i = 0; i < pCount; i++) {
                        props[i] = new MotionEvent.PointerProperties();
                        event.getPointerProperties(i, props[i]);
                        coords[i] = new MotionEvent.PointerCoords();
                        event.getPointerCoords(i, coords[i]);
                        float[] left = rescaleStick(
                                event.getAxisValue(MotionEvent.AXIS_X, i),
                                event.getAxisValue(MotionEvent.AXIS_Y, i),
                                dz, sens);
                        float[] right = rescaleStick(
                                event.getAxisValue(MotionEvent.AXIS_Z, i),
                                event.getAxisValue(MotionEvent.AXIS_RZ, i),
                                dz, sens);
                        coords[i].setAxisValue(MotionEvent.AXIS_X, left[0]);
                        coords[i].setAxisValue(MotionEvent.AXIS_Y, left[1]);
                        coords[i].setAxisValue(MotionEvent.AXIS_Z, right[0]);
                        coords[i].setAxisValue(MotionEvent.AXIS_RZ, right[1]);
                    }
                    MotionEvent remapped = MotionEvent.obtain(
                            event.getDownTime(),
                            event.getEventTime(),
                            event.getAction(),
                            pCount,
                            props,
                            coords,
                            event.getMetaState(),
                            event.getButtonState(),
                            event.getXPrecision(),
                            event.getYPrecision(),
                            event.getDeviceId(),
                            event.getEdgeFlags(),
                            src,
                            event.getFlags());
                    if (remapped != null) {
                        try {
                            return mUnityPlayer.injectEvent(remapped);
                        } finally {
                            remapped.recycle();
                        }
                    }
                }
            }
        }
        return super.dispatchGenericMotionEvent(event);
    }

    // ---- Vibración (portado íntegramente de País Coronario para RG477M / RG Cube / Odin 2 / móviles) ----
    static void setVibracionActiva(boolean activa) {
        vibracionPrefCache = activa;
        if (!activa) detenerVibracion();
    }

    /** Detecta consolas portátiles cuyo motor interno (ERM) suele ser binario on/off (p. ej. RG477M, RG Cube). */
    private static boolean esConsolaVibracionBinaria() {
        if (cacheConsolaBinaria != null) return cacheConsolaBinaria;
        StringBuilder sb = new StringBuilder();
        try {
            if (Build.MANUFACTURER != null) sb.append(Build.MANUFACTURER).append(' ');
            if (Build.BRAND != null) sb.append(Build.BRAND).append(' ');
            if (Build.MODEL != null) sb.append(Build.MODEL).append(' ');
            if (Build.DEVICE != null) sb.append(Build.DEVICE).append(' ');
            if (Build.PRODUCT != null) sb.append(Build.PRODUCT).append(' ');
            if (Build.HARDWARE != null) sb.append(Build.HARDWARE).append(' ');
        } catch (Throwable ignored) {}
        String s = sb.toString().toLowerCase(Locale.ROOT);
        boolean es = s.contains("anbernic") || s.contains("rg477") || s.contains("rg47")
                || s.contains("rgcube") || s.contains("rg cube")
                || s.contains("rg557") || s.contains("rg556") || s.contains("rg406")
                || s.contains("rg405") || s.contains("rg35") || s.contains("retroid")
                || s.contains("trimui") || s.contains("powkiddy");
        cacheConsolaBinaria = es;
        return es;
    }

    /** Vibra tanto los mandos conectados como el motor interno del dispositivo (RG477M, Odin 2, móvil). */
    public static void vibrar(float intensidad, float duracionSeg) {
        vibrar(intensidad, duracionSeg, 0);
    }

    public static void vibrar(float intensidad, float duracionSeg, int motorIndex) {
        JuegoActivity act = instancia;
        if (act == null || !vibracionPrefCache) return;
        vibrarConContext(act, intensidad, duracionSeg, motorIndex, false);
    }

    /** Permite probar la vibración también desde OpcionesActivity (proceso del lanzador). */
    static void probarVibracion(Context ctx) {
        if (ctx == null) return;
        ultimaVibraMs = 0L;
        ultimaVibraInt = 0f;
        motorNivel[0] = 0f;
        motorNivel[1] = 0f;
        motorFinMs[0] = 0L;
        motorFinMs[1] = 0L;
        vibrarConContext(ctx, 1.0f, 0.22f, 0, true);
    }

    /** Resumen breve del soporte de vibración detectado (para Controles). */
    static String diagnosticarVibracion(Context ctx) {
        int mandosMotor = 0;
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                int src = d.getSources();
                if ((src & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
                        && (src & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) {
                    continue;
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    VibratorManager vm = d.getVibratorManager();
                    if (vm != null) {
                        int[] vids = vm.getVibratorIds();
                        if ((vids != null && vids.length > 0) || vm.getDefaultVibrator().hasVibrator()) {
                            mandosMotor++;
                        }
                    }
                } else {
                    @SuppressWarnings("deprecation")
                    Vibrator dv = d.getVibrator();
                    if (dv != null && dv.hasVibrator()) mandosMotor++;
                }
            }
        } catch (Throwable ignored) {}
        boolean sisOk = false;
        boolean ampOk = false;
        if (ctx != null) {
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    VibratorManager svm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                    if (svm != null) {
                        int[] ids = svm.getVibratorIds();
                        if (ids != null && ids.length > 0) {
                            for (int vid : ids) {
                                Vibrator v = svm.getVibrator(vid);
                                if (v != null && v.hasVibrator()) {
                                    sisOk = true;
                                    if (v.hasAmplitudeControl()) ampOk = true;
                                }
                            }
                        }
                        if (!sisOk && svm.getDefaultVibrator().hasVibrator()) {
                            sisOk = true;
                            ampOk = svm.getDefaultVibrator().hasAmplitudeControl();
                        }
                    }
                }
                if (!sisOk) {
                    @SuppressWarnings("deprecation")
                    Vibrator sv = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                    if (sv != null && sv.hasVibrator()) {
                        sisOk = true;
                        ampOk = Build.VERSION.SDK_INT >= 26 && sv.hasAmplitudeControl();
                    }
                }
            } catch (Throwable ignored) {}
        }
        String sis = sisOk ? (esConsolaVibracionBinaria() || !ampOk ? "OK (on/off)" : "OK (amplitud)") : "No";
        return "Motor consola: " + sis + " · Mando con motor: " + mandosMotor;
    }

    static void vibrarConContext(Context ctx, float intensidad, float duracionSeg, int motorIndex, boolean forzarPrueba) {
        if (ctx == null) return;
        int idx = (motorIndex == 1) ? 1 : 0;
        int otro = 1 - idx;
        float clamped = Math.max(0f, Math.min(1f, intensidad));
        long now = SystemClock.uptimeMillis();

        if (!forzarPrueba && clamped <= 0.01f) {
            motorNivel[idx] = 0f;
            motorFinMs[idx] = 0L;
            // No cancelar el motor único de consola si el otro canal sigue activo.
            if (motorNivel[otro] > 0.01f && now < motorFinMs[otro]) {
                return;
            }
            detenerVibracion();
            return;
        }

        // En motores únicos internos, distinguir ligeramente canal fuerte (0) y débil (1) sin caer bajo umbral.
        float scaled = (idx == 1) ? Math.min(1f, Math.max(0.28f, clamped * 0.78f)) : clamped;
        long rawDurMs = (duracionSeg <= 0f) ? 260L : Math.round(duracionSeg * 1000f);
        boolean consolaBinaria = esConsolaVibracionBinaria();
        long minDur = forzarPrueba ? 200L : (consolaBinaria ? (rawDurMs <= 25L ? 44L : 62L) : 24L);
        long durMs = Math.max(minDur, Math.min(2000L, rawDurMs));

        motorNivel[idx] = clamped;
        motorFinMs[idx] = now + durMs;

        // Evitar saturar el motor si el juego llama repetidamente con el mismo nivel
        if (!forzarPrueba && duracionSeg <= 0f && now - ultimaVibraMs < 110L && Math.abs(scaled - ultimaVibraInt) < 0.14f) {
            return;
        }
        ultimaVibraMs = now;
        ultimaVibraInt = scaled;

        int amp = Math.max(48, Math.min(255, Math.round(scaled * 255f)));
        int ampWeak = Math.max(40, Math.min(255, Math.round(clamped * 255f)));
        // Para motores internos ERM/binarios (RG477M, RG Cube, Retroid, etc.) asegurar par máximo para que arranque.
        int ampSistema = (forzarPrueba || consolaBinaria || scaled >= 0.45f)
                ? VibrationEffect.DEFAULT_AMPLITUDE
                : Math.max(185, amp);

        // 1) Mandos físicos (USB / Bluetooth / Odin 2) con soporte de vibrador en InputDevice
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                int src = d.getSources();
                if ((src & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
                        && (src & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) {
                    continue;
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    VibratorManager vm = d.getVibratorManager();
                    if (vm != null) {
                        int[] vids = vm.getVibratorIds();
                        if (vids != null && vids.length >= 2) {
                            Vibrator mv = vm.getVibrator(vids[idx]);
                            dispararVibrador(mv, durMs, idx == 1 ? ampWeak : amp, false);
                        } else if (vids != null && vids.length == 1) {
                            dispararVibrador(vm.getVibrator(vids[0]), durMs, amp, false);
                        } else {
                            dispararVibrador(vm.getDefaultVibrator(), durMs, amp, false);
                        }
                    }
                } else {
                    @SuppressWarnings("deprecation")
                    Vibrator dv = d.getVibrator();
                    dispararVibrador(dv, durMs, amp, false);
                }
            }
        } catch (Throwable ignored) {}

        // 2) Motor interno del sistema (RG477M / RG Cube / Retroid / Odin 2 / móviles).
        //    En API 31+ probamos cada ID de VibratorManager y, si ninguno responde, caemos a VIBRATOR_SERVICE.
        boolean disparoSistema = false;
        Set<Integer> idsUsados = new HashSet<>();
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager svm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (svm != null) {
                    int[] vids = svm.getVibratorIds();
                    if (vids != null && vids.length > 0) {
                        for (int vid : vids) {
                            if (idsUsados.add(vid)) {
                                if (dispararVibrador(svm.getVibrator(vid), durMs, ampSistema, true)) {
                                    disparoSistema = true;
                                }
                            }
                        }
                    }
                    if (!disparoSistema) {
                        Vibrator def = svm.getDefaultVibrator();
                        if (def != null && idsUsados.add(def.getId())) {
                            disparoSistema = dispararVibrador(def, durMs, ampSistema, true);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        if (!disparoSistema) {
            try {
                @SuppressWarnings("deprecation")
                Vibrator sv = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                dispararVibrador(sv, durMs, ampSistema, true);
            } catch (Throwable ignored) {}
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean dispararVibrador(Vibrator v, long durMs, int amp, boolean esSistema) {
        if (v == null || !v.hasVibrator()) return false;
        int effAmp;
        if (esSistema && (esConsolaVibracionBinaria() || !v.hasAmplitudeControl() || amp == VibrationEffect.DEFAULT_AMPLITUDE)) {
            effAmp = VibrationEffect.DEFAULT_AMPLITUDE;
        } else {
            effAmp = (Build.VERSION.SDK_INT >= 26 && v.hasAmplitudeControl())
                    ? amp
                    : VibrationEffect.DEFAULT_AMPLITUDE;
        }

        if (Build.VERSION.SDK_INT >= 33 && esSistema) {
            try {
                VibrationEffect eff = VibrationEffect.createOneShot(durMs, effAmp);
                // USAGE_MEDIA evita bloqueos de "vibración táctil" en Android 14 / MediaTek / Anbernic.
                VibrationAttributes attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA);
                v.vibrate(eff, attrs);
                return true;
            } catch (Throwable ignored) {}
        }
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                VibrationEffect eff = VibrationEffect.createOneShot(durMs, effAmp);
                AudioAttributes aa = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                v.vibrate(eff, aa);
                return true;
            } catch (Throwable ignored) {}
            try {
                v.vibrate(VibrationEffect.createOneShot(durMs, effAmp));
                return true;
            } catch (Throwable ignored) {}
        }
        try {
            v.vibrate(durMs);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void detenerVibracion() {
        JuegoActivity act = instancia;
        motorNivel[0] = 0f;
        motorNivel[1] = 0f;
        motorFinMs[0] = 0L;
        motorFinMs[1] = 0L;
        ultimaVibraMs = 0L;
        ultimaVibraInt = 0f;
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                int src = d.getSources();
                if ((src & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
                        && (src & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) {
                    continue;
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    VibratorManager vm = d.getVibratorManager();
                    if (vm != null) vm.cancel();
                } else {
                    @SuppressWarnings("deprecation")
                    Vibrator dv = d.getVibrator();
                    if (dv != null && dv.hasVibrator()) dv.cancel();
                }
            }
        } catch (Throwable ignored) {}
        if (act == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager svm = (VibratorManager) act.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (svm != null) svm.cancel();
            }
        } catch (Throwable ignored) {}
        try {
            @SuppressWarnings("deprecation")
            Vibrator sv = (Vibrator) act.getSystemService(Context.VIBRATOR_SERVICE);
            if (sv != null && sv.hasVibrator()) sv.cancel();
        } catch (Throwable ignored) {}
    }
}
