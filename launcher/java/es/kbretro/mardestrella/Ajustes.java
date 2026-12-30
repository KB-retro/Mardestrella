package es.kbretro.mardestrella;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Almacenamiento compartido de ajustes (SharedPreferences + mardestrella.ini). */
final class Ajustes {
    private static final String PREFS = "mardestrella_prefs";
    static final String VERSION = "1.0.0";

    // Claves
    private static final String K_ASPECT      = "aspect_mode";        // 0=Auto, 1=4:3, 2=16:9, 3=16:10, 4=3:2
    private static final String K_FOV_IDX     = "fov_idx";            // 0..6 -> 1.00..2.00
    private static final String K_HIDE_BARS   = "hide_cutscene_bars";
    private static final String K_IGNORE_SAFE = "ignore_safe_area";
    private static final String K_STRETCH     = "pixel_stretch";
    private static final String K_FPS         = "target_fps";         // 30 / 60 / 120
    private static final String K_TOUCH       = "touch_mode";         // 0=Auto, 1=Siempre, 2=Desactivados
    private static final String K_VIBRACION   = "vibracion";
    private static final String K_FPS_COUNTER = "fps_counter";
    private static final String K_MUSICA      = "musica_lanzador";
    private static final String K_BSO_URI     = "bso_uri";
    private static final String K_LANGUAGE    = "language";           // 0=Auto, 1=ES, 2=EN
    private static final String K_INTRO_VISTA = "intro_vista";

    static final int[] FOV_X100_VALS = { 100, 110, 120, 135, 150, 175, 200 };
    static final String[] FOV_LABELS = { "1.0x", "1.10x", "1.20x", "1.35x", "1.50x", "1.75x", "2.0x" };
    static final int[] FPS_VALS = { 30, 60, 120 };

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

    static int aspectMode(Context c) { return Math.max(0, Math.min(4, prefs(c).getInt(K_ASPECT, 0))); }
    static void setAspectMode(Context c, int v) { putInt(c, K_ASPECT, Math.max(0, Math.min(4, v))); }

    static int fovIndex(Context c) { return Math.max(0, Math.min(FOV_X100_VALS.length - 1, prefs(c).getInt(K_FOV_IDX, 0))); }
    static int fovX100(Context c) { return FOV_X100_VALS[fovIndex(c)]; }
    static void setFovIndex(Context c, int v) { putInt(c, K_FOV_IDX, Math.max(0, Math.min(FOV_X100_VALS.length - 1, v))); }

    static boolean hideCutsceneBars(Context c) { return prefs(c).getBoolean(K_HIDE_BARS, true); }
    static void setHideCutsceneBars(Context c, boolean v) { putBool(c, K_HIDE_BARS, v); }

    static boolean ignoreSafeArea(Context c) { return prefs(c).getBoolean(K_IGNORE_SAFE, true); }
    static void setIgnoreSafeArea(Context c, boolean v) { putBool(c, K_IGNORE_SAFE, v); }

    static boolean pixelStretch(Context c) { return prefs(c).getBoolean(K_STRETCH, false); }
    static void setPixelStretch(Context c, boolean v) { putBool(c, K_STRETCH, v); }

    static int targetFps(Context c) {
        int v = prefs(c).getInt(K_FPS, 60);
        return (v == 30 || v == 120) ? v : 60;
    }
    static void setTargetFps(Context c, int v) { putInt(c, K_FPS, (v == 30 || v == 120) ? v : 60); }

    static int touchMode(Context c) { return Math.max(0, Math.min(2, prefs(c).getInt(K_TOUCH, 0))); }
    static void setTouchMode(Context c, int v) { putInt(c, K_TOUCH, Math.max(0, Math.min(2, v))); }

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

    /** Calcula la resolución de referencia equivalente según el aspecto y FOV seleccionados. */
    static String resumenResolucion(Context c, int screenW, int screenH) {
        float aspect;
        int mode = aspectMode(c);
        switch (mode) {
            case 1: aspect = 4f / 3f; break;
            case 2: aspect = 16f / 9f; break;
            case 3: aspect = 16f / 10f; break;
            case 4: aspect = 3f / 2f; break;
            default: aspect = (screenH > 0) ? ((float) screenW / screenH) : (16f / 9f); break;
        }
        float mult = fovX100(c) / 100f;
        float baseAR = 640f / 360f;
        int rw, rh;
        if (aspect >= baseAR) {
            rh = Math.max(2, Math.round((360f * mult) / 2f) * 2);
            rw = Math.max(2, Math.round((rh * aspect) / 2f) * 2);
        } else {
            rw = Math.max(2, Math.round((640f * mult) / 2f) * 2);
            rh = Math.max(2, Math.round((rw / aspect) / 2f) * 2);
        }
        return screenW + "×" + screenH + " → Ref " + rw + "×" + rh;
    }
}
