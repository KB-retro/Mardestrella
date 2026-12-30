# Análisis Técnico — *Sea of Stars* (Android ARM64 IL2CPP)

Inspección realizada sobre `Sea-of-Stars-v1.1.59964-full.apk` (copia aportada en Drive; **ningún archivo del juego se almacena en este repositorio**).

## 1. Identidad del APK y entorno Unity

| Parámetro | Valor detectado | Notas |
|---|---|---|
| **Package** | `com.playdigious.seaofstars` | Versión oficial de Playdigious |
| **versionName / versionCode** | `1.1.59964` / `59964` | Single APK (~3,0 GB), no XAPK/split |
| **minSdk / targetSdk / compileSdk** | `28` / `36` / `36` | Android 9+ |
| **ABI** | `arm64-v8a` (única) | Sin `armeabi-v7a` |
| **Launcher Activity** | `com.unity3d.player.UnityPlayerActivity` | `screenOrientation=11` (`sensorLandscape`), `resizeableActivity=true`, `LEANBACK_LAUNCHER` incluido |
| **Unity Engine** | `2022.3.62f3` | Fingerprint: `2022.3.62f3;IL2CPP;Release;StripEngineCode:1;OptimizedFramePacing:0;` |
| **Render Pipeline** | **URP** (`Unity.RenderPipelines.Universal.Runtime.dll`) | Con `Sabotage.RenderPass.dll`, `HBAO.Universal.Runtime.dll` |
| **Graphics API** | **Vulkan obligatorio** (`android.hardware.vulkan.version required=true`) | `libunity.so` también compila soporte GLES 3.0–3.2 |
| **Audio** | **Wwise** (`libAkSoundEngine.so`, `assets/Audio/GeneratedSoundBanks/Android/`) | 892 entradas en `GeneratedSoundBanks` |
| **Input** | **Rewired** (`Rewired_Core.dll`, `Rewired_Android.dll`) | + UI táctil dedicada (`InGameTouchUI`, `*Mobile`) |
| **Addressables** | `1.19.19` (`assets/aa/catalog.json` + 925 bundles en `assets/aa/Android/`) | 11 100 `m_InternalIds` |
| **global-metadata.dat** | Magic `0xFAB11BAF`, **versión 31** (sin cifrar) | 16,3 MB, 128 imágenes, 18 379 tipos |
| **boot.config** | `gfx-enable-gfx-jobs=1`, `gfx-enable-native-gfx-jobs=1`, `hdr-display-enabled=0`, `androidStartInFullscreen=1`, `androidRenderOutsideSafeArea=0` | Safe area desactivada por defecto en Android |

### Librerías nativas (`lib/arm64-v8a/`)
- `libil2cpp.so` (87,8 MB) — **241 símbolos `il2cpp_*` exportados en `.dynsym`**.
- `libunity.so` (21,1 MB) — depende de `libmain.so`, `libandroid.so`, `libEGL.so`, etc.
- `libmain.so` (6,7 KB) — exporta `JNI_OnLoad`.
- `libAkSoundEngine.so` (3,2 MB) — motor de audio Wwise.
- `lib_burst_generated.so` (175 KB) — código compilado con Unity Burst.
- `libFirebaseCpp*.so` / `libcrashlytics*.so` — analítica y reportes de fallos.
- `libgpdeku.so` (410 KB) — puente nativo de captura de pantalla de Google Play Games (`com.google.android.play.deku.screencapture`).
- `libstub.so` (1,28 MB) — presente en la copia reempaquetada inspeccionada (envuelve la carga de `libmain.so`). **Importante:** el parcheador BYO de *Mardestrella* **no** debe depender de `libstub.so` ni de clases de terceros; inyectará la librería nativa mediante un mecanismo estándar (`DT_NEEDED` en `libmain.so` o `System.loadLibrary` en `UnityPlayerActivity`) compatible con cualquier APK limpio/oficial.

### Licenciamiento / Anti-tamper
- En `AndroidManifest.xml` y `classes*.dex` no hay Play Integrity ni `LicenseChecker` activo propio de Playdigious en la lógica Unity; solo las clases estándar de Google Play Services (`GoogleSignatureVerifier` / `SignatureVerification*`) y `DemoDRMInitializer` residual del código base de PC en `Assembly-CSharp.dll`.

