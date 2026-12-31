package es.kbretro.mardestrella;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.KeyEvent;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Almacenamiento compartido de ajustes (SharedPreferences + mardestrella.ini). */
final class Ajustes {
    private static final String PREFS = "mardestrella_prefs";
    static final String VERSION = "1.0.9";

    // Claves
    private static final String K_ASPECT        = "aspect_mode";        // 0=Auto, 1=4:3, 2=16:9, 3=16:10, 4=3:2, 5=1:1
    private static final String K_FOV_IDX       = "fov_idx";            // 0..5 -> 75..125% (default 3 = 100%)
    private static final String K_HIDE_BARS     = "hide_cutscene_bars";
    private static final String K_IGNORE_SAFE   = "ignore_safe_area";
    private static final String K_STRETCH       = "pixel_stretch";      // true = llenar pantalla (default)
    private static final String K_FPS           = "target_fps";         // 30 / 60 / 120
    private static final String K_TOUCH         = "touch_mode";         // 0=Auto, 1=Siempre, 2=Desactivados
    private static final String K_PAD_LAYOUT    = "pad_layout";         // 0=Nintendo (RG477M estándar), 1=Xbox (A/B y X/Y intercambiados)
    private static final String K_VIBRACION     = "vibracion";
    private static final String K_FPS_COUNTER   = "fps_counter";
    private static final String K_MUSICA        = "musica_lanzador";
    private static final String K_BSO_URI       = "bso_uri";
    private static final String K_LANGUAGE      = "language";           // 0=Auto, 1=ES, 2=EN
    private static final String K_INTRO_VISTA   = "intro_vista";
    private static final String K_SAFE_MODE     = "safe_mode";
    private static final String K_LAST_VERSION  = "last_version";
    private static final String K_QUICK_LOAD    = "pending_quick_load"; // -1=ninguno, 0=última/auto, 1..4=ranura

    // Filtros pixel-art adaptados a Sea of Stars y filtrado URP real
    private static final String K_VISUAL_FILTER = "visual_filter";      // 0..6
    private static final String K_CRT           = "crt_enabled";
    private static final String K_DITHER        = "dither_enabled";
    private static final String K_UPSCALER      = "upscaler_mode";      // 0=PixelAA, 1=Point, 2=Bilinear
    private static final String K_SHARPNESS     = "sharpness";          // 0=Suave, 1=Media, 2=Alta (intensidad filtro)
    private static final String K_RES_SCALE     = "res_scale";          // kept for JNI signature stability

    static final int[] FOV_X100_VALS = { 75, 83, 91, 100, 111, 125 };
    static final String[] FOV_LABELS_ES = {
            "75% (Amplio 480p)",
            "83% (Semi-amplio)",
            "91% (Equilibrado)",
            "100% (Nativo 360p)",
            "111% (Cercano)",
            "125% (Muy cercano)"
    };
    static final int[] FPS_VALS = { 30, 60, 120 };
    static final String[] PAD_LAYOUT_ES = { "Nintendo (Estándar RG477M)", "Xbox (A/B y X/Y intercambiados)" };

    static final String[] FILTROS_ES = {
            "Original",
            "CRT PVM (Suave)",
            "CRT Trinitron",
            "LCD Portátil",
            "Scanlines Limpias",
            "Solsticio Cálido",
            "Noche Lunar"
    };

    static final String[] UPSCALER_ES = {
            "Pixel-AA (Recomendado)",
            "Píxel Puro (Point)",
            "Suave (Bilineal)"
    };

    static final String[] INTENSIDAD_ES = {
            "Suave",
            "Media",
            "Alta"
    };

