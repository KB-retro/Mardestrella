package es.kbretro.mardestrella;

import android.content.Context;
import android.util.Log;

/** Puente JNI hacia libmardestrella.so (ARM64 IL2CPP hooks + URP controls). */
public final class MardestrellaBridge {
    private static final String TAG = "Mardestrella";
    private static boolean cargado;
    private static boolean inicializado;

    static {
        try {
            System.loadLibrary("mardestrella");
            cargado = true;
        } catch (Throwable t) {
            cargado = false;
            Log.e(TAG, "No se pudo cargar libmardestrella.so", t);
        }
    }

    private MardestrellaBridge() {}

    public static boolean disponible() {
        return cargado;
    }

    public static void init(Context c) {
        if (!cargado || inicializado) return;
        try {
            String iniPath = Ajustes.archivoIni(c).getAbsolutePath();
            nativeInit(iniPath);
            inicializado = true;
            apply(c);
        } catch (Throwable t) {
            Log.e(TAG, "Error en nativeInit", t);
        }
    }

    public static void apply(Context c) {
        if (!cargado) return;
        try {
            nativeApplyConfig(
                    Ajustes.aspectMode(c),
                    Ajustes.fovX100(c),
                    Ajustes.hideCutsceneBars(c),
                    Ajustes.ignoreSafeArea(c),
                    Ajustes.pixelStretch(c),
                    Ajustes.targetFps(c),
                    Ajustes.touchMode(c),
                    Ajustes.visualFilter(c),
                    Ajustes.crtEnabled(c),
                    Ajustes.ditherEnabled(c),
                    Ajustes.upscalerMode(c),
                    Ajustes.sharpness(c),
                    Ajustes.resScale(c)
            );
            applyExtras(c);
            applyGameOptions(c);
            applyDisplayTuning(c);
        } catch (Throwable t) {
            Log.e(TAG, "Error en nativeApplyConfig", t);
        }
    }

    public static void applyDisplayTuning(Context c) {
        if (!cargado) return;
        try {
            nativeApplyDisplayTuning(
                    Ajustes.ppSaturation(c),
                    Ajustes.ppContrast(c),
                    Ajustes.ppBloomPct(c),
                    Ajustes.timedHitAssist(c),
                    Ajustes.stickDeadzonePct(c)
            );
        } catch (Throwable t) {
            Log.e(TAG, "Error en nativeApplyDisplayTuning", t);
        }
    }

    /** Alterna temporalmente toda la pestaña Imagen al aspecto original (sin tocar ajustes guardados). */
    public static void previewOriginal(Context c, boolean original) {
        if (!cargado) return;
        if (!original) {
            apply(c);
            return;
        }
        try {
            nativeApplyConfig(
                    0,
                    100,
                    false,
                    false,
                    false,
                    Ajustes.targetFps(c),
                    Ajustes.touchMode(c),
                    0,
                    false,
                    false,
                    0,
                    1,
                    Ajustes.resScale(c)
            );
            nativeApplyDisplayTuning(
                    0,
                    0,
                    100,
                    Ajustes.timedHitAssist(c),
                    Ajustes.stickDeadzonePct(c)
            );
            nativeApplyGameOptions(
                    Ajustes.volMaster(c),
                    Ajustes.volMusic(c),
                    Ajustes.volSfx(c),
                    Ajustes.volAmbience(c),
                    100,
                    Ajustes.language(c)
            );
        } catch (Throwable t) {
            Log.e(TAG, "Error en previewOriginal", t);
        }
    }

    public static void applyGameOptions(Context c) {
        if (!cargado) return;
        try {
            nativeApplyGameOptions(
                    Ajustes.volMaster(c),
                    Ajustes.volMusic(c),
                    Ajustes.volSfx(c),
                    Ajustes.volAmbience(c),
                    Ajustes.brightnessPct(c),
                    Ajustes.language(c)
            );
        } catch (Throwable t) {
            Log.e(TAG, "Error en nativeApplyGameOptions", t);
        }
    }