---

## 2. Exportaciones de `libil2cpp.so`

Todos los símbolos necesarios para resolver clases, métodos y campos **dinámicamente en tiempo de ejecución (sin RVAs fijos)** están exportados en `.dynsym`:

- `il2cpp_domain_get`, `il2cpp_domain_get_assemblies`, `il2cpp_assembly_get_image`
- `il2cpp_image_get_class_count`, `il2cpp_image_get_class`
- `il2cpp_class_from_name`, `il2cpp_class_get_name`, `il2cpp_class_get_namespace`, `il2cpp_class_get_parent`, `il2cpp_class_is_assignable_from`
- `il2cpp_class_get_method_from_name`, `il2cpp_class_get_methods`
- `il2cpp_class_get_field_from_name`, `il2cpp_class_get_fields`, `il2cpp_field_get_offset`, `il2cpp_field_static_get_value`, `il2cpp_field_static_set_value`
- `il2cpp_resolve_icall`, `il2cpp_runtime_invoke`, `il2cpp_thread_attach`
- `il2cpp_object_get_class`, `il2cpp_string_length`, `il2cpp_string_chars`, `il2cpp_string_new`

Esto permite que la librería nativa `libmardestrella.so` sobreviva a futuras actualizaciones menores del APK sin depender de offsets binarios rígidos.

---

## 3. Verificación de objetivos para 4:3 real (comparativa vs PC `SeaOfStars_ARFix.cpp`)

Todos los símbolos usados en el mod de PC existen en el APK Android v1.1.59964, **además de varias clases específicas de Playdigious que hacen el ajuste 4:3 aún más limpio**:

### A. Símbolos heredados de PC (`SeaOfStars_ARFix.cpp`)

| Clase | Assembly | Métodos / Campos verificados | Notas Android |
|---|---|---|---|
| `UnityEngine.Experimental.Rendering.Universal.PixelPerfectCamera` | `Unity.RenderPipelines.Universal.Runtime.dll` | Campos: `m_RefResolutionX`, `m_RefResolutionY`, `m_Camera`, `m_CropFrameX`, `m_CropFrameY`, `m_StretchFill`, `useIntermediateResolution`, `intermediateResolution`. Métodos: `get_offscreenRTSize/0`, `UpdateCameraProperties/0`, `EnableIntermediateResolution/1`, `DisableIntermediateResolution/0` | **Extra móvil:** incluye soporte de resolución intermedia (`useIntermediateResolution`) |
| `UIManager` | `Assembly-CSharp.dll` | Métodos: `WorldToViewport/1`, `ViewportToWorld/2`. Campos: `currentBaseCamera`, `uiCameraInstance`, `canvasInstance`, `canvasScaler`, `canvasUpscaleViewport`, `letterboxingScreen` | Exactamente las mismas firmas que PC |
| `UnityEngine.UI.Graphic` | `UnityEngine.UI.dll` | `GetPixelAdjustedRect/0` | Presente |
| `UnityEngine.UI.Image` | `UnityEngine.UI.dll` | Campo `m_Sprite` | Presente |
| `View` | `Assembly-CSharp.dll` | `PlayInAnimation/0` | Presente |
| `CutsceneBars` | `Assembly-CSharp.dll` | Campos: `outroCoroutine`, `stopClosingCoroutine`. Métodos: `Init/1`, `Close/0` | Presente |
| `UnityEngine.Camera` | `UnityEngine.CoreModule.dll` | `get_orthographic/0`, `get_orthographicSize/0`, `set_orthographicSize/1`, `get_aspect/0`, `set_aspect/1`, `get_rect/0`, `set_rect/1`, `get_pixelRect/0`, `set_pixelRect/1` | Presente |
| `UnityEngine.Screen` | `UnityEngine.CoreModule.dll` | `get_width/0`, `get_height/0`, `SetResolution/4`, `get_safeArea/0`, `get_fullScreenMode/0` | Presente |
| `UnityEngine.Application` | `UnityEngine.CoreModule.dll` | `get_targetFrameRate/0`, `set_targetFrameRate/1` | Útil para desbloquear 60/120 Hz |