    private Ajustes() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static File carpetaDatos(Context c) {
        File ext = c.getExternalFilesDir(null);
        File dir = (ext != null) ? ext : c.getFilesDir();
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    static File archivoIni(Context c) {
        return new File(carpetaDatos(c), "mardestrella.ini");
    }

    static File archivoError(Context c) {
        return new File(carpetaDatos(c), "mardestrella_last_error.txt");
    }

    static File archivoTrace(Context c) {
        return new File(carpetaDatos(c), "mardestrella_trace.txt");
    }

    private static String leerArchivo(File f) {
        if (f == null || !f.isFile() || f.length() <= 0) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            int max = (int) Math.min(f.length(), 16384L);
            byte[] buf = new byte[max];
            int n = 0;
            while (n < max) {
                int r = fis.read(buf, n, max - n);
                if (r <= 0) break;
                n += r;
            }
            String s = new String(buf, 0, n, StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String leerUltimoError(Context c) {
        return leerArchivo(archivoError(c));
    }

    static void limpiarUltimoError(Context c) {
        try {
            File f = archivoError(c);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    static void iniciarTrace(Context c, String msg) {
        try (FileOutputStream fos = new FileOutputStream(archivoTrace(c), false)) {
            fos.write((msg + "\n").getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.getFD().sync();
        } catch (Throwable ignored) {}
    }

    static void anotarTrace(Context c, String msg) {
        try (FileOutputStream fos = new FileOutputStream(archivoTrace(c), true)) {
            fos.write((msg + "\n").getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.getFD().sync();
        } catch (Throwable ignored) {}
    }

    static String leerTrace(Context c) {
        return leerArchivo(archivoTrace(c));
    }

    static void limpiarTrace(Context c) {
        try {
            File f = archivoTrace(c);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    static boolean hayFalloPendiente(Context c) {
        if (leerUltimoError(c) != null) return true;
        String tr = leerTrace(c);
        return tr != null && !tr.contains("CLEAN_EXIT");
    }

    static String resumenDiagnostico(Context c) {
        String err = leerUltimoError(c);
        String tr = leerTrace(c);
        StringBuilder sb = new StringBuilder();
        if (err != null) {
            sb.append(err);
        }
        if (tr != null) {
            if (sb.length() > 0) sb.append("\n\n--- Traza de arranque ---\n");
            else sb.append("La sesión se cerró sin dejar excepción registrada.\n\n--- Traza de arranque ---\n");
            sb.append(tr);
        }
        return sb.length() > 0 ? sb.toString() : "Sin errores registrados.";
    }

    static void migrarVersion(Context c) {
        String prev = prefs(c).getString(K_LAST_VERSION, "");
        if (!VERSION.equals(prev)) {
            SharedPreferences.Editor ed = prefs(c).edit()
                    .putString(K_LAST_VERSION, VERSION)
                    .putBoolean(K_SAFE_MODE, false)
                    .putInt(K_QUICK_LOAD, -1)
                    .putInt(K_PAD_LAYOUT, 0);
            if (!"1.0.5".equals(prev) && !"1.0.6".equals(prev) && !"1.0.7".equals(prev) && !"1.0.8".equals(prev)) {
                ed.putInt(K_FOV_IDX, 3)
                        .putBoolean(K_STRETCH, true)
                        .putInt(K_UPSCALER, 0)
                        .putInt(K_VISUAL_FILTER, 0)
                        .putInt(K_SHARPNESS, 1)
                        .putBoolean(K_CRT, false)
                        .putBoolean(K_DITHER, false)
                        .putInt(K_RES_SCALE, 2);
            }
            ed.apply();
            limpiarUltimoError(c);
            limpiarTrace(c);
            sincronizarIni(c);
        }
    }

    static void sincronizarIni(Context c) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("# Mardestrella v").append(VERSION).append('\n');
            sb.append("aspectMode=").append(aspectMode(c)).append('\n');
            sb.append("fovX100=").append(fovX100(c)).append('\n');
            sb.append("hideCutsceneBars=").append(hideCutsceneBars(c) ? 1 : 0).append('\n');
            sb.append("ignoreSafeArea=").append(ignoreSafeArea(c) ? 1 : 0).append('\n');
            sb.append("pixelStretch=").append(pixelStretch(c) ? 1 : 0).append('\n');
            sb.append("targetFps=").append(targetFps(c)).append('\n');
            sb.append("touchMode=").append(touchMode(c)).append('\n');
            sb.append("padLayout=").append(padLayout(c)).append('\n');
            sb.append("visualFilter=").append(visualFilter(c)).append('\n');
            sb.append("crtEnabled=").append(crtEnabled(c) ? 1 : 0).append('\n');
            sb.append("ditherEnabled=").append(ditherEnabled(c) ? 1 : 0).append('\n');
            sb.append("upscalerMode=").append(upscalerMode(c)).append('\n');
            sb.append("sharpness=").append(sharpness(c)).append('\n');
            sb.append("resScaleIdx=").append(resScale(c)).append('\n');
            int ql = pendingQuickLoad(c);
            if (ql >= 0) {
                sb.append("quickLoadSlot=").append(ql).append('\n');
            }
            File out = archivoIni(c);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
    }

    private static void putInt(Context c, String k, int v) {
        prefs(c).edit().putInt(k, v).apply();
        sincronizarIni(c);
    }

    private static void putBool(Context c, String k, boolean v) {
        prefs(c).edit().putBoolean(k, v).apply();
        sincronizarIni(c);
    }

    static int aspectMode(Context c) { return Math.max(0, Math.min(5, prefs(c).getInt(K_ASPECT, 0))); }
    static void setAspectMode(Context c, int v) { putInt(c, K_ASPECT, Math.max(0, Math.min(5, v))); }

    static int fovIndex(Context c) { return Math.max(0, Math.min(FOV_X100_VALS.length - 1, prefs(c).getInt(K_FOV_IDX, 3))); }
    static int fovX100(Context c) { return FOV_X100_VALS[fovIndex(c)]; }
    static void setFovIndex(Context c, int v) { putInt(c, K_FOV_IDX, Math.max(0, Math.min(FOV_X100_VALS.length - 1, v))); }

    static boolean hideCutsceneBars(Context c) { return prefs(c).getBoolean(K_HIDE_BARS, true); }
    static void setHideCutsceneBars(Context c, boolean v) { putBool(c, K_HIDE_BARS, v); }

    static boolean ignoreSafeArea(Context c) { return prefs(c).getBoolean(K_IGNORE_SAFE, true); }
    static void setIgnoreSafeArea(Context c, boolean v) { putBool(c, K_IGNORE_SAFE, v); }

    static boolean pixelStretch(Context c) { return prefs(c).getBoolean(K_STRETCH, true); }
    static void setPixelStretch(Context c, boolean v) { putBool(c, K_STRETCH, v); }

    static int targetFps(Context c) {
        int v = prefs(c).getInt(K_FPS, 60);
        return (v == 30 || v == 120) ? v : 60;
    }
    static void setTargetFps(Context c, int v) { putInt(c, K_FPS, (v == 30 || v == 120) ? v : 60); }

    static int touchMode(Context c) { return Math.max(0, Math.min(2, prefs(c).getInt(K_TOUCH, 0))); }
    static void setTouchMode(Context c, int v) { putInt(c, K_TOUCH, Math.max(0, Math.min(2, v))); }

    // 0 = Nintendo (estándar físico RG477M: sin invertir A/B ni X/Y), 1 = Xbox (A/B y X/Y intercambiados)
    static int padLayout(Context c) { return Math.max(0, Math.min(1, prefs(c).getInt(K_PAD_LAYOUT, 0))); }
    static void setPadLayout(Context c, int v) { putInt(c, K_PAD_LAYOUT, Math.max(0, Math.min(1, v))); }
    static boolean esLayoutInvertido(Context c) { return padLayout(c) == 1; }

    static boolean esBotonConfirmar(Context c, int kc) {
        int btn = esLayoutInvertido(c) ? KeyEvent.KEYCODE_BUTTON_B : KeyEvent.KEYCODE_BUTTON_A;
        return kc == btn
                || kc == KeyEvent.KEYCODE_DPAD_CENTER
                || kc == KeyEvent.KEYCODE_ENTER
                || kc == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    static boolean esBotonCancelar(Context c, int kc) {
        int btn = esLayoutInvertido(c) ? KeyEvent.KEYCODE_BUTTON_A : KeyEvent.KEYCODE_BUTTON_B;
        return kc == btn || kc == KeyEvent.KEYCODE_ESCAPE;
    }

    static String ayudaOpciones(Context c) {
        return Idioma.t(c, "Ⓐ / ◀ ▶ cambiar  ·  L1 / R1 sección  ·  Ⓑ volver");
    }

    static String ayudaLanzador(Context c) {
        return Idioma.t(c, "◀ ▶ elegir  ·  Ⓐ abrir  ·  Ⓑ salir");
    }

    static String ayudaSalir(Context c) {
        return Idioma.t(c, "◀ ▶ elegir  ·  Ⓐ confirmar  ·  Ⓑ cancelar");
    }

    static boolean vibracion(Context c) { return prefs(c).getBoolean(K_VIBRACION, true); }
    static void setVibracion(Context c, boolean v) { putBool(c, K_VIBRACION, v); }

    static boolean fpsCounter(Context c) { return prefs(c).getBoolean(K_FPS_COUNTER, false); }
    static void setFpsCounter(Context c, boolean v) { putBool(c, K_FPS_COUNTER, v); }

    static boolean musicaLanzador(Context c) { return prefs(c).getBoolean(K_MUSICA, true); }
    static void setMusicaLanzador(Context c, boolean v) { putBool(c, K_MUSICA, v); }

    static String bsoUri(Context c) { return prefs(c).getString(K_BSO_URI, ""); }
    static void setBsoUri(Context c, String v) { prefs(c).edit().putString(K_BSO_URI, v == null ? "" : v).apply(); }

    static int language(Context c) { return Math.max(0, Math.min(2, prefs(c).getInt(K_LANGUAGE, 0))); }
    static void setLanguage(Context c, int v) { putInt(c, K_LANGUAGE, Math.max(0, Math.min(2, v))); }

    static boolean introVista(Context c) { return prefs(c).getBoolean(K_INTRO_VISTA, false); }
    static void setIntroVista(Context c, boolean v) { prefs(c).edit().putBoolean(K_INTRO_VISTA, v).apply(); }

    // Modo seguro eliminado: los hooks nativos se ejecutan siempre.
    static boolean safeMode(Context c) { return false; }
    static void setSafeMode(Context c, boolean v) {}

    static int pendingQuickLoad(Context c) { return prefs(c).getInt(K_QUICK_LOAD, -1); }
    static void setPendingQuickLoad(Context c, int slot) {
        prefs(c).edit().putInt(K_QUICK_LOAD, slot).commit();
        sincronizarIni(c);
    }

    private static void escanearSavesRec(File dir, int depth, java.util.List<File> out) {
        if (dir == null || !dir.isDirectory() || depth > 3) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) {
                escanearSavesRec(f, depth + 1, out);
            } else {
                String n = f.getName();
                if (n.endsWith(".sos") && (n.startsWith("SOS_SaveSlot") || n.startsWith("Autosave_")) && f.length() > 0) {
                    out.add(f);
                }
            }
        }
    }

    /** Busca el archivo de guardado de Sea of Stars para la ranura (0 = más reciente / autoguardado, 1..4 = ranura). */
    static File buscarArchivoRanura(Context c, int slot1Based) {
        java.util.List<File> found = new java.util.ArrayList<>();
        escanearSavesRec(carpetaDatos(c), 0, found);
        if (found.isEmpty()) {
            File intDir = c.getFilesDir();
            if (intDir != null && !intDir.equals(carpetaDatos(c))) {
                escanearSavesRec(intDir, 0, found);
            }
        }
        if (slot1Based == 0) {
            File newest = null;
            for (File f : found) {
                if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
            }
            return newest;
        }
        int idx0 = slot1Based - 1;
        String p1 = "SOS_SaveSlot" + idx0 + ".sos";
        String p2 = "SOS_SaveSlot_" + idx0 + ".sos";
        String p3 = "SOS_SaveSlot" + slot1Based + ".sos";
        for (File f : found) {
            String n = f.getName();
            if (n.equalsIgnoreCase(p1) || n.equalsIgnoreCase(p2)) return f;
        }
        for (File f : found) {
            if (f.getName().equalsIgnoreCase(p3)) return f;
        }
        return null;
    }

    static boolean tienePartidasGuardadas(Context c) {
        return buscarArchivoRanura(c, 0) != null;
    }

    static String fechaArchivo(File f) {
        if (f == null || !f.isFile()) return "";
        try {
            return new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(new Date(f.lastModified()));
        } catch (Throwable ignored) {
            return "";
        }
    }

    static String descripcionRanura(Context c, int slot1Based) {
        File f = buscarArchivoRanura(c, slot1Based);
        String base = (slot1Based == 0)
                ? Idioma.t(c, "Última partida")
                : (Idioma.t(c, "Ranura") + " " + slot1Based);
        if (f == null) {
            return base + "  —  " + Idioma.t(c, "Vacía");
        }
        String fecha = fechaArchivo(f);
        return fecha.isEmpty() ? base : (base + "  ·  " + fecha);
    }

    static int visualFilter(Context c) { return Math.max(0, Math.min(FILTROS_ES.length - 1, prefs(c).getInt(K_VISUAL_FILTER, 0))); }
    static void setVisualFilter(Context c, int v) { putInt(c, K_VISUAL_FILTER, Math.max(0, Math.min(FILTROS_ES.length - 1, v))); }

    static boolean crtEnabled(Context c) { return prefs(c).getBoolean(K_CRT, false); }
    static void setCrtEnabled(Context c, boolean v) { putBool(c, K_CRT, v); }

    static boolean ditherEnabled(Context c) { return prefs(c).getBoolean(K_DITHER, false); }
    static void setDitherEnabled(Context c, boolean v) { putBool(c, K_DITHER, v); }

    static int upscalerMode(Context c) { return Math.max(0, Math.min(UPSCALER_ES.length - 1, prefs(c).getInt(K_UPSCALER, 0))); }
    static void setUpscalerMode(Context c, int v) { putInt(c, K_UPSCALER, Math.max(0, Math.min(UPSCALER_ES.length - 1, v))); }

    static int sharpness(Context c) { return Math.max(0, Math.min(INTENSIDAD_ES.length - 1, prefs(c).getInt(K_SHARPNESS, 1))); }
    static void setSharpness(Context c, int v) { putInt(c, K_SHARPNESS, Math.max(0, Math.min(INTENSIDAD_ES.length - 1, v))); }

    static int resScale(Context c) { return 2; }
    static void setResScale(Context c, int v) { putInt(c, K_RES_SCALE, 2); }

    // Restablecimiento por sección
    static void restablecerSistema(Context c) {
        prefs(c).edit()
                .putInt(K_LANGUAGE, 0)
                .putBoolean(K_FPS_COUNTER, false)
                .putBoolean(K_MUSICA, true)
                .putString(K_BSO_URI, "")
                .putBoolean(K_SAFE_MODE, false)
                .apply();
        sincronizarIni(c);
    }

    static void restablecerImagen(Context c) {
        prefs(c).edit()
                .putInt(K_ASPECT, 0)
                .putInt(K_FOV_IDX, 3)
                .putBoolean(K_HIDE_BARS, true)
                .putBoolean(K_IGNORE_SAFE, true)
                .putBoolean(K_STRETCH, true)
                .putInt(K_FPS, 60)
                .putInt(K_VISUAL_FILTER, 0)
                .putBoolean(K_CRT, false)
                .putBoolean(K_DITHER, false)
                .putInt(K_UPSCALER, 0)
                .putInt(K_SHARPNESS, 1)
                .putInt(K_RES_SCALE, 2)
                .apply();
        sincronizarIni(c);
    }

    static void restablecerControles(Context c) {
        prefs(c).edit()
                .putInt(K_TOUCH, 0)
                .putInt(K_PAD_LAYOUT, 0)
                .putBoolean(K_VIBRACION, true)
                .apply();
        sincronizarIni(c);
    }

    static void restablecerTodo(Context c) {
        restablecerSistema(c);
        restablecerImagen(c);
        restablecerControles(c);
    }

    private static int roundToEven(float v) {
        return Math.max(2, Math.round(v / 2f) * 2);
    }

    private static float targetAspect(Context c, int screenW, int screenH) {
        switch (aspectMode(c)) {
            case 1: return 4f / 3f;
            case 2: return 16f / 9f;
            case 3: return 16f / 10f;
            case 4: return 3f / 2f;
            case 5: return 1f;
            default: return (screenH > 0) ? ((float) screenW / screenH) : (16f / 9f);
        }
    }

    /** Altura vertical exacta del offscreen RT (1:1 con la UI) para alinear filtros pixel-art sin moiré. */
    static int gameRefHeight(Context c) {
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels);
        int sh = Math.min(dm.widthPixels, dm.heightPixels);
        float aspect = targetAspect(c, sw, sh);
        if (Math.abs(aspect - 1f) < 0.01f) {
            return 640;
        }
        if (Math.abs(aspect - (4f / 3f)) < 0.01f) {
            return 480;
        }
        if (aspect >= (640f / 360f)) {
            return 360;
        }
        return roundToEven(640f / aspect);
    }

    /** Calcula la resolución del offscreen RT (1:1 con UI) y el porcentaje de zoom de cámara. */
    static String resumenResolucion(Context c, int screenW, int screenH) {
        float aspect = targetAspect(c, screenW, screenH);
        int uw, uh;
        if (Math.abs(aspect - 1f) < 0.01f) {
            uw = 640;
            uh = 640;
        } else if (Math.abs(aspect - (4f / 3f)) < 0.01f) {
            uw = 640;
            uh = 480;
        } else if (aspect >= (640f / 360f)) {
            uw = roundToEven(360f * aspect);
            uh = 360;
        } else {
            uw = 640;
            uh = roundToEven(640f / aspect);
        }
        return screenW + "×" + screenH + " → RT " + uw + "×" + uh + " · Zoom " + fovX100(c) + "%";
    }
}
