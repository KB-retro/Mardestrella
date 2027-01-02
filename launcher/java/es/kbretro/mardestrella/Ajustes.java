package es.kbretro.mardestrella;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.util.DisplayMetrics;
import android.view.KeyEvent;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Almacenamiento compartido de ajustes (SharedPreferences + mardestrella.ini). */
final class Ajustes {
    private static final String PREFS = "mardestrella_prefs";
    static final String VERSION = "1.0.20";

    // Claves
    private static final String K_ASPECT          = "aspect_mode";        // 0=Auto, 1=4:3, 2=16:9, 3=16:10, 4=3:2, 5=1:1
    private static final String K_FOV_IDX         = "fov_idx";            // 0..5 -> 75..125% (default 3 = 100%)
    private static final String K_HIDE_BARS       = "hide_cutscene_bars";
    private static final String K_IGNORE_SAFE     = "ignore_safe_area";
    private static final String K_STRETCH         = "pixel_stretch";      // true = llenar pantalla (default)
    private static final String K_FPS             = "target_fps";         // 30 / 60 / 120
    private static final String K_TOUCH           = "touch_mode";         // 0=Auto, 1=Siempre, 2=Desactivados
    private static final String K_PAD_LAYOUT      = "pad_layout";         // 0=Nintendo (RG477M estándar), 1=Xbox (A/B y X/Y intercambiados)
    private static final String K_VIBRACION       = "vibracion";
    private static final String K_FPS_COUNTER     = "fps_counter";
    private static final String K_MUSICA          = "musica_lanzador";
    private static final String K_BGM_TRACK       = "bgm_track";          // 0..4
    private static final String K_BSO_URI         = "bso_uri";
    private static final String K_LANGUAGE        = "language";           // 0=Auto, 1=ES, 2=EN
    private static final String K_INTRO_VISTA     = "intro_vista";
    private static final String K_SAFE_MODE       = "safe_mode";
    private static final String K_LAST_VERSION    = "last_version";
    private static final String K_QUICK_LOAD      = "pending_quick_load"; // -1=ninguno, 0=última/auto, 1..4=ranura
    private static final String K_PROFILE_APPLIED = "profile_applied";

    // v1.0.10: Turbo, Auto-backup y Trucos opcionales
    private static final String K_TURBO           = "turbo_mode";         // 0=1x, 1=1.5x, 2=2x, 3=3x
    private static final String K_TURBO_KEY       = "turbo_key";          // 0=Desactivado, 1=L3, 2=R3, 3=L2
    private static final String K_AUTO_BACKUP     = "auto_backup";        // false por defecto
    private static final String K_AUTO_BACKUP_TS  = "auto_backup_ts";
    private static final String K_GOD_MODE        = "cheat_god_mode";
    private static final String K_DMG_MULT        = "cheat_dmg_mult";     // 0=1x, 1=2x, 2=4x, 3=9999
    private static final String K_XP_MULT         = "cheat_xp_mult";      // 0=1x, 1=2x, 2=4x
    private static final String K_GOLD_MULT       = "cheat_gold_mult";    // 0=1x, 1=2x, 2=4x
    private static final String K_INF_MP          = "cheat_inf_mp";
    private static final String K_INF_COMBO       = "cheat_inf_combo";

    // v1.0.12: Ajustes nativos del juego sincronizados (Audio + Brillo)
    private static final String K_VOL_MASTER      = "vol_master";         // 0..10 (x10%)
    private static final String K_VOL_MUSIC       = "vol_music";          // 0..10 (x10%)
    private static final String K_VOL_SFX         = "vol_sfx";            // 0..10 (x10%)
    private static final String K_VOL_AMBIENCE    = "vol_ambience";       // 0..10 (x10%)
    private static final String K_BRIGHTNESS      = "game_brightness";    // 0..10 (50%..150%)

    // v1.0.15: Mostrar logros ocultos en la pestaña Logros
    private static final String K_SHOW_HIDDEN_ACH = "show_hidden_ach";

    // v1.0.16: PostProcess GPU (ColorAdjustments/Bloom), Timed Hits Assist, Stick Deadzone/Sensitivity, Syncthing SAF
    private static final String K_PP_SAT          = "pp_sat";             // 0..5 -> -30..+45 (default 2 = 0%)
    private static final String K_PP_CON          = "pp_con";             // 0..5 -> -20..+30 (default 2 = 0%)
    private static final String K_PP_BLOOM        = "pp_bloom";           // 0..4 -> 0..200% (default 2 = 100%)
    private static final String K_TIMED_HIT       = "timed_hit_assist";   // 0..3
    private static final String K_STICK_DZ        = "stick_deadzone";     // 0..5 -> 5..30% (default 2 = 15%)
    private static final String K_STICK_SENS      = "stick_sens";         // 0..3 -> 75..150% (default 1 = 100%)
    private static final String K_SYNC_TREE_URI   = "sync_tree_uri";
    private static final String K_SYNC_TREE_NAME  = "sync_tree_name";
    private static final String K_FPS60_MIGRATED  = "fps60_por_defecto";
    private static final String K_ANIMATED_BG     = "animated_bg";
    private static final String K_QUICK_SHORTCUTS = "quick_shortcuts";

    // Filtros pixel-art adaptados a Sea of Stars y filtrado URP real
    private static final String K_VISUAL_FILTER   = "visual_filter";      // 0..14
    private static final String K_CRT             = "crt_enabled";
    private static final String K_DITHER          = "dither_enabled";
    private static final String K_UPSCALER        = "upscaler_mode";      // 0..4
    private static final String K_SHARPNESS       = "sharpness";          // 0=Suave, 1=Media, 2=Alta (intensidad filtro)
    private static final String K_RES_SCALE       = "res_scale";          // kept for JNI signature stability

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

    static final String[] BGM_TRACKS_ES = {
            "Guerreros del Solsticio",
            "Cuna de Luna (Mooncradle)",
            "Cascadas de Coral",
            "Puerto de Brisk",
            "Tema de Seraï"
    };

    static final String[] TURBO_ES = { "1x (Normal)", "1.5x (Rápido)", "2x (Turbo)", "3x (Ultra)" };
    static final String[] TURBO_SHORT = { "1x", "1.5x", "2x", "3x" };
    static final String[] TURBO_KEY_ES = { "Desactivado", "L3 (Stick Izq.)", "R3 (Stick Der.)", "L2" };
    static final String[] DMG_MULT_ES = { "1x (Normal)", "2x", "4x", "9999 (Un golpe)" };
    static final String[] XP_MULT_ES = { "1x (Normal)", "2x", "4x" };
    static final String[] GOLD_MULT_ES = { "1x (Normal)", "2x", "4x" };
    static final String[] VOL_ES = { "0%", "10%", "20%", "30%", "40%", "50%", "60%", "70%", "80%", "90%", "100%" };
    static final String[] BRIGHT_ES = {
            "50%", "60%", "70%", "80%", "90%", "100% (Normal)", "110%", "120%", "130%", "140%", "150%"
    };

    static final int[] PP_SAT_VALS = { -30, -15, 0, 15, 30, 45 };
    static final String[] PP_SAT_ES = { "-30%", "-15%", "0% (Normal)", "+15%", "+30%", "+45% (Vívido)" };
    static final int[] PP_CON_VALS = { -20, -10, 0, 10, 20, 30 };
    static final String[] PP_CON_ES = { "-20%", "-10%", "0% (Normal)", "+10%", "+20%", "+30% (OLED)" };
    static final int[] PP_BLOOM_VALS = { 0, 50, 100, 150, 200 };
    static final String[] PP_BLOOM_ES = { "Apagado", "50%", "100% (Normal)", "150%", "200%" };
    static final String[] TIMED_HIT_ES = { "Desactivada", "Vibración de aviso", "Ventana +50% + Vibración", "Automático (100%)" };
    static final int[] STICK_DZ_VALS = { 5, 10, 15, 20, 25, 30 };
    static final String[] STICK_DZ_ES = { "5%", "10%", "15% (Normal)", "20%", "25%", "30%" };
    static final int[] STICK_SENS_VALS = { 75, 100, 125, 150 };
    static final String[] STICK_SENS_ES = { "75% (Suave)", "100% (Normal)", "125% (Rápido)", "150% (Muy rápido)" };

