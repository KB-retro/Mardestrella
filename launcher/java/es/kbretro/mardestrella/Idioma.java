package es.kbretro.mardestrella;

import android.content.Context;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Traducciones del lanzador, ajustes y menú rápido (Español / English). */
final class Idioma {
    private static final Map<String, String> EN = new HashMap<>();

    static {
        // Secciones y navegación
        EN.put("Juego", "Game");
        EN.put("Sistema", "System");
        EN.put("Imagen", "Display");
        EN.put("Controles", "Controls");
        EN.put("Créditos", "Credits");
        EN.put("Jugar", "Play");
        EN.put("Opciones", "Options");
        EN.put("Backup", "Backup");
        EN.put("Salir", "Exit");
        EN.put("No", "No");
        EN.put("Sí", "Yes");
        EN.put("Auto", "Auto");
        EN.put("Siempre", "Always");
        EN.put("Desactivados", "Disabled");
        EN.put("Ocultar", "Hide");
        EN.put("Mostrar", "Show");
        EN.put("Nítido", "Sharp");
        EN.put("Estirar", "Stretch");
        EN.put("Auto (Pantalla)", "Auto (Screen)");
        EN.put("4:3 Real", "True 4:3");
        EN.put("Cancelar", "Cancel");
        EN.put("Restablecer", "Reset");
        EN.put("Cerrar", "Close");
        EN.put("Borrar aviso", "Dismiss");

        // Ayudas
        EN.put("◀ ▶ elegir  ·  Ⓐ abrir  ·  Ⓑ salir", "◀ ▶ choose  ·  Ⓐ open  ·  Ⓑ exit");
        EN.put("Ⓐ / ◀ ▶ cambiar  ·  L1 / R1 sección  ·  Ⓑ volver", "Ⓐ / ◀ ▶ change  ·  L1 / R1 section  ·  Ⓑ back");
        EN.put("◀ ▶ elegir  ·  Ⓐ confirmar  ·  Ⓑ cancelar", "◀ ▶ choose  ·  Ⓐ confirm  ·  Ⓑ cancel");
        EN.put("Ⓐ(der) / ◀ ▶ cambiar  ·  L1 / R1 sección  ·  Ⓑ(abj) volver", "Ⓐ(right) / ◀ ▶ change  ·  L1 / R1 section  ·  Ⓑ(bottom) back");
        EN.put("◀ ▶ elegir  ·  Ⓐ(der) abrir  ·  Ⓑ(abj) salir", "◀ ▶ choose  ·  Ⓐ(right) open  ·  Ⓑ(bottom) exit");
        EN.put("◀ ▶ elegir  ·  Ⓐ(der) confirmar  ·  Ⓑ(abj) cancelar", "◀ ▶ choose  ·  Ⓐ(right) confirm  ·  Ⓑ(bottom) cancel");

        // Diálogo salir
        EN.put("¿Quieres salir?", "Exit launcher?");
        EN.put("Se cerrará el lanzador de Mardestrella.", "The Mardestrella launcher will close.");

        // Errores / diagnóstico
        EN.put("⚠ Ver último error", "⚠ View last error");
        EN.put("⚠ Ver diagnóstico", "⚠ View diagnostics");
        EN.put("Último error detectado", "Last detected error");
        EN.put("Diagnóstico del último arranque", "Last launch diagnostics");
        EN.put("🛡 Modo seguro", "🛡 Safe mode");
        EN.put("Modo seguro (sin hooks)", "Safe mode (no hooks)");
        EN.put("Modo seguro activo (sin hooks nativos)", "Safe mode active (native hooks disabled)");
        EN.put("Hooks nativos activados.", "Native hooks activated.");
        EN.put("Modo seguro: reinicia el juego para aplicar.", "Safe mode: restart game to apply.");

        // Opciones - Juego
        EN.put("▶  Jugar ahora", "▶  Play now");
        EN.put("💾  Copias de seguridad (Backup)", "💾  Save Backups");
        EN.put("▶  Reanudar partida", "▶  Resume game");
        EN.put("⌂  Volver al Launcher", "⌂  Back to Launcher");
        EN.put("✕  Salir del juego", "✕  Quit game");

        // Opciones - Sistema
        EN.put("Idioma", "Language");
        EN.put("Contador de FPS", "FPS counter");
        EN.put("Música del lanzador", "Launcher music");
        EN.put("🎵  Elegir música del lanzador (.mp3 / .ogg / .wav)", "🎵  Choose launcher music (.mp3 / .ogg / .wav)");
        EN.put("✕  Quitar música personalizada", "✕  Clear custom music");
        EN.put("✕  Volver a la música del juego", "✕  Restore game music");
        EN.put("Música: desactivada", "Music: off");
        EN.put("Música: sin pista disponible", "Music: no track available");
        EN.put("Música: sin pista seleccionada", "Music: no track selected");
        EN.put("Música: reproduciendo pista personalizada", "Music: playing custom track");
        EN.put("Música: tema de Sea of Stars (del APK)", "Music: Sea of Stars theme (from APK)");

        // Opciones - Imagen
        EN.put("Relación de aspecto", "Aspect ratio");
        EN.put("Zoom / FOV", "Zoom / FOV");
        EN.put("Barras de cinemática", "Cutscene bars");
        EN.put("Ignorar Safe Area", "Ignore Safe Area");
        EN.put("Escalado Pixel-Perfect", "Pixel-Perfect scaling");
        EN.put("Frecuencia objetivo", "Target frame rate");
        EN.put("Los cambios se aplican al instante dentro del juego.", "Changes apply live while playing.");

        // Filtros gráficos y shaders (tipo País Coronario)
        EN.put("Filtro visual", "Visual filter");
        EN.put("Filtro CRT", "CRT filter");
        EN.put("Dithering PSX", "PSX dithering");
        EN.put("Antialiasing / Reescalado", "Antialiasing / Upscaler");
        EN.put("Nitidez FSR / CAS", "FSR / CAS sharpness");
        EN.put("Escala de resolución", "Resolution scale");
        EN.put("Original", "Original");
        EN.put("PSX Retro (Dither)", "PSX Retro (Dither)");
        EN.put("CRT Trinitron", "CRT Trinitron");
        EN.put("VHS Terror 1990", "VHS Horror 1990");
        EN.put("Cine Survival", "Survival Cinema");
        EN.put("Noir (B/N)", "Noir (B&W)");
        EN.put("Visión Nocturna", "Night Vision");
        EN.put("Colores Vivos", "Vivid Colors");
        EN.put("Líneas de escaneo", "Scanlines");
        EN.put("Desactivado", "Disabled");
        EN.put("FXAA", "FXAA");
        EN.put("AMD CAS (Nitidez)", "AMD CAS (Sharpness)");
        EN.put("AMD FSR 1.0", "AMD FSR 1.0");
        EN.put("FXAA + AMD FSR 1.0", "FXAA + AMD FSR 1.0");
        EN.put("Suave", "Soft");
        EN.put("Media", "Medium");
        EN.put("Alta", "High");
        EN.put("Máxima", "Max");
        EN.put("0.5x (Rápido)", "0.5x (Fast)");
        EN.put("0.75x (Equilibrado)", "0.75x (Balanced)");
        EN.put("1.0x (Nativa)", "1.0x (Native)");
        EN.put("1.25x (Nítido)", "1.25x (Sharp)");
        EN.put("1.5x (Ultra)", "1.5x (Ultra)");

        // Opciones - Controles
        EN.put("Controles táctiles", "Touch controls");
        EN.put("Disposición de mando", "Controller layout");
        EN.put("Xbox (A abajo / B der.)", "Xbox (A bottom / B right)");
        EN.put("Nintendo (A der. / B abajo)", "Nintendo (A right / B bottom)");
        EN.put("Xbox: botón inferior confirma · Nintendo: botón derecho confirma (A/B y X/Y intercambiados).", "Xbox: bottom button confirms · Nintendo: right button confirms (A/B & X/Y swapped).");
        EN.put("Vibración", "Vibration");
        EN.put("📳  Probar vibración", "📳  Test vibration");
        EN.put("Oculta los botones en pantalla para consolas portátiles con mando físico.", "Hides on-screen buttons for handhelds with physical controls.");

        // Restablecer
        EN.put("↺  Restablecer esta sección", "↺  Reset this section");
        EN.put("↺  Restablecer todos los ajustes", "↺  Reset all settings");
        EN.put("¿Restablecer esta sección?", "Reset this section?");
        EN.put("Se restaurarán los valores por defecto de esta sección.", "Default values for this section will be restored.");
        EN.put("¿Restablecer todos los ajustes?", "Reset all settings?");
        EN.put("Se restaurarán todos los ajustes a sus valores por defecto.", "All settings will be restored to their default values.");
        EN.put("Ajustes de la sección restablecidos.", "Section settings restored.");
        EN.put("Todos los ajustes restablecidos.", "All settings restored.");

        // Créditos
        EN.put("Agradecimientos especiales a TLin-Y (SeaOfStars_ARFix)", "Special thanks to TLin-Y (SeaOfStars_ARFix)");
        EN.put("Mod fan no oficial (BYO).\nTodos los derechos pertenecen a Sabotage Studio y Playdigious.\nEste repositorio no incluye ningún archivo ni asset con copyright del juego.", "Unofficial fan mod (BYO).\nAll rights belong to Sabotage Studio and Playdigious.\nThis repository contains no copyrighted game files or assets.");

        // Backup
        EN.put("Copias de seguridad", "Save Backups");
        EN.put("Exportar partidas (.zip)", "Export saves (.zip)");
        EN.put("Importar partidas (.zip)", "Import saves (.zip)");
        EN.put("Volver", "Back");
        EN.put("No se encontraron partidas en el almacenamiento de la app.", "No save files were found in app storage.");
        EN.put("Copia exportada correctamente.", "Backup exported successfully.");
        EN.put("Copia importada correctamente.", "Backup imported successfully.");
        EN.put("Error al exportar la copia.", "Failed to export backup.");
        EN.put("Error al importar la copia.", "Failed to import backup.");
    }

    private Idioma() {}

    static boolean esIngles(Context c) {
        int lang = Ajustes.language(c);
        if (lang == 1) return false;
        if (lang == 2) return true;
        String code = Locale.getDefault().getLanguage();
        return code != null && !code.toLowerCase(Locale.ROOT).startsWith("es");
    }

    static String t(Context c, String es) {
        if (es == null) return "";
        if (!esIngles(c)) return es;
        String tr = EN.get(es);
        return tr != null ? tr : es;
    }

    static String[] ta(Context c, String... items) {
        String[] out = new String[items.length];
        for (int i = 0; i < items.length; i++) out[i] = t(c, items[i]);
        return out;
    }

    static String[] opciones(Context c) {
        return new String[] { t(c, "Auto"), "Español", "English" };
    }
}
