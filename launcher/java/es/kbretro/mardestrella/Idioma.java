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
        EN.put("1:1 (Cuadrado)", "1:1 (Square)");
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
        EN.put("Zoom de cámara", "Camera zoom");
        EN.put("Filtrado de píxel", "Pixel filtering");
        EN.put("Ajuste de pantalla", "Screen fit");
        EN.put("Escala entera (Bordes)", "Integer scale (Borders)");
        EN.put("Llenar pantalla", "Fill screen");
        EN.put("Intensidad del filtro", "Filter intensity");
        EN.put("Barras de cinemática", "Cutscene bars");
        EN.put("Ignorar Safe Area", "Ignore Safe Area");
        EN.put("Escalado Pixel-Perfect", "Pixel-Perfect scaling");
        EN.put("Frecuencia objetivo", "Target frame rate");
        EN.put("Los cambios se aplican al instante dentro del juego.", "Changes apply live while playing.");

        // Zoom Sea of Stars
        EN.put("75% (Amplio 480p)", "75% (Wide 480p)");
        EN.put("83% (Semi-amplio)", "83% (Semi-wide)");
        EN.put("91% (Equilibrado)", "91% (Balanced)");
        EN.put("100% (Nativo 360p)", "100% (Native 360p)");
        EN.put("111% (Cercano)", "111% (Close)");
        EN.put("125% (Muy cercano)", "125% (Closer)");

        // Filtros pixel-art adaptados a Sea of Stars
        EN.put("Filtro visual", "Visual filter");
        EN.put("Original", "Original");
        EN.put("CRT PVM (Suave)", "CRT PVM (Soft)");
        EN.put("CRT Trinitron", "CRT Trinitron");
        EN.put("LCD Portátil", "Handheld LCD");
        EN.put("Scanlines Limpias", "Clean Scanlines");
        EN.put("Solsticio Cálido", "Warm Solstice");
        EN.put("Noche Lunar", "Lunar Night");
        EN.put("Pixel-AA (Recomendado)", "Pixel-AA (Recommended)");
        EN.put("Píxel Puro (Point)", "Sharp Pixel (Point)");
        EN.put("Suave (Bilineal)", "Soft (Bilinear)");
        EN.put("Suave", "Soft");
        EN.put("Media", "Medium");
        EN.put("Alta", "High");

        // Opciones - Controles
        EN.put("Controles táctiles", "Touch controls");
        EN.put("Disposición de mando", "Controller layout");
        EN.put("Nintendo (Estándar RG477M)", "Nintendo (RG477M Standard)");
        EN.put("Xbox (A/B y X/Y intercambiados)", "Xbox (A/B & X/Y swapped)");
        EN.put("Xbox (A abajo / B der.)", "Xbox (A bottom / B right)");
        EN.put("Nintendo (A der. / B abajo)", "Nintendo (A right / B bottom)");
        EN.put("Vibración", "Vibration");
        EN.put("📳  Probar vibración", "📳  Test vibration");

        // Guardado / Carga / Inicio rápido / Intro
        EN.put("Inicio rápido", "Quick Load");
        EN.put("Inicio rápido (sin partidas)", "Quick Load (no saves)");
        EN.put("⚡  Inicio rápido (última partida)", "⚡  Quick Load (latest save)");
        EN.put("💾  Guardar partida", "💾  Save game");
        EN.put("📂  Cargar partida", "📂  Load game");
        EN.put("Guardado rápido (Autoguardado)", "Quick Save (Autosave)");
        EN.put("Última partida", "Latest save");
        EN.put("Ranura", "Slot");
        EN.put("Vacía", "Empty");
        EN.put("Esta ranura está vacía.", "This slot is empty.");
        EN.put("No hay partidas guardadas todavía.", "No save files found yet.");
        EN.put("↩  Volver", "↩  Back");
        EN.put("Ⓑ Saltar", "Ⓑ Skip");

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

        // v1.0.10: Turbo, Música, Auto-backup, Perfil, Trucos y Estadísticas
        EN.put("Extras", "Extras");
        EN.put("Velocidad Turbo", "Turbo speed");
        EN.put("Atajo Turbo", "Turbo hotkey");
        EN.put("1x (Normal)", "1x (Normal)");
        EN.put("1.5x (Rápido)", "1.5x (Fast)");
        EN.put("2x (Turbo)", "2x (Turbo)");
        EN.put("3x (Ultra)", "3x (Ultra)");
        EN.put("Desactivado", "Disabled");
        EN.put("L3 (Stick Izq.)", "L3 (Left Stick)");
        EN.put("R3 (Stick Der.)", "R3 (Right Stick)");
        EN.put("Pista de música", "Music track");
        EN.put("Guerreros del Solsticio", "Solstice Warriors");
        EN.put("Cuna de Luna (Mooncradle)", "Mooncradle");
        EN.put("Cascadas de Coral", "Coral Cascades");
        EN.put("Puerto de Brisk", "Brisk Port");
        EN.put("Tema de Seraï", "Seraï's Theme");
        EN.put("Auto-backup al salir", "Auto-backup on exit");
        EN.put("Auto-backup", "Auto-backup");
        EN.put("Sin copia", "No backup");
        EN.put("⚡  Restaurar copia automática", "⚡  Restore auto-backup");
        EN.put("⚡  Crear copia automática ahora", "⚡  Create auto-backup now");
        EN.put("Copia automática restaurada.", "Auto-backup restored.");
        EN.put("Copia automática creada.", "Auto-backup created.");
        EN.put("No hay copia automática todavía.", "No auto-backup exists yet.");
        EN.put("Error al restaurar la copia automática.", "Failed to restore auto-backup.");
        EN.put("📱  Aplicar perfil detectado", "📱  Apply detected profile");
        EN.put("Perfil aplicado:", "Profile applied:");
        EN.put("★  Trucos y ayudas", "★  Cheats & assists");
        EN.put("🏆  Estadísticas y logros", "🏆  Stats & achievements");
        EN.put("♥  Curar grupo al 100% (HP y MP)", "♥  Full heal party (HP & MP)");
        EN.put("Invencibilidad (Sin daño)", "Invincibility (No damage)");
        EN.put("Multiplicador de daño", "Damage multiplier");
        EN.put("Multiplicador de EXP", "XP multiplier");
        EN.put("Multiplicador de Oro", "Gold multiplier");
        EN.put("9999 (Un golpe)", "9999 (One-hit)");
        EN.put("MP infinito", "Infinite MP");
        EN.put("Combo y Definitiva infinitos", "Infinite Combo & Ultimate");
        EN.put("Reliquias / Dificultad", "Relics / Difficulty");
        EN.put("Historia (Fácil)", "Story (Easy)");
        EN.put("Normal", "Normal");
        EN.put("Difícil", "Hard");
        EN.put("Quitar reliquias", "Disable all relics");
        EN.put("↺  Restablecer trucos y Turbo", "↺  Reset cheats & Turbo");
        EN.put("Zona actual", "Current zone");
        EN.put("Nivel del grupo", "Party level");
        EN.put("Tiempo jugado", "Play time");
        EN.put("Guardados / Derrotas", "Saves / Deaths");
        EN.put("Logros desbloqueados", "Achievements unlocked");
        EN.put("Consola detectada", "Detected device");
        EN.put("Resolución / Turbo", "Resolution / Turbo");

        // v1.0.12: Logros + Audio/Brillo/Idioma sincronizados
        EN.put("Logros", "Achievements");
        EN.put("Logro oculto", "Hidden achievement");
        EN.put("Completado", "Unlocked");
        EN.put("Inicia una partida para sincronizar los logros de Sea of Stars.", "Launch a game to sync Sea of Stars achievements.");
        EN.put("Audio", "Audio");
        EN.put("Brillo", "Brightness");
        EN.put("100% (Normal)", "100% (Normal)");
        EN.put("Volumen general", "Master volume");
        EN.put("Volumen de la música", "Music volume");
        EN.put("Volumen de los efectos", "SFX volume");
        EN.put("Volumen ambiental", "Ambience volume");
        EN.put("★  Créditos", "★  Credits");

        // v1.0.15: Backup renombrado, logros ocultos, suavizado HD y nuevos filtros
        EN.put("Guardar partidas (.zip)", "Save backup (.zip)");
        EN.put("Cargar partidas (.zip)", "Load backup (.zip)");
        EN.put("Copia guardada correctamente.", "Backup saved successfully.");
        EN.put("Copia cargada correctamente.", "Backup loaded successfully.");
        EN.put("Error al guardar la copia.", "Failed to save backup.");
        EN.put("Error al cargar la copia.", "Failed to load backup.");
        EN.put("Mostrar logros ocultos", "Show hidden achievements");
        EN.put("Suavizado HD (FXAA)", "HD Smoothing (FXAA)");
        EN.put("Dibujo HD (SMAA Alto)", "HD Drawing (SMAA High)");
        EN.put("Dibujo HD (Suavizado)", "HD Drawing (Smoothed)");
        EN.put("Acuarela / Ilustración", "Watercolor / Illustration");
        EN.put("Anime HD (Vívido)", "HD Anime (Vivid)");
        EN.put("Fantasía 16-bit (SNES)", "16-bit Fantasy (SNES)");
        EN.put("Cuento Sepia", "Storybook Sepia");
        EN.put("Alto Contraste OLED", "OLED High Contrast");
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