    public static void applyExtras(Context c) {
        if (!cargado) return;
        try {
            nativeApplyExtras(
                    Ajustes.turboMode(c),
                    Ajustes.damageMult(c),
                    Ajustes.xpMult(c),
                    Ajustes.goldMult(c),
                    Ajustes.godMode(c),
                    Ajustes.infiniteMp(c),
                    Ajustes.infiniteComboUlt(c)
            );
        } catch (Throwable t) {
            Log.e(TAG, "Error en nativeApplyExtras", t);
        }
    }

    public static String status() {
        if (!cargado) return "libmardestrella.so no cargada";
        try {
            return nativeGetStatus();
        } catch (Throwable t) {
            return "error: " + t.getMessage();
        }
    }

    public static String gameStats() {
        if (!cargado) return "";
        try {
            String s = nativeGetGameStats();
            return s != null ? s : "";
        } catch (Throwable t) {
            return "";
        }
    }

    public static String achievements() {
        if (!cargado) return "";
        try {
            String s = nativeGetAchievements();
            return s != null ? s : "";
        } catch (Throwable t) {
            return "";
        }
    }

    public static void setQuickLoad(int slot) {
        if (!cargado) return;
        try { nativeSetQuickLoad(slot); } catch (Throwable t) { Log.e(TAG, "Error en nativeSetQuickLoad", t); }
    }

    /** Fotogramas que lleva dibujados el juego, o -1 si el mod nativo no está cargado. */
    static int frameCount() {
        if (!cargado) return -1;
        try { return nativeGetFrameCount(); } catch (Throwable t) { return -1; }
    }

    public static void quickSave(int slot) {
        if (!cargado) return;
        try { nativeQuickSave(slot); } catch (Throwable t) { Log.e(TAG, "Error en nativeQuickSave", t); }
    }

    public static void quickLoadInGame(int slot) {
        if (!cargado) return;
        try { nativeQuickLoadInGame(slot); } catch (Throwable t) { Log.e(TAG, "Error en nativeQuickLoadInGame", t); }
    }

    public static void healParty() {
        if (!cargado) return;
        try { nativeHealParty(); } catch (Throwable t) { Log.e(TAG, "Error en nativeHealParty", t); }
    }

    public static void setDifficulty(int mode) {
        if (!cargado) return;
        try { nativeSetDifficulty(mode); } catch (Throwable t) { Log.e(TAG, "Error en nativeSetDifficulty", t); }
    }

    public static void setQuickMenuOpen(boolean open) {
        if (!cargado) return;
        try { nativeSetQuickMenuOpen(open); } catch (Throwable t) { Log.e(TAG, "Error en nativeSetQuickMenuOpen", t); }
    }

    private static native void nativeInit(String configPath);
    private static native void nativeApplyConfig(
            int aspectMode,
            int fovX100,
            boolean hideCutsceneBars,
            boolean ignoreSafeArea,
            boolean pixelStretch,
            int targetFps,
            int touchMode,
            int visualFilter,
            boolean crtEnabled,
            boolean ditherEnabled,
            int upscalerMode,
            int sharpness,
            int resScaleIdx
    );
    private static native void nativeApplyExtras(
            int turboMode,
            int damageMult,
            int xpMult,
            int goldMult,
            boolean godMode,
            boolean infiniteMp,
            boolean infiniteComboUlt
    );
    private static native void nativeApplyGameOptions(
            int volMaster,
            int volMusic,
            int volSfx,
            int volAmbience,
            int brightness,
            int gameLang
    );
    private static native int nativeGetFrameCount();
    private static native String nativeGetStatus();
    private static native String nativeGetGameStats();
    private static native String nativeGetAchievements();
    private static native void nativeSetQuickLoad(int slot);
    private static native void nativeQuickSave(int slot);
    private static native void nativeQuickLoadInGame(int slot);
    private static native void nativeHealParty();
    private static native void nativeSetDifficulty(int mode);
    private static native void nativeSetQuickMenuOpen(boolean open);
    private static native void nativeApplyDisplayTuning(
            int sat,
            int contrast,
            int bloomPct,
            int timedHitAssist,
            int stickDeadzonePct
    );
}
