<p align="center">
  <img src="launcher/assets/mardestrella/fondo_panoramico.jpg" alt="Mardestrella — Sea of Stars Android 4:3 Mod" width="100%">
</p>

# Mardestrella — Sea of Stars Android (4:3 Real + Launcher)

Mod nativo **ARM64 (`libil2cpp.so`)**, **Lanzador propio** con temática del solsticio (16:9 y 4:3) y **parcheador BYO** (*Bring Your Own APK*) para **Sea of Stars en Android** (`com.playdigious.seaofstars`).

> **Aviso de copyright:** Este repositorio **no contiene ningún APK, librería ni asset con copyright del juego**. El usuario aporta su propia copia legal de Android (`Sea of Stars` ARM64) y el parcheador inyecta localmente el lanzador y `libmardestrella.so`.

## Características principales

- **4:3 reales y cualquier relación de aspecto** (RG477M 4:3, Odin 2 Portal 16:9, 16:10, 3:2 o modo automático), desbloqueando `minReferenceAspectRatio` en `MobileResolutionManager` / `ResolutionController` y ajustando `PixelPerfectCamera` + `Camera.orthographicSize` + `UIResolutionController` sin deformar el pixel art ni añadir bandas negras.
- **Zoom / FOV ajustable** (`1.0×` a `2.0×`) manteniendo el tamaño legible del HUD.
- **Barras negras de cinemática:** opción para ocultarlas o mostrarlas (`CutsceneBars`).
- **Ignorar Safe Area:** aprovechamiento total de la pantalla sin recortes ni márgenes innecesarios.
- **Escalado Pixel-Perfect:** selector entre **Nítido** (fiel) o **Estirar**.
- **Frecuencia objetivo:** `30 / 60 / 120 FPS` (`Application.targetFrameRate`).
- **Controles táctiles para portátiles:** selector `Auto / Siempre / Desactivados` (`InGameTouchUI`) + ocultado automático del botón flotante `⚙`.
- **Lanzador y Menú Rápido (estilo *País Coronario*):**
  - Arte exclusivo del solsticio en 16:9 (`fondo_panoramico.jpg`) y 4:3 (`fondo_cuadrado.jpg`) con efectos ambientales de luz y estrellas.
  - Marcos ornamentados **Solstice Gold & Celestial Midnight** generados con `scripts/generate_frames.py`.
  - Mismo orden de secciones: **Juego → Sistema → Imagen → Controles → Créditos**.
  - Menú rápido en partida (**Atrás** o botón flotante `⚙`) con aplicación **en vivo** (JNI → `libmardestrella.so`).
  - Música de fondo continua en el lanzador (`AudioTrack` PCM con respaldo `MediaPlayer`), vídeo de intro, contador de FPS (`Choreographer`), selector de idioma (ES/EN), vibración y copias de seguridad `.zip` (SAF).
- **Resolución dinámica de símbolos IL2CPP:** `libmardestrella.so` resuelve las exportaciones `il2cpp_*` mediante `dlsym`, sin RVAs fijos, para sobrevivir a actualizaciones menores del juego.

## Compilar y parchear

```bash
# 1. Compilar libmardestrella.so (ARM64, alineación 16 KB) y classes5.dex
bash scripts/build_all.sh

# 2. Aplicar el mod sobre tu APK legal de Sea of Stars (Android ARM64)
python3 scripts/patch_apk.py Sea-of-Stars.apk Mardestrella-SeaOfStars.apk
```

Opciones adicionales de firma en `patch_apk.py`: `--keystore`, `--ks-pass`, `--ks-alias` (si no se indican, genera un keystore de depuración temporal).

## Estructura del repositorio

- `native/`: Librería nativa C++17 `libmardestrella.so` (`And64InlineHook`, resolvedor dinámico IL2CPP, hooks AAPCS64 y puente JNI).
- `launcher/java/es/kbretro/mardestrella/`: Lanzador, Opciones, Menú Rápido (`JuegoActivity extends UnityPlayerActivity`), Backup SAF, música, idioma y estilos.
- `launcher/assets/mardestrella/`: Fondos 16:9/4:3, marcos Solstice, iconos KB-retro y vídeo de intro.
- `scripts/`: `build_all.sh`, `patch_apk.py`, `patch_manifest.py` y `generate_frames.py`.
- `docs/ANALYSIS.md`: Análisis técnico completo del APK `v1.1.59964` y sus objetivos IL2CPP.
- `.github/workflows/build.yml`: Compilación automática en GitHub Actions.

## Créditos y agradecimientos

- **Juego original:** *Sea of Stars* por **Sabotage Studio** · Port móvil oficial por **Playdigious**.
- **Mod y lanzador *Mardestrella*:** **@Cerebrosolido** (`KB-retro`).
- **Agradecimientos especiales:** a **TLin-Y** por la investigación de aspecto en [`SeaOfStars_ARFix`](https://github.com/TLin-Y/SteamAnyAspectRatioMods) y a **@Juanmote**.
