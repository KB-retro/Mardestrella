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
        } catch (Throwable t) {
            Log.e(TAG, "Error en nativeApplyConfig", t);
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

    public static void setQuickLoad(int slot) {
        if (!cargado) return;
        try { nativeSetQuickLoad(slot); } catch (Throwable t) { Log.e(TAG, "Error en nativeSetQuickLoad", t); }
    }

    public static void quickSave(int slot) {
        if (!cargado) return;
        try { nativeQuickSave(slot); } catch (Throwable t) { Log.e(TAG, "Error en nativeQuickSave", t); }
    }

    public static void quickLoadInGame(int slot) {
        if (!cargado) return;
        try { nativeQuickLoadInGame(slot); } catch (Throwable t) { Log.e(TAG, "Error en nativeQuickLoadInGame", t); }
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
    private static native String nativeGetStatus();
    private static native void nativeSetQuickLoad(int slot);
    private static native void nativeQuickSave(int slot);
    private static native void nativeQuickLoadInGame(int slot);
}