### B. Clases móviles / de resolución añadidas por Playdigious (ventaja clave en Android)

| Clase | Assembly | Campos / Métodos clave | Oportunidad para *Mardestrella* |
|---|---|---|---|
| `MobileResolutionManager` | `Assembly-CSharp.dll` | Campos: `resolutionControllers`, `maxReferenceAspectRatio`, `minReferenceAspectRatio`. Métodos: `get_maxAspect/0`, `get_minAspect/0`, `CalculateAspectFittedResolution/3`, `Process/0`, `LateUpdate/0` | **Punto central del clamp 16:9.** En Android el juego ya calcula resoluciones dinámicas entre `minReferenceAspectRatio` y `maxReferenceAspectRatio`; bajar `minReferenceAspectRatio` (p. ej. a `1.0` o `4/3`) destapa 4:3 reales desde el propio sistema de Playdigious |
| `ResolutionController` | `Assembly-CSharp.dll` | Campos: `referenceResolution`, `maxReferenceAspectRatio`, `minReferenceAspectRatio`, `outputResolution`. Métodos: `get_minAspect/0`, `get_maxAspect/0`, `Process/0`, `SetResolution/1` | Mismo límite de aspecto mínimo/máximo |
| `UIResolutionController` | `Assembly-CSharp.dll` | Campos: `canvasScaler`, `fixedSizeCanvasLayers`, `horizontalLetterbox`, `verticalLetterbox`, `horizontalViewportLayout`, `verticalViewportLayout`. Métodos: `SetResolution/1`, `ApplyFixedSizeCanvasLayouts/1`, `ApplyLetterboxing/1` | Controla directamente el letterboxing horizontal/vertical y las capas de UI de tamaño fijo |
| `GameResolutionController` | `Assembly-CSharp.dll` | Campos: `cam`, `pixelPerfectCamera`, `sosPixelPerfectCamera`. Métodos: `SetResolution/1`, `OnBeginCameraRendering/2` | Conecta la resolución objetivo con `PixelPerfectCamera` y `SosPixelPerfectCamera` |
| `UnityEngine.Experimental.Rendering.Universal.SosPixelPerfectCamera` | `Unity.RenderPipelines.Universal.Runtime.dll` | Campos: `referenceSize`, `stretchFill`, `cam`, `ppc`, `screenSize`, `highestSize`, `upscaleSize`, `pixelRect`. Métodos: `get_referenceAspectRatio/0`, `DoThing/0`, `CalculateFinalBlitPixelRect/2` | Gestiona el blit final pixel-perfect |
| `UnityEngine.Experimental.Rendering.Universal.CameraResolutionController` | `Unity.RenderPipelines.Universal.Runtime.dll` | Campos: `referenceAspectRatio`, `renderSizeMode`, `referenceSize`, `uniqueRenderSize`, `stretchFill`, `useIntermediateResolution`, `intermediateResolution`. Métodos: `DoThing/0`, `CalculateFinalBlitPixelRect/2`, `SetReferenceAndRenderSize/1` | Alternativa/extensión para controlar el viewport exacto y el zoom/FOV |
| `LetterboxingScreen` / `UltimateLetterboxingScreen` | `Assembly-CSharp.dll` | Campos: `horizontalLetterbox`, `verticalLetterbox`, `horizontalViewportLayout`, `verticalViewportLayout` | Permite eliminar/ajustar bandas negras de raíz |
| `SafeAreaContainer` | `Assembly-CSharp.dll` | Campos: `conformX`, `conformY`, `minPaddingX`. Métodos: `ApplySafeArea/1` | Permite aprovechar pantalla completa sin recortes/márgenes innecesarios |
| `InGameTouchUI` | `Assembly-CSharp.dll` | `HideUI/0`, `ShowUI/0`, `get_isLockedHidden/0`, `set_isLockedHidden/1`, `OnControllerChanged/2`, `canvasGroup` | Permite ocultar o ajustar controles táctiles en portátiles con mando físico (RG477M, Odin 2 Portal, etc.) |
| `Sabotage.Rendering.PixelPerfectCameraInitializer` | `Assembly-CSharp.dll` | `allowStretchFill`, `stretch`, `ppc`, `Init/0` | Inicialización de `PixelPerfectCamera` |
| `DefaultGameResolution` | `Sabotage.Core.dll` | `WIDTH`, `HEIGHT`, `get_ASPECT_RATIO/0` | Constantes base (640×360) |