    static final String[] PERFIL_VISUAL_ES = {
            "Personalizado",
            "Original",
            "Retro CRT 4:3",
            "OLED Vívido",
            "Suave / Ilustración",
            "Portátil LCD"
    };

    static final String[] FILTROS_ES = {
            "Original",
            "CRT PVM (Suave)",
            "CRT Trinitron",
            "LCD Portátil",
            "Scanlines Limpias",
            "Solsticio Cálido",
            "Noche Lunar",
            "Dibujo Suave",
            "Acuarela / Ilustración",
            "Anime Vívido",
            "Fantasía 16-bit (SNES)",
            "Cuento Sepia",
            "Alto Contraste OLED",
            "CRT Fósforo Verde",
            "VHS Cinta"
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

    static final class PerfilConsola {
        final String nombre;
        final int aspectMode;
        final int touchMode;
        final int targetFps;
        final boolean ignoreSafeArea;
        final int padLayout;
        PerfilConsola(String nombre, int aspectMode, int touchMode, int targetFps, boolean ignoreSafeArea, int padLayout) {
            this.nombre = nombre;
            this.aspectMode = aspectMode;
            this.touchMode = touchMode;
            this.targetFps = targetFps;
            this.ignoreSafeArea = ignoreSafeArea;
            this.padLayout = padLayout;
        }
    }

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

    static File archivoSlotsCache(Context c) {
        return new File(carpetaDatos(c), "mardestrella_slots.txt");
    }

    static File archivoLogrosCache(Context c) {
        return new File(carpetaDatos(c), "mardestrella_achievements.txt");
    }

    static File archivoAutoBackup(Context c) {
        return new File(carpetaDatos(c), "mardestrella_autobackup.zip");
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

    private static String limpiarLineaIni(String s) {
        if (s == null) return "";
        return s.replace("\r", "").replace("\n", "");
    }

    private static int indiceDe(int[] arr, int val, int fallback) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == val) return i;
        }
        return fallback;
    }

    private static int parche(String version) {
        if (version == null || !version.startsWith("1.0.")) return -1;
        try { return Integer.parseInt(version.substring(4)); } catch (NumberFormatException e) { return -1; }
    }

    static void migrarVersion(Context c) {
        String prev = prefs(c).getString(K_LAST_VERSION, "");
        if (!VERSION.equals(prev)) {
            SharedPreferences.Editor ed = prefs(c).edit()
                    .putString(K_LAST_VERSION, VERSION)
                    .putBoolean(K_SAFE_MODE, false)
                    .putInt(K_QUICK_LOAD, -1);
            // Por número, para que cada versión nueva no vuelva a borrar los ajustes
            final int n = parche(prev);
            if (n < 14) ed.putBoolean(K_AUTO_BACKUP, false);
            if (n < 9) ed.putInt(K_PAD_LAYOUT, 0);
            final boolean conservar = n >= 5;
            // Una sola vez: 60 FPS por defecto; después se respeta lo que se elija
            if (!prefs(c).getBoolean(K_FPS60_MIGRATED, false)) {
                ed.putInt(K_FPS, 60).putBoolean(K_FPS60_MIGRATED, true);
            }
            if (!conservar) {
                ed.putInt(K_FOV_IDX, 3)
                        .putBoolean(K_STRETCH, true)
                        .putInt(K_UPSCALER, 0)
                        .putInt(K_VISUAL_FILTER, 0)
                        .putInt(K_SHARPNESS, 1)
                        .putBoolean(K_CRT, false)
                        .putBoolean(K_DITHER, false)
                        .putInt(K_RES_SCALE, 2);
            } else if (prefs(c).getInt(K_UPSCALER, 0) >= 3) {
                ed.putInt(K_UPSCALER, 2); // Sanitize removed FXAA/SMAA modes to safe Bilinear
            }
            ed.apply();
            if (prev.isEmpty() && !prefs(c).getBoolean(K_PROFILE_APPLIED, false)) {
                aplicarPerfilDetectado(c);
            }
            limpiarUltimoError(c);
            limpiarTrace(c);
            sincronizarIni(c);
        }
    }

    static synchronized void sincronizarIni(Context c) {
        try {
            SharedPreferences p = prefs(c);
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
            sb.append("turboMode=").append(turboMode(c)).append('\n');
            sb.append("damageMult=").append(damageMult(c)).append('\n');
            sb.append("xpMult=").append(xpMult(c)).append('\n');
            sb.append("goldMult=").append(goldMult(c)).append('\n');
            sb.append("godMode=").append(godMode(c) ? 1 : 0).append('\n');
            sb.append("infiniteMp=").append(infiniteMp(c) ? 1 : 0).append('\n');
            sb.append("infiniteComboUlt=").append(infiniteComboUlt(c) ? 1 : 0).append('\n');
            sb.append("volMaster=").append(volMaster(c)).append('\n');
            sb.append("volMusic=").append(volMusic(c)).append('\n');
            sb.append("volSfx=").append(volSfx(c)).append('\n');
            sb.append("volAmbience=").append(volAmbience(c)).append('\n');
            sb.append("brightness=").append(brightnessPct(c)).append('\n');
            sb.append("gameLang=").append(language(c)).append('\n');
            sb.append("ppSaturation=").append(ppSaturation(c)).append('\n');
            sb.append("ppContrast=").append(ppContrast(c)).append('\n');
            sb.append("ppBloomPct=").append(ppBloomPct(c)).append('\n');
            sb.append("timedHitAssist=").append(timedHitAssist(c)).append('\n');
            sb.append("stickDeadzonePct=").append(stickDeadzonePct(c)).append('\n');
            // Claves compartidas entre Launcher (proceso principal) y JuegoActivity (:game)
            sb.append("vibracion=").append(vibracion(c) ? 1 : 0).append('\n');
            sb.append("fpsCounter=").append(fpsCounter(c) ? 1 : 0).append('\n');
            sb.append("musicaLanzador=").append(musicaLanzador(c) ? 1 : 0).append('\n');
            sb.append("bgmTrack=").append(bgmTrack(c)).append('\n');
            sb.append("bsoUri=").append(limpiarLineaIni(bsoUri(c))).append('\n');
            sb.append("turboKey=").append(turboKey(c)).append('\n');
            sb.append("autoBackup=").append(autoBackup(c) ? 1 : 0).append('\n');
            sb.append("stickSensPct=").append(stickSensPct(c)).append('\n');
            sb.append("showHiddenAch=").append(mostrarLogrosOcultos(c) ? 1 : 0).append('\n');
            sb.append("syncTreeUri=").append(limpiarLineaIni(syncTreeUri(c))).append('\n');
            sb.append("syncTreeName=").append(limpiarLineaIni(syncTreeName(c))).append('\n');
            sb.append("introVista=").append(introVista(c) ? 1 : 0).append('\n');
            sb.append("profileApplied=").append(p.getBoolean(K_PROFILE_APPLIED, false) ? 1 : 0).append('\n');
            sb.append("quickLoadSlot=").append(pendingQuickLoad(c)).append('\n');
            sb.append("lastVersion=").append(limpiarLineaIni(p.getString(K_LAST_VERSION, ""))).append('\n');
            sb.append("fps60Migrated=").append(p.getBoolean(K_FPS60_MIGRATED, false) ? 1 : 0).append('\n');
            sb.append("animatedBg=").append(fondoAnimado(c) ? 1 : 0).append('\n');
            sb.append("quickShortcuts=").append(atajosGuardado(c) ? 1 : 0).append('\n');

            byte[] data = sb.toString().getBytes(StandardCharsets.UTF_8);
            File out = archivoIni(c);
            File tmp = new File(out.getParentFile(), "mardestrella.ini.tmp");
            boolean renamed = false;
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(data);
                fos.flush();
                fos.getFD().sync();
            }
            if (tmp.isFile()) {
                renamed = tmp.renameTo(out);
            }
            if (!renamed) {
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(data);
                    fos.flush();
                    fos.getFD().sync();
                }
                if (tmp.exists()) tmp.delete();
            }
        } catch (Throwable ignored) {}
    }

    /** Recarga en la RAM del proceso actual solo las claves presentes en mardestrella.ini (sincronización entre procesos). */
    static synchronized void recargarDesdeIni(Context c) {
        try {
            File f = archivoIni(c);
            if (!f.isFile() || f.length() <= 0) return;
            String raw = leerArchivo(f);
            if (raw == null || raw.isEmpty()) return;

            SharedPreferences.Editor ed = prefs(c).edit();
            boolean changed = false;
            for (String line : raw.split("\n")) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#") || t.startsWith(";") || t.startsWith("[")) continue;
                int eq = t.indexOf('=');
                if (eq <= 0) continue;
                String k = t.substring(0, eq).trim();
                String v = t.substring(eq + 1).trim();
                boolean bv = "1".equals(v) || "true".equalsIgnoreCase(v);
                switch (k) {
                    case "aspectMode":
                        ed.putInt(K_ASPECT, Math.max(0, Math.min(5, parseIntSafe(v))));
                        changed = true;
                        break;
                    case "fovX100": {
                        int idx = indiceDe(FOV_X100_VALS, parseIntSafe(v), -1);
                        if (idx >= 0) { ed.putInt(K_FOV_IDX, idx); changed = true; }
                        break;
                    }
                    case "hideCutsceneBars": ed.putBoolean(K_HIDE_BARS, bv); changed = true; break;
                    case "ignoreSafeArea": ed.putBoolean(K_IGNORE_SAFE, bv); changed = true; break;
                    case "pixelStretch": ed.putBoolean(K_STRETCH, bv); changed = true; break;
                    case "targetFps": {
                        int fps = parseIntSafe(v);
                        ed.putInt(K_FPS, (fps == 30 || fps == 120) ? fps : 60);
                        changed = true;
                        break;
                    }
                    case "touchMode": ed.putInt(K_TOUCH, Math.max(0, Math.min(2, parseIntSafe(v)))); changed = true; break;
                    case "padLayout": ed.putInt(K_PAD_LAYOUT, Math.max(0, Math.min(1, parseIntSafe(v)))); changed = true; break;
                    case "visualFilter": ed.putInt(K_VISUAL_FILTER, Math.max(0, Math.min(FILTROS_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "crtEnabled": ed.putBoolean(K_CRT, bv); changed = true; break;
                    case "ditherEnabled": ed.putBoolean(K_DITHER, bv); changed = true; break;
                    case "upscalerMode": ed.putInt(K_UPSCALER, Math.max(0, Math.min(UPSCALER_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "sharpness": ed.putInt(K_SHARPNESS, Math.max(0, Math.min(INTENSIDAD_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "resScaleIdx": ed.putInt(K_RES_SCALE, 2); changed = true; break;
                    case "turboMode": ed.putInt(K_TURBO, Math.max(0, Math.min(TURBO_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "damageMult": ed.putInt(K_DMG_MULT, Math.max(0, Math.min(DMG_MULT_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "xpMult": ed.putInt(K_XP_MULT, Math.max(0, Math.min(XP_MULT_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "goldMult": ed.putInt(K_GOLD_MULT, Math.max(0, Math.min(GOLD_MULT_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "godMode": ed.putBoolean(K_GOD_MODE, bv); changed = true; break;
                    case "infiniteMp": ed.putBoolean(K_INF_MP, bv); changed = true; break;
                    case "infiniteComboUlt": ed.putBoolean(K_INF_COMBO, bv); changed = true; break;
                    case "volMaster": ed.putInt(K_VOL_MASTER, Math.max(0, Math.min(10, Math.round(parseIntSafe(v) / 10f)))); changed = true; break;
                    case "volMusic": ed.putInt(K_VOL_MUSIC, Math.max(0, Math.min(10, Math.round(parseIntSafe(v) / 10f)))); changed = true; break;
                    case "volSfx": ed.putInt(K_VOL_SFX, Math.max(0, Math.min(10, Math.round(parseIntSafe(v) / 10f)))); changed = true; break;
                    case "volAmbience": ed.putInt(K_VOL_AMBIENCE, Math.max(0, Math.min(10, Math.round(parseIntSafe(v) / 10f)))); changed = true; break;
                    case "brightness": ed.putInt(K_BRIGHTNESS, Math.max(0, Math.min(10, Math.round((parseIntSafe(v) - 50) / 10f)))); changed = true; break;
                    case "gameLang": ed.putInt(K_LANGUAGE, Math.max(0, Math.min(2, parseIntSafe(v)))); changed = true; break;
                    case "ppSaturation": {
                        int idx = indiceDe(PP_SAT_VALS, parseIntSafe(v), -1);
                        if (idx >= 0) { ed.putInt(K_PP_SAT, idx); changed = true; }
                        break;
                    }
                    case "ppContrast": {
                        int idx = indiceDe(PP_CON_VALS, parseIntSafe(v), -1);
                        if (idx >= 0) { ed.putInt(K_PP_CON, idx); changed = true; }
                        break;
                    }
                    case "ppBloomPct": {
                        int idx = indiceDe(PP_BLOOM_VALS, parseIntSafe(v), -1);
                        if (idx >= 0) { ed.putInt(K_PP_BLOOM, idx); changed = true; }
                        break;
                    }
                    case "timedHitAssist": ed.putInt(K_TIMED_HIT, Math.max(0, Math.min(TIMED_HIT_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "stickDeadzonePct": {
                        int idx = indiceDe(STICK_DZ_VALS, parseIntSafe(v), -1);
                        if (idx >= 0) { ed.putInt(K_STICK_DZ, idx); changed = true; }
                        break;
                    }
                    case "vibracion": ed.putBoolean(K_VIBRACION, bv); changed = true; break;
                    case "fpsCounter": ed.putBoolean(K_FPS_COUNTER, bv); changed = true; break;
                    case "musicaLanzador": ed.putBoolean(K_MUSICA, bv); changed = true; break;
                    case "bgmTrack": ed.putInt(K_BGM_TRACK, Math.max(0, Math.min(BGM_TRACKS_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "bsoUri": ed.putString(K_BSO_URI, v); changed = true; break;
                    case "turboKey": ed.putInt(K_TURBO_KEY, Math.max(0, Math.min(TURBO_KEY_ES.length - 1, parseIntSafe(v)))); changed = true; break;
                    case "autoBackup": ed.putBoolean(K_AUTO_BACKUP, bv); changed = true; break;
                    case "stickSensPct": {
                        int idx = indiceDe(STICK_SENS_VALS, parseIntSafe(v), -1);
                        if (idx >= 0) { ed.putInt(K_STICK_SENS, idx); changed = true; }
                        break;
                    }
                    case "showHiddenAch": ed.putBoolean(K_SHOW_HIDDEN_ACH, bv); changed = true; break;
                    case "syncTreeUri": ed.putString(K_SYNC_TREE_URI, v); changed = true; break;
                    case "syncTreeName": ed.putString(K_SYNC_TREE_NAME, v); changed = true; break;
                    case "introVista": ed.putBoolean(K_INTRO_VISTA, bv); changed = true; break;
                    case "profileApplied": ed.putBoolean(K_PROFILE_APPLIED, bv); changed = true; break;
                    case "quickLoadSlot": ed.putInt(K_QUICK_LOAD, Math.max(-1, Math.min(9, parseIntSafe(v)))); changed = true; break;
                    case "lastVersion": ed.putString(K_LAST_VERSION, v); changed = true; break;
                    case "fps60Migrated": ed.putBoolean(K_FPS60_MIGRATED, bv); changed = true; break;
                    case "animatedBg": ed.putBoolean(K_ANIMATED_BG, bv); changed = true; break;
                    case "quickShortcuts": ed.putBoolean(K_QUICK_SHORTCUTS, bv); changed = true; break;
                    default: break;
                }
            }
            if (changed) ed.apply();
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
    static void setBsoUri(Context c, String v) {
        prefs(c).edit().putString(K_BSO_URI, v == null ? "" : v).apply();
        sincronizarIni(c);
    }

    static int language(Context c) { return Math.max(0, Math.min(2, prefs(c).getInt(K_LANGUAGE, 0))); }
    static void setLanguage(Context c, int v) { putInt(c, K_LANGUAGE, Math.max(0, Math.min(2, v))); }

    static boolean introVista(Context c) { return prefs(c).getBoolean(K_INTRO_VISTA, false); }
    static void setIntroVista(Context c, boolean v) {
        prefs(c).edit().putBoolean(K_INTRO_VISTA, v).apply();
        sincronizarIni(c);
    }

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

    /** Busca el archivo de guardado de Sea of Stars para la ranura (0 = más reciente / autoguardado, 1..3 = ranura). */
    static File buscarArchivoRanura(Context c, int slot1Based) {
        if (slot1Based < 0 || slot1Based > 3) return null;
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
        // El juego usa índices 0-based: ranura 1 -> SOS_SaveSlot0.sos.
        // Solo se aceptan los nombres exactos de esa ranura para que dos
        // ranuras no compartan archivo.
        int idx0 = slot1Based - 1;
        String p1 = "SOS_SaveSlot" + idx0 + ".sos";
        String p2 = "SOS_SaveSlot_" + idx0 + ".sos";
        for (File f : found) {
            String n = f.getName();
            if (n.equalsIgnoreCase(p1) || n.equalsIgnoreCase(p2)) return f;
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

    private static final Pattern PAT_LEVEL = Pattern.compile("\"currentLevel\"\\s*:\\s*(\\d+)");
    private static final Pattern PAT_TIME = Pattern.compile("\"playTime\"\\s*:\\s*([0-9.]+)");
    private static final Pattern PAT_SAVES = Pattern.compile("\"saveCount\"\\s*:\\s*(\\d+)");
    private static final Pattern PAT_DEATHS = Pattern.compile("\"deathCount\"\\s*:\\s*(\\d+)");
    private static final Pattern PAT_UNLOCKED = Pattern.compile("\"unlocked\"\\s*:\\s*true");

    private static String formatearTiempo(double seconds) {
        if (seconds <= 0 || seconds > 36000000) return "";
        long totalMin = (long) (seconds / 60.0);
        long h = totalMin / 60;
        long m = totalMin % 60;
        return String.format(Locale.ROOT, "%02dh %02dm", h, m);
    }

    private static Map<String, String> leerCacheRanuras(Context c) {
        Map<String, String> map = new HashMap<>();
        String raw = leerArchivo(archivoSlotsCache(c));
        if (raw == null) return map;
        for (String line : raw.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if (!v.isEmpty()) map.put(k, v);
            }
        }
        return map;
    }

    private static String leerTextoSos(File f) {
        if (f == null || !f.isFile() || f.length() <= 0 || f.length() > 16L * 1024L * 1024L) return null;
        try {
            byte[] head = new byte[4];
            try (FileInputStream fis = new FileInputStream(f)) {
                int r = fis.read(head);
                if (r <= 0) return null;
            }
            InputStream in = new FileInputStream(f);
            boolean isGzip = (head[0] == (byte) 0x1F && head[1] == (byte) 0x8B);
            boolean isZlib = (head[0] == (byte) 0x78 && ((head[1] & 0xFF) == 0x9C || (head[1] & 0xFF) == 0x01 || (head[1] & 0xFF) == 0xDA));
            if (isGzip) in = new GZIPInputStream(in);
            else if (isZlib) in = new InflaterInputStream(in);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (InputStream src = in) {
                byte[] buf = new byte[16384];
                int n;
                int total = 0;
                while ((n = src.read(buf)) > 0 && total < 2 * 1024 * 1024) {
                    baos.write(buf, 0, n);
                    total += n;
                }
            }
            byte[] data = baos.toByteArray();
            if (data.length >= 2 && data[0] == (byte) 0xFF && data[1] == (byte) 0xFE) {
                return new String(data, 2, data.length - 2, StandardCharsets.UTF_16LE);
            }
            if (data.length >= 2 && data[0] == (byte) 0xFE && data[1] == (byte) 0xFF) {
                return new String(data, 2, data.length - 2, StandardCharsets.UTF_16BE);
            }
            return new String(data, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String leerResumenRanura(Context c, int slot1Based) {
        File sos = buscarArchivoRanura(c, slot1Based);
        if (sos == null) return "";
        File cacheFile = archivoSlotsCache(c);
        if (cacheFile.isFile() && cacheFile.lastModified() + 5000L >= sos.lastModified()) {
            Map<String, String> cache = leerCacheRanuras(c);
            String cached = cache.get("slot" + slot1Based);
            if (cached != null && !cached.isEmpty()) return cached;
        }
        String text = leerTextoSos(sos);
        if (text != null && text.length() > 10) {
            StringBuilder sb = new StringBuilder();
            Matcher ml = PAT_LEVEL.matcher(text);
            if (ml.find()) {
                sb.append("Nv.").append(ml.group(1));
            }
            Matcher mt = PAT_TIME.matcher(text);
            if (mt.find()) {
                try {
                    String ft = formatearTiempo(Double.parseDouble(mt.group(1)));
                    if (!ft.isEmpty()) {
                        if (sb.length() > 0) sb.append(" · ");
                        sb.append(ft);
                    }
                } catch (Throwable ignored) {}
            }
            if (sb.length() > 0) return sb.toString();
        }
        return "";
    }

    static Map<String, String> leerStatsGuardado(Context c) {
        Map<String, String> out = new HashMap<>();
        Map<String, String> cache = leerCacheRanuras(c);
        if (cache.containsKey("stats_level")) out.put("level", cache.get("stats_level"));
        if (cache.containsKey("stats_time")) out.put("playTime", cache.get("stats_time"));
        if (cache.containsKey("stats_saves")) out.put("saves", cache.get("stats_saves"));
        if (cache.containsKey("stats_deaths")) out.put("deaths", cache.get("stats_deaths"));
        if (cache.containsKey("stats_zone")) out.put("zone", cache.get("stats_zone"));
        if (cache.containsKey("stats_ach")) out.put("achievements", cache.get("stats_ach"));

        File sos = buscarArchivoRanura(c, 0);
        if (sos != null) {
            String text = leerTextoSos(sos);
            if (text != null && text.length() > 10) {
                if (!out.containsKey("level") || "0".equals(out.get("level"))) {
                    Matcher ml = PAT_LEVEL.matcher(text);
                    if (ml.find()) out.put("level", ml.group(1));
                }
                if (!out.containsKey("playTime") || out.get("playTime").isEmpty()) {
                    Matcher mt = PAT_TIME.matcher(text);
                    if (mt.find()) {
                        try {
                            String ft = formatearTiempo(Double.parseDouble(mt.group(1)));
                            if (!ft.isEmpty()) out.put("playTime", ft);
                        } catch (Throwable ignored) {}
                    }
                }
                if (!out.containsKey("saves") || "0".equals(out.get("saves"))) {
                    Matcher ms = PAT_SAVES.matcher(text);
                    if (ms.find()) out.put("saves", ms.group(1));
                }
                if (!out.containsKey("deaths") || "0".equals(out.get("deaths"))) {
                    Matcher md = PAT_DEATHS.matcher(text);
                    if (md.find()) out.put("deaths", md.group(1));
                }
                if (!out.containsKey("achievements") || out.get("achievements").isEmpty()) {
                    Matcher ma = PAT_UNLOCKED.matcher(text);
                    int ach = 0;
                    while (ma.find()) ach++;
                    if (ach > 0) out.put("achievements", String.valueOf(ach));
                }
            }
        }
        return out;
    }

    static final class LogroInfo {
        final boolean unlocked;
        final int progress;
        final int target;
        final boolean hidden;
        final String title;
        final String desc;
        LogroInfo(boolean unlocked, int progress, int target, boolean hidden, String title, String desc) {
            this.unlocked = unlocked;
            this.progress = progress;
            this.target = target;
            this.hidden = hidden;
            this.title = title;
            this.desc = desc;
        }
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String leerArchivoGrande(File f) {
        if (f == null || !f.isFile() || f.length() <= 0) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            int max = (int) Math.min(f.length(), 65536L);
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

    static List<LogroInfo> leerLogros(Context c, String liveOverride) {
        List<LogroInfo> list = new ArrayList<>();
        String raw = (liveOverride != null && !liveOverride.trim().isEmpty())
                ? liveOverride.trim()
                : leerArchivoGrande(archivoLogrosCache(c));
        if (raw == null || raw.isEmpty()) return list;
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            String[] parts = t.split("\\|", 6);
            if (parts.length < 5) continue;
            boolean unlocked = "1".equals(parts[0].trim());
            int progress = parseIntSafe(parts[1]);
            int target = Math.max(1, parseIntSafe(parts[2]));
            boolean hidden = "1".equals(parts[3].trim());
            String title = parts[4].trim();
            String desc = parts.length >= 6 ? parts[5].trim() : "";
            if (title.isEmpty() || title.contains("::") || title.startsWith("UnknownCategory") || title.startsWith("ACHIEVEMENT_NAME_")) {
                continue;
            }
            if (desc.contains("::") || desc.startsWith("UnknownCategory") || desc.startsWith("ACHIEVEMENT_DESC_")) {
                desc = "";
            }
            list.add(new LogroInfo(unlocked, progress, target, hidden, title, desc));
        }
        return list;
    }

    static String resumenLogrosCorto(Context c) {
        List<LogroInfo> list = leerLogros(c, null);
        if (!list.isEmpty()) {
            int u = 0;
            for (LogroInfo a : list) {
                if (a.unlocked) u++;
            }
            return u + "/" + list.size();
        }
        String cached = leerCacheRanuras(c).get("stats_ach");
        return (cached != null && !cached.isEmpty()) ? cached : "";
    }

    static String descripcionRanura(Context c, int slot1Based) {
        File f = buscarArchivoRanura(c, slot1Based);
        String base = (slot1Based == 0)
                ? Idioma.t(c, "Última partida")
                : (Idioma.t(c, "Ranura") + " " + slot1Based);
        if (f == null) {
            return base + "  —  " + Idioma.t(c, "Vacía");
        }
        String resumen = leerResumenRanura(c, slot1Based);
        if (!resumen.isEmpty()) {
            return base + "  ·  " + resumen;
        }
        String fecha = fechaArchivo(f);
        return fecha.isEmpty() ? base : (base + "  ·  " + fecha);
    }

    // Música del lanzador (0..4)
    static int bgmTrack(Context c) { return Math.max(0, Math.min(BGM_TRACKS_ES.length - 1, prefs(c).getInt(K_BGM_TRACK, 0))); }
    static void setBgmTrack(Context c, int v) {
        prefs(c).edit().putInt(K_BGM_TRACK, Math.max(0, Math.min(BGM_TRACKS_ES.length - 1, v))).apply();
        sincronizarIni(c);
    }

    // Turbo & atajo
    static int turboMode(Context c) { return Math.max(0, Math.min(TURBO_ES.length - 1, prefs(c).getInt(K_TURBO, 0))); }
    static void setTurboMode(Context c, int v) { putInt(c, K_TURBO, Math.max(0, Math.min(TURBO_ES.length - 1, v))); }
    static int turboKey(Context c) { return Math.max(0, Math.min(TURBO_KEY_ES.length - 1, prefs(c).getInt(K_TURBO_KEY, 0))); }
    static void setTurboKey(Context c, int v) { putInt(c, K_TURBO_KEY, Math.max(0, Math.min(TURBO_KEY_ES.length - 1, v))); }

    // Auto-backup al salir / pausar
    static boolean autoBackup(Context c) { return prefs(c).getBoolean(K_AUTO_BACKUP, false); }
    static void setAutoBackup(Context c, boolean v) { putBool(c, K_AUTO_BACKUP, v); }
    static String fechaAutoBackup(Context c) {
        File f = archivoAutoBackup(c);
        if (!f.isFile() || f.length() <= 0) return "";
        return fechaArchivo(f);
    }

    private static void zipSavesRec(File root, File cur, ZipOutputStream zos, int[] count) throws Exception {
        File[] list = cur.listFiles();
        if (list == null) return;
        java.util.Arrays.sort(list); // orden estable: mismas partidas = mismo zip
        byte[] buf = new byte[8192];
        for (File f : list) {
            String n = f.getName();
            if (n.startsWith("mardestrella")) continue;
            if (f.isDirectory()) {
                zipSavesRec(root, f, zos, count);
            } else if (n.endsWith(".sos")) {
                String rel = root.toURI().relativize(f.toURI()).getPath();
                ZipEntry ze = new ZipEntry(rel);
                ze.setTime(f.lastModified()); // mismas partidas = mismo zip
                zos.putNextEntry(ze);
                try (FileInputStream fis = new FileInputStream(f)) {
                    int r;
                    while ((r = fis.read(buf)) > 0) zos.write(buf, 0, r);
                }
                zos.closeEntry();
                count[0]++;
            }
        }
    }

    static int crearAutoBackup(Context c) {
        File root = carpetaDatos(c);
        File target = archivoAutoBackup(c);
        File tmp = new File(root, "mardestrella_autobackup.zip.tmp");
        try {
            int[] count = { 0 };
            try (FileOutputStream fos = new FileOutputStream(tmp);
                 ZipOutputStream zos = new ZipOutputStream(fos)) {
                zipSavesRec(root, root, zos, count);
            }
            if (count[0] > 0) {
                // Sin cambios no se rota, para no expulsar copias antiguas distintas
                if (target.exists() && !mismoContenido(tmp, target)) rotarCopias(c);
                if (target.exists()) target.delete();
                if (tmp.renameTo(target)) {
                    prefs(c).edit().putLong(K_AUTO_BACKUP_TS, System.currentTimeMillis()).apply();
                    sincronizarIni(c);
                    try {
                        if (!syncTreeUri(c).isEmpty()) {
                            guardarEnCarpetaSync(c);
                        }
                    } catch (Throwable ignored) {}
                    return count[0];
                }
            }
            if (tmp.exists()) tmp.delete();
            return 0;
        } catch (Throwable ignored) {
            if (tmp.exists()) tmp.delete();
            return 0;
        }
    }

    static String syncTreeUri(Context c) { return prefs(c).getString(K_SYNC_TREE_URI, ""); }
    static String syncTreeName(Context c) { return prefs(c).getString(K_SYNC_TREE_NAME, ""); }
    static void setSyncTree(Context c, String uriStr, String displayName) {
        prefs(c).edit()
                .putString(K_SYNC_TREE_URI, uriStr == null ? "" : uriStr)
                .putString(K_SYNC_TREE_NAME, displayName == null ? "" : displayName)
                .apply();
        sincronizarIni(c);
    }

    static int guardarEnCarpetaSync(Context c) {
        String uriStr = syncTreeUri(c);
        if (uriStr.isEmpty()) return -1;
        try {
            Uri treeUri = Uri.parse(uriStr);
            String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId);
            ContentResolver cr = c.getContentResolver();

            Map<String, String> existingDocIds = new HashMap<>();
            try (Cursor cur = cr.query(childrenUri,
                    new String[] { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME },
                    null, null, null)) {
                if (cur != null) {
                    while (cur.moveToNext()) {
                        String docId = cur.getString(0);
                        String name = cur.getString(1);
                        if (docId != null && name != null) {
                            existingDocIds.put(name, docId);
                        }
                    }
                }
            }

            List<File> saves = new ArrayList<>();
            escanearSavesRec(carpetaDatos(c), 0, saves);
            if (saves.isEmpty()) {
                File intDir = c.getFilesDir();
                if (intDir != null && !intDir.equals(carpetaDatos(c))) {
                    escanearSavesRec(intDir, 0, saves);
                }
            }
            if (saves.isEmpty()) return 0;

            byte[] buf = new byte[16384];
            int count = 0;
            for (File f : saves) {
                String name = f.getName();
                String existId = existingDocIds.get(name);
                Uri dstUri = (existId != null)
                        ? DocumentsContract.buildDocumentUriUsingTree(treeUri, existId)
                        : DocumentsContract.createDocument(cr, parentDocUri, "application/octet-stream", name);
                if (dstUri == null) continue;
                try (FileInputStream fis = new FileInputStream(f);
                     OutputStream os = cr.openOutputStream(dstUri, "wt")) {
                    if (os == null) continue;
                    int n;
                    while ((n = fis.read(buf)) > 0) os.write(buf, 0, n);
                    os.flush();
                    count++;
                }
            }
            return count;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    static int cargarDesdeCarpetaSync(Context c) {
        String uriStr = syncTreeUri(c);
        if (uriStr.isEmpty()) return -1;
        try {
            Uri treeUri = Uri.parse(uriStr);
            String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId);
            ContentResolver cr = c.getContentResolver();

            File targetDir = carpetaDatos(c);
            List<File> existing = new ArrayList<>();
            escanearSavesRec(targetDir, 0, existing);
            if (!existing.isEmpty() && existing.get(0).getParentFile() != null) {
                targetDir = existing.get(0).getParentFile();
            }
            if (!targetDir.exists()) targetDir.mkdirs();

            byte[] buf = new byte[16384];
            int count = 0;
            try (Cursor cur = cr.query(childrenUri,
                    new String[] { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME },
                    null, null, null)) {
                if (cur == null) return -1;
                while (cur.moveToNext()) {
                    String docId = cur.getString(0);
                    String name = cur.getString(1);
                    if (docId == null || name == null) continue;
                    if (!name.toLowerCase(Locale.ROOT).endsWith(".sos")) continue;
                    if (name.contains("/") || name.contains("\\") || name.contains("..")) continue;
                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    File out = new File(targetDir, name);
                    try (InputStream is = cr.openInputStream(docUri);
                         FileOutputStream fos = new FileOutputStream(out)) {
                        if (is == null) continue;
                        int n;
                        while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                        count++;
                    }
                }
            }
            return count;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static final int COPIAS_AUTO = 5;

    private static File copiaAnterior(Context c, int n) {
        return new File(carpetaDatos(c), "mardestrella_autobackup_" + n + ".zip");
    }

    private static void rotarCopias(Context c) {
        copiaAnterior(c, COPIAS_AUTO - 1).delete();
        for (int n = COPIAS_AUTO - 2; n >= 1; n--) {
            copiaAnterior(c, n).renameTo(copiaAnterior(c, n + 1));
        }
        archivoAutoBackup(c).renameTo(copiaAnterior(c, 1));
    }

    private static boolean mismoContenido(File a, File b) {
        if (a.length() != b.length()) return false;
        try (InputStream x = new java.io.BufferedInputStream(new FileInputStream(a));
             InputStream y = new java.io.BufferedInputStream(new FileInputStream(b))) {
            int v;
            do {
                v = x.read();
                if (v != y.read()) return false;
            } while (v >= 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Copias disponibles, de la más reciente a la más antigua. */
    static java.util.List<File> copiasAutomaticas(Context c) {
        java.util.List<File> out = new java.util.ArrayList<>();
        File actual = archivoAutoBackup(c);
        if (actual.length() > 0) out.add(actual);
        for (int n = 1; n < COPIAS_AUTO; n++) {
            File f = copiaAnterior(c, n);
            if (f.length() > 0) out.add(f);
        }
        File previa = new File(carpetaDatos(c), "mardestrella_antes_restaurar.zip");
        if (previa.length() > 22) out.add(previa); // 22 bytes = zip vacío
        return out;
    }

    static int restaurarCopia(Context c, File elegida) {
        File root = carpetaDatos(c);
        File src = new File(root, "mardestrella_restaurando.tmp");
        try {
            // Se aparta la elegida y se guarda lo actual, por si hay que deshacer
            java.nio.file.Files.copy(elegida.toPath(), src.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            int[] actuales = { 0 };
            File nueva = new File(root, "mardestrella_antes_restaurar.zip.tmp");
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(nueva))) {
                zipSavesRec(root, root, zos, actuales);
            }
            // Sin partidas no hay nada que respaldar; se conserva el respaldo previo
            if (actuales[0] == 0) {
                nueva.delete();
            } else if (!nueva.renameTo(new File(root, "mardestrella_antes_restaurar.zip"))) {
                src.delete();
                return -1;
            }
        } catch (Exception e) {
            return -1;
        }
        if (!src.isFile() || src.length() <= 0) return 0;
        try (FileInputStream fis = new FileInputStream(src);
             ZipInputStream zis = new ZipInputStream(fis)) {
            String rootCanon = root.getCanonicalPath();
            byte[] buf = new byte[8192];
            int count = 0;
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.isDirectory()) continue;
                File out = new File(root, ze.getName());
                if (!out.getCanonicalPath().startsWith(rootCanon + File.separator)) continue; // Zip Slip guard
                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                }
                count++;
            }
            return count;
        } catch (Throwable ignored) {
            return -1;
        } finally {
            src.delete();
        }
    }

    // Trucos opcionales
    static boolean godMode(Context c) { return prefs(c).getBoolean(K_GOD_MODE, false); }
    static void setGodMode(Context c, boolean v) { putBool(c, K_GOD_MODE, v); }

    static int damageMult(Context c) { return Math.max(0, Math.min(DMG_MULT_ES.length - 1, prefs(c).getInt(K_DMG_MULT, 0))); }
    static void setDamageMult(Context c, int v) { putInt(c, K_DMG_MULT, Math.max(0, Math.min(DMG_MULT_ES.length - 1, v))); }

    static int xpMult(Context c) { return Math.max(0, Math.min(XP_MULT_ES.length - 1, prefs(c).getInt(K_XP_MULT, 0))); }
    static void setXpMult(Context c, int v) { putInt(c, K_XP_MULT, Math.max(0, Math.min(XP_MULT_ES.length - 1, v))); }

    static int goldMult(Context c) { return Math.max(0, Math.min(GOLD_MULT_ES.length - 1, prefs(c).getInt(K_GOLD_MULT, 0))); }
    static void setGoldMult(Context c, int v) { putInt(c, K_GOLD_MULT, Math.max(0, Math.min(GOLD_MULT_ES.length - 1, v))); }

    static boolean infiniteMp(Context c) { return prefs(c).getBoolean(K_INF_MP, false); }
    static void setInfiniteMp(Context c, boolean v) { putBool(c, K_INF_MP, v); }

    static boolean infiniteComboUlt(Context c) { return prefs(c).getBoolean(K_INF_COMBO, false); }
    static void setInfiniteComboUlt(Context c, boolean v) { putBool(c, K_INF_COMBO, v); }

    // Autodetección de consola portátil
    static PerfilConsola detectarConsola(Context c) {
        String id = ((Build.MODEL == null ? "" : Build.MODEL) + " "
                + (Build.DEVICE == null ? "" : Build.DEVICE) + " "
                + (Build.PRODUCT == null ? "" : Build.PRODUCT) + " "
                + (Build.MANUFACTURER == null ? "" : Build.MANUFACTURER)).toLowerCase(Locale.ROOT);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels);
        int sh = Math.min(dm.widthPixels, dm.heightPixels);
        float ar = (sh > 0) ? ((float) sw / sh) : (16f / 9f);

        if (id.contains("rg477") || id.contains("rg406") || id.contains("rg405") || id.contains("rg353") || Math.abs(ar - (4f / 3f)) < 0.08f) {
            String nm = id.contains("rg477") ? "Anbernic RG477M (4:3)" : "Portátil 4:3";
            return new PerfilConsola(nm, 1, 2, 60, true, 0);
        }
        if (id.contains("rgcube") || id.contains("rg cube") || id.contains("cube") || id.contains("rgb30") || Math.abs(ar - 1f) < 0.09f) {
            String nm = (id.contains("cube")) ? "Anbernic RG Cube (1:1)" : "Portátil 1:1";
            return new PerfilConsola(nm, 5, 2, 60, true, 0);
        }
        if (id.contains("odin2") || id.contains("odin 2") || id.contains("odin")) {
            return new PerfilConsola("AYN Odin 2 (16:9)", 2, 2, 60, true, 0);
        }
        if (id.contains("retroid") || id.contains("rp4") || id.contains("rp5") || id.contains("rpmini")) {
            int am = id.contains("rpmini") ? 1 : 2;
            return new PerfilConsola("Retroid Pocket", am, 2, 60, true, 0);
        }
        if (Math.abs(ar - 1.5f) < 0.06f) {
            return new PerfilConsola("Pantalla 3:2", 4, 2, 60, true, 0);
        }
        if (Math.abs(ar - 1.6f) < 0.06f) {
            return new PerfilConsola("Tablet / 16:10", 3, 0, 60, true, 0);
        }
        if (ar >= 1.95f) {
            return new PerfilConsola("Smartphone", 0, 0, 60, false, 0);
        }
        return new PerfilConsola("Pantalla 16:9", 2, 0, 60, true, 0);
    }

    static void aplicarPerfilDetectado(Context c) {
        PerfilConsola p = detectarConsola(c);
        prefs(c).edit()
                .putInt(K_ASPECT, p.aspectMode)
                .putInt(K_TOUCH, p.touchMode)
                .putInt(K_FPS, p.targetFps)
                .putBoolean(K_IGNORE_SAFE, p.ignoreSafeArea)
                .putInt(K_PAD_LAYOUT, p.padLayout)
                .putBoolean(K_PROFILE_APPLIED, true)
                .apply();
        sincronizarIni(c);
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

    // v1.0.12: Volúmenes nativos (0..10 -> 0..100%) y Brillo (0..10 -> 50..150%)
    static int volMasterIdx(Context c) { return Math.max(0, Math.min(10, prefs(c).getInt(K_VOL_MASTER, 10))); }
    static int volMaster(Context c) { return volMasterIdx(c) * 10; }
    static void setVolMasterIdx(Context c, int v) { putInt(c, K_VOL_MASTER, Math.max(0, Math.min(10, v))); }

    static int volMusicIdx(Context c) { return Math.max(0, Math.min(10, prefs(c).getInt(K_VOL_MUSIC, 10))); }
    static int volMusic(Context c) { return volMusicIdx(c) * 10; }
    static void setVolMusicIdx(Context c, int v) { putInt(c, K_VOL_MUSIC, Math.max(0, Math.min(10, v))); }

    static int volSfxIdx(Context c) { return Math.max(0, Math.min(10, prefs(c).getInt(K_VOL_SFX, 10))); }
    static int volSfx(Context c) { return volSfxIdx(c) * 10; }
    static void setVolSfxIdx(Context c, int v) { putInt(c, K_VOL_SFX, Math.max(0, Math.min(10, v))); }

    static int volAmbienceIdx(Context c) { return Math.max(0, Math.min(10, prefs(c).getInt(K_VOL_AMBIENCE, 10))); }
    static int volAmbience(Context c) { return volAmbienceIdx(c) * 10; }
    static void setVolAmbienceIdx(Context c, int v) { putInt(c, K_VOL_AMBIENCE, Math.max(0, Math.min(10, v))); }

    static int brightnessIdx(Context c) { return Math.max(0, Math.min(10, prefs(c).getInt(K_BRIGHTNESS, 5))); }
    static int brightnessPct(Context c) { return 50 + brightnessIdx(c) * 10; }
    static void setBrightnessIdx(Context c, int v) { putInt(c, K_BRIGHTNESS, Math.max(0, Math.min(10, v))); }

    // v1.0.16: PostProcess GPU, Timed Hits Assist y ajuste de sticks
    static int ppSaturationIdx(Context c) { return Math.max(0, Math.min(PP_SAT_VALS.length - 1, prefs(c).getInt(K_PP_SAT, 2))); }
    static int ppSaturation(Context c) { return PP_SAT_VALS[ppSaturationIdx(c)]; }
    static void setPpSaturationIdx(Context c, int v) { putInt(c, K_PP_SAT, Math.max(0, Math.min(PP_SAT_VALS.length - 1, v))); }

    static int ppContrastIdx(Context c) { return Math.max(0, Math.min(PP_CON_VALS.length - 1, prefs(c).getInt(K_PP_CON, 2))); }
    static int ppContrast(Context c) { return PP_CON_VALS[ppContrastIdx(c)]; }
    static void setPpContrastIdx(Context c, int v) { putInt(c, K_PP_CON, Math.max(0, Math.min(PP_CON_VALS.length - 1, v))); }

    static int ppBloomIdx(Context c) { return Math.max(0, Math.min(PP_BLOOM_VALS.length - 1, prefs(c).getInt(K_PP_BLOOM, 2))); }
    static int ppBloomPct(Context c) { return PP_BLOOM_VALS[ppBloomIdx(c)]; }
    static void setPpBloomIdx(Context c, int v) { putInt(c, K_PP_BLOOM, Math.max(0, Math.min(PP_BLOOM_VALS.length - 1, v))); }

    static int timedHitAssist(Context c) { return Math.max(0, Math.min(TIMED_HIT_ES.length - 1, prefs(c).getInt(K_TIMED_HIT, 0))); }
    static void setTimedHitAssist(Context c, int v) { putInt(c, K_TIMED_HIT, Math.max(0, Math.min(TIMED_HIT_ES.length - 1, v))); }

    static int stickDeadzoneIdx(Context c) { return Math.max(0, Math.min(STICK_DZ_VALS.length - 1, prefs(c).getInt(K_STICK_DZ, 2))); }
    static int stickDeadzonePct(Context c) { return STICK_DZ_VALS[stickDeadzoneIdx(c)]; }
    static void setStickDeadzoneIdx(Context c, int v) { putInt(c, K_STICK_DZ, Math.max(0, Math.min(STICK_DZ_VALS.length - 1, v))); }

    static int stickSensIdx(Context c) { return Math.max(0, Math.min(STICK_SENS_VALS.length - 1, prefs(c).getInt(K_STICK_SENS, 1))); }
    static int stickSensPct(Context c) { return STICK_SENS_VALS[stickSensIdx(c)]; }
    static void setStickSensIdx(Context c, int v) { putInt(c, K_STICK_SENS, Math.max(0, Math.min(STICK_SENS_VALS.length - 1, v))); }

    static boolean mostrarLogrosOcultos(Context c) { return prefs(c).getBoolean(K_SHOW_HIDDEN_ACH, false); }
    static void setMostrarLogrosOcultos(Context c, boolean v) { putBool(c, K_SHOW_HIDDEN_ACH, v); }

    static boolean fondoAnimado(Context c) { return prefs(c).getBoolean(K_ANIMATED_BG, true); }
    static void setFondoAnimado(Context c, boolean v) { putBool(c, K_ANIMATED_BG, v); }

    static boolean atajosGuardado(Context c) { return prefs(c).getBoolean(K_QUICK_SHORTCUTS, true); }
    static void setAtajosGuardado(Context c, boolean v) { putBool(c, K_QUICK_SHORTCUTS, v); }

    static int detectarPerfilVisual(Context c) {
        int f = visualFilter(c);
        int u = upscalerMode(c);
        int s = sharpness(c);
        boolean crt = crtEnabled(c);
        boolean dither = ditherEnabled(c);
        int sat = ppSaturationIdx(c);
        int con = ppContrastIdx(c);
        int bloom = ppBloomIdx(c);
        if (f == 0 && u == 0 && s == 1 && !crt && !dither && sat == 2 && con == 2 && bloom == 2) return 1;
        if (f == 2 && u == 0 && s == 1 && crt && !dither && sat == 3 && con == 3 && bloom == 2) return 2;
        if (f == 12 && u == 0 && s == 1 && !crt && !dither && sat == 4 && con == 4 && bloom == 3) return 3;
        if (f == 7 && u == 2 && s == 1 && !crt && !dither && sat == 3 && con == 2 && bloom == 2) return 4;
        if (f == 3 && u == 1 && s == 1 && !crt && !dither && sat == 2 && con == 3 && bloom == 2) return 5;
        return 0;
    }

    static void aplicarPerfilVisual(Context c, int preset) {
        SharedPreferences.Editor ed = prefs(c).edit();
        switch (preset) {
            case 1: // Original
                ed.putInt(K_VISUAL_FILTER, 0).putInt(K_UPSCALER, 0).putInt(K_SHARPNESS, 1)
                        .putBoolean(K_CRT, false).putBoolean(K_DITHER, false)
                        .putInt(K_PP_SAT, 2).putInt(K_PP_CON, 2).putInt(K_PP_BLOOM, 2);
                break;
            case 2: // Retro CRT 4:3
                ed.putInt(K_VISUAL_FILTER, 2).putInt(K_UPSCALER, 0).putInt(K_SHARPNESS, 1)
                        .putBoolean(K_CRT, true).putBoolean(K_DITHER, false)
                        .putInt(K_PP_SAT, 3).putInt(K_PP_CON, 3).putInt(K_PP_BLOOM, 2);
                break;
            case 3: // OLED Vívido
                ed.putInt(K_VISUAL_FILTER, 12).putInt(K_UPSCALER, 0).putInt(K_SHARPNESS, 1)
                        .putBoolean(K_CRT, false).putBoolean(K_DITHER, false)
                        .putInt(K_PP_SAT, 4).putInt(K_PP_CON, 4).putInt(K_PP_BLOOM, 3);
                break;
            case 4: // Suave / Ilustración
                ed.putInt(K_VISUAL_FILTER, 7).putInt(K_UPSCALER, 2).putInt(K_SHARPNESS, 1)
                        .putBoolean(K_CRT, false).putBoolean(K_DITHER, false)
                        .putInt(K_PP_SAT, 3).putInt(K_PP_CON, 2).putInt(K_PP_BLOOM, 2);
                break;
            case 5: // Portátil LCD
                ed.putInt(K_VISUAL_FILTER, 3).putInt(K_UPSCALER, 1).putInt(K_SHARPNESS, 1)
                        .putBoolean(K_CRT, false).putBoolean(K_DITHER, false)
                        .putInt(K_PP_SAT, 2).putInt(K_PP_CON, 3).putInt(K_PP_BLOOM, 2);
                break;
            default:
                return;
        }
        ed.apply();
        sincronizarIni(c);
    }

    // Restablecimiento por sección
    static void restablecerJuego(Context c) {
        prefs(c).edit()
                .putInt(K_TURBO, 0)
                .putInt(K_LANGUAGE, 0)
                .apply();
        sincronizarIni(c);
    }

    static void restablecerAudio(Context c) {
        prefs(c).edit()
                .putInt(K_VOL_MASTER, 10)
                .putInt(K_VOL_MUSIC, 10)
                .putInt(K_VOL_SFX, 10)
                .putInt(K_VOL_AMBIENCE, 10)
                .putBoolean(K_MUSICA, true)
                .putInt(K_BGM_TRACK, 0)
                .putString(K_BSO_URI, "")
                .apply();
        sincronizarIni(c);
    }

    static void restablecerSistema(Context c) {
        prefs(c).edit()
                .putInt(K_LANGUAGE, 0)
                .putBoolean(K_AUTO_BACKUP, false)
                .putBoolean(K_ANIMATED_BG, true)
                .putBoolean(K_SHOW_HIDDEN_ACH, false)
                .putBoolean(K_SAFE_MODE, false)
                .apply();
        sincronizarIni(c);
    }

    static void restablecerImagen(Context c) {
        prefs(c).edit()
                .putInt(K_ASPECT, 0)
                .putInt(K_FOV_IDX, 3)
                .putInt(K_BRIGHTNESS, 5)
                .putInt(K_PP_SAT, 2)
                .putInt(K_PP_CON, 2)
                .putInt(K_PP_BLOOM, 2)
                .putBoolean(K_HIDE_BARS, true)
                .putBoolean(K_IGNORE_SAFE, true)
                .putBoolean(K_STRETCH, true)
                .putInt(K_FPS, 60)
                .putBoolean(K_FPS_COUNTER, false)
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
                .putInt(K_TURBO_KEY, 0)
                .putBoolean(K_QUICK_SHORTCUTS, true)
                .putBoolean(K_VIBRACION, true)
                .putInt(K_TIMED_HIT, 0)
                .putInt(K_STICK_DZ, 2)
                .putInt(K_STICK_SENS, 1)
                .apply();
        sincronizarIni(c);
    }

    static void restablecerExtras(Context c) {
        prefs(c).edit()
                .putInt(K_TURBO, 0)
                .putBoolean(K_GOD_MODE, false)
                .putInt(K_DMG_MULT, 0)
                .putInt(K_XP_MULT, 0)
                .putInt(K_GOLD_MULT, 0)
                .putBoolean(K_INF_MP, false)
                .putBoolean(K_INF_COMBO, false)
                .apply();
        sincronizarIni(c);
    }

    static void restablecerTodo(Context c) {
        restablecerJuego(c);
        restablecerImagen(c);
        restablecerAudio(c);
        restablecerControles(c);
        restablecerExtras(c);
        restablecerSistema(c);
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
