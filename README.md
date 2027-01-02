<p align="center">
  <img src="launcher/assets/mardestrella/fondo_panoramico.jpg" alt="Mardestrella — Sea of Stars Android 4:3 Mod" width="100%">
</p>

# Mardestrella — Sea of Stars Android (4:3 Real + Launcher)

Mod nativo **ARM64 (`libil2cpp.so`)**, **Lanzador propio** con temática del solsticio (16:9 y 4:3) y **app parcheadora Android BYO** (*Bring Your Own APK*) para **Sea of Stars en Android** (`com.playdigious.seaofstars`).

> **Aviso de copyright:** Este repositorio **no contiene ningún APK, librería ni asset con copyright del juego**. El usuario aporta su propia copia legal de Android (`Sea of Stars` ARM64) y **Mardestrella Patcher** inyecta localmente el lanzador y `libmardestrella.so` en el propio dispositivo.

## Instalación directa en Android / RG477M / Odin 2 (sin PC)

1. Descarga **`Mardestrella-Patcher-v*.apk`** desde la pestaña **Releases**.
2. Instálalo y ábrelo en tu dispositivo.
3. Pulsa **Parchear Sea of Stars instalado** (o **Seleccionar APK de Sea of Stars (.apk)**).
   - La app limpia automáticamente mods/popups de terceros (como APKVision o menús flotantes), extrae la música del título desde el propio APK (100% BYO, Wwise `.wem` → `.ogg`), parchea el manifiesto binario, inyecta el lanzador y `libmardestrella.so`, alinea a **16 KB**, firma con esquema **v2/v3** y abre el instalador de Android.
   - *(Si ya tenías instalado el APK original de Playdigious y Android avisa de conflicto de firma, desinstálalo primero antes de pulsar **Instalar Mardestrella**.)*
4. Cuando termine, puedes pulsar **Borrar APK temporal** para recuperar los ~3 GB.

## Características principales

- **4:3 reales, 1:1 y cualquier relación de aspecto** (RG477M 4:3, RG Cube 1:1 (Cuadrado), Odin 2 Portal 16:9, 16:10, 3:2 o modo automático), desbloqueando `minReferenceAspectRatio` en `MobileResolutionManager` / `ResolutionController` y ajustando `PixelPerfectCamera` + `Camera.orthographicSize` + `UIResolutionController` sin deformar el pixel art ni añadir bandas negras.
- **Zoom / FOV ajustable** (`1.0×` a `2.0×`) manteniendo el tamaño legible del HUD.
- **Barras negras de cinemática:** opción para ocultarlas o mostrarlas (`CutsceneBars`).
- **Ignorar Safe Area:** aprovechamiento total de la pantalla sin recortes ni márgenes innecesarios.
- **Escalado Pixel-Perfect:** ajuste de pantalla (**Escala entera (Bordes)** / **Llenar pantalla**) y filtrado (**Pixel-AA / Píxel Puro / Suave**).
- **Frecuencia objetivo:** `30 / 60 / 120 FPS` (`Application.targetFrameRate`).
- **Controles táctiles para portátiles:** selector `Auto / Siempre / Desactivados` (`InGameTouchUI`) + ocultado automático del botón flotante `⚙`.
- **Limpiador automático de mods de terceros:** `Mardestrella Patcher` elimina componentes de manifiesto, permisos de overlay (`SYSTEM_ALERT_WINDOW`), assets (`AVConfig.json`, etc.) y librerías de menús mod externos presentes en repacks.
- **Arreglo de arranque directo (`UnityPlayer`):** `JuegoActivity` aloja directamente `com.unity3d.player.UnityPlayer` implementando `IUnityPlayerLifecycleEvents` (omitiendo wrappers `UnityPlayerActivity` modificados por terceros).
- **Lanzador y Menú Rápido (estilo *País Coronario*):**
  - Arte exclusivo en 16:9 y 4:3, marcos tallados 9-slice, iconos con transparencia limpia y efectos ambientales de luz y estrellas.
  - Mismo orden de secciones: **Juego → Imagen → Audio → Controles → Extras → Logros → Sistema**.
  - Menú rápido en partida (**Atrás** o botón flotante `⚙`) con aplicación **en vivo** (JNI → `libmardestrella.so`).
  - Música de fondo continua extraída directamente de tu APK (`.wem` → `.ogg` en el parcheador, con opción de pista personalizada), vídeo de intro, contador de FPS (`Choreographer`), idioma (ES/EN), vibración y copias de seguridad `.zip` (SAF).
- **Resolución dinámica de símbolos IL2CPP:** `libmardestrella.so` resuelve `il2cpp_*` con `dlsym` (sin RVAs fijos).

## Compilar desde código fuente

```bash
# Compila libmardestrella.so, classes5.dex y build/Mardestrella-Patcher-v*.apk
bash scripts/build_all.sh

# Alternativa CLI en PC:
python3 scripts/patch_apk.py Sea-of-Stars.apk Mardestrella-SeaOfStars.apk
```

## Estructura del repositorio

- `native/`: Librería nativa C++17 `libmardestrella.so` (`And64InlineHook`, resolvedor dinámico IL2CPP, hooks AAPCS64 y puente JNI).
- `launcher/`: Lanzador, Opciones, Menú Rápido (`JuegoActivity extends Activity implements IUnityPlayerLifecycleEvents`), Backup SAF, música, idioma, estilos y arte Solstice.
- `patcher/`: App Android standalone **`Mardestrella Patcher`** (AXML, limpiador de mods de terceros, conversor puro Java Wwise Vorbis `.wem` → `.ogg`, streaming raw-ZIP64 con alineación 16 KB y firma `com.android.apksig.ApkSigner`).
- `scripts/`: `build_all.sh`, `patch_apk.py`, `patch_manifest.py` y `generate_frames.py`.
- `docs/ANALYSIS.md`: Análisis técnico completo del APK `v1.1.59964` y sus objetivos IL2CPP.
- `.github/workflows/build.yml`: Compilación automática en GitHub Actions.

## Créditos y agradecimientos

- **Juego original:** *Sea of Stars* por **Sabotage Studio** · Port móvil oficial por **Playdigious**.
- **Mod, lanzador y parcheador *Mardestrella*:** **@Cerebrosolido** (`KB-retro`).
- **Agradecimientos especiales:** a **TLin-Y** por la investigación de aspecto en [`SeaOfStars_ARFix`](https://github.com/TLin-Y/SteamAnyAspectRatioMods).