---

## 4. Estado del DLC *Throes of the Watchmaker*

- En `assets/aa/catalog.json` (11 100 IDs):
  - `watchmaker`: **26 entradas**, pero corresponden exclusivamente al NPC base de Mesa Island (`WATCHMAKER.asset`, retratos/atlas) y figuritas de *Wheels* (`wheels_*_watchmaker.prefab`).
  - `dlc`: **0 entradas** en Addressables.
- En `assets/Audio/GeneratedSoundBanks/Android/`: existen 3 bancos (`SB_Enemy_DLC_Puppetmaster.bnk`, `SB_Enemy_DLC_PuppetmasterNPC.bnk`, `SB_NPC_Watchmaker.bnk`), probablemente remanentes de la compilación compartida de Wwise.
- **Conclusión:** la build Android `v1.1.59964` contiene el juego base completo (sin el contenido jugable del DLC *Throes of the Watchmaker*).

---

## 5. Toolchain local disponible

| Herramienta | Estado | Ubicación |
|---|---|---|
| Java JDK | Disponible (`openjdk 21`) | `/usr/lib/jvm/java-21-openjdk-amd64` |
| Android SDK Build-Tools | Disponibles (`33.0.2`, `34.0.0`, `35.0.0`: `aapt2`, `d8`, `zipalign`, `apksigner`) | `/opt/android-sdk/build-tools/` |
| Android Platforms | Disponibles (`android-34`, `android-35`, `android-36`) | `/opt/android-sdk/platforms/` |
| `cmake` / `ninja` / `python3` | Disponibles | Sistema |
| **Android NDK** | **No instalado aún** | Pendiente de instalar vía `sdkmanager "ndk;..."` al empezar Phase 2 |

---

## 6. Arquitectura propuesta para `KB-retro/Mardestrella`

1. **Repo 100% BYO (Bring Your Own APK):** sin APKs, `.so` originales ni assets del juego.
2. **Librería nativa `libmardestrella.so` (`arm64-v8a`):**
   - Resuelve dinámicamente símbolos `il2cpp_*` mediante `dlsym` sobre `libil2cpp.so`.
   - Hookea ARM64 inline (p. ej. `Dobby` o `And64InlineHook`) sobre los objetivos verificados en la sección 3:
     - Desbloqueo de **4:3 reales (y cualquier aspecto)** relajando `minReferenceAspectRatio` en `MobileResolutionManager` / `ResolutionController`, ajustando `PixelPerfectCamera` / `SosPixelPerfectCamera` / `CameraResolutionController`, `Camera.set_orthographicSize` y `UIResolutionController` (sin bandas negras ni estiramiento, manteniendo el pixel art nítido).
     - Ajuste de `UIManager.WorldToViewport` / `ViewportToWorld` y `Graphic.GetPixelAdjustedRect` para que el HUD/diálogos/fondos cubran correctamente la pantalla 4:3.
     - Ocultado opcional de barras negras de cinemática (`CutsceneBars` / `LetterboxingScreen`).
     - Extras configurables según el alcance que defina el usuario (zoom/FOV, FPS 60/120 Hz vía `Application.targetFrameRate`, ocultar/forzar controles táctiles vía `InGameTouchUI`, safe area, overlay de ajustes in-game o archivo de configuración).
3. **Parcheador automático (script CLI / workflow BYO):**
   - Desempaqueta únicamente lo mínimo, copia `libmardestrella.so` en `lib/arm64-v8a/`, añade el punto de carga estándar (`DT_NEEDED` en `libmain.so` o carga Java en `UnityPlayerActivity`), aplica `zipalign` y firma con `apksigner`.
