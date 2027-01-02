#include "And64InlineHook.hpp"
#include "config.hpp"
#include "il2cpp_api.hpp"

#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <signal.h>
#include <time.h>
#include <ucontext.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <mutex>
#include <pthread.h>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

#define LOG_TAG "Mardestrella"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// AAPCS64 value types: HFAs are passed/returned in s0..s3; Vec2Int (8 bytes) in x0.
struct Vec2 { float x, y; };
struct Vec3 { float x, y, z; };
struct Rect { float x, y, width, height; };
struct Vec2Int {
    int32_t x, y;
    bool operator==(const Vec2Int& o) const { return x == o.x && y == o.y; }
    bool IsValid() const { return x > 0 && y > 0; }
};

namespace jni_bridge {
void TriggerVibration(float intensity, float durationSec, int motorIndex);
void StopVibration();
void ShowGameToast(const char* msg);
void NotifyGameReady();
}

namespace {

constexpr float kGameW = 640.0f;
constexpr float kGameH = 360.0f;
constexpr float kGameAspect = kGameW / kGameH;
// El juego en móvil solo tiene 3 ranuras de guardado (índices 0..2).
constexpr int kSaveSlotCount = 3;

std::atomic<bool> g_threadStarted{false};
std::atomic<bool> g_hooksInstalled{false};
std::atomic<bool> g_mainHooksInstalled{false};
std::atomic<int> g_hookCount{0};
std::atomic<int> g_lastScreenW{0};
std::atomic<int> g_lastScreenH{0};
std::atomic<int> g_lastFittedW{640};
std::atomic<int> g_lastFittedH{360};
std::mutex g_stateMutex;

// Native crash handler & trace storage (async-signal-safe)
char g_crashLogPath[512] = {};
char g_traceLogPath[512] = {};

void AppendNativeTrace(const char* msg) {
    if (g_traceLogPath[0] == '\0' || !msg) return;
    const int fd = open(g_traceLogPath, O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd >= 0) {
        (void)write(fd, msg, std::strlen(msg));
        (void)write(fd, "\n", 1);
        (void)fsync(fd);
        close(fd);
    }
}

void SafeAppendStr(char* dst, std::size_t cap, std::size_t& pos, const char* s) {
    if (!s) return;
    while (*s && pos + 1 < cap) {
        dst[pos++] = *s++;
    }
    dst[pos] = '\0';
}

void SafeAppendHex(char* dst, std::size_t cap, std::size_t& pos, uintptr_t v) {
    static constexpr char kHex[] = "0123456789abcdef";
    SafeAppendStr(dst, cap, pos, "0x");
    char tmp[20];
    int n = 0;
    if (v == 0) {
        tmp[n++] = '0';
    } else {
        while (v > 0 && n < 18) {
            tmp[n++] = kHex[v & 0xFu];
            v >>= 4;
        }
    }
    while (n > 0 && pos + 1 < cap) {
        dst[pos++] = tmp[--n];
    }
    dst[pos] = '\0';
}

void SafeAppendDec(char* dst, std::size_t cap, std::size_t& pos, int v) {
    char tmp[16];
    int n = 0;
    unsigned int uv = (v < 0) ? static_cast<unsigned int>(-v) : static_cast<unsigned int>(v);
    if (v < 0 && pos + 1 < cap) dst[pos++] = '-';
    if (uv == 0) {
        tmp[n++] = '0';
    } else {
        while (uv > 0 && n < 14) {
            tmp[n++] = static_cast<char>('0' + (uv % 10u));
            uv /= 10u;
        }
    }
    while (n > 0 && pos + 1 < cap) {
        dst[pos++] = tmp[--n];
    }
    dst[pos] = '\0';
}

void CrashSignalHandler(int sig, siginfo_t* info, void* ctx) {
    if (g_crashLogPath[0] != '\0') {
        char buf[1024];
        std::size_t pos = 0;
        buf[0] = '\0';
        SafeAppendStr(buf, sizeof(buf), pos, "[native] Mardestrella v1.0.41 signal=");
        SafeAppendDec(buf, sizeof(buf), pos, sig);
        SafeAppendStr(buf, sizeof(buf), pos, " code=");
        SafeAppendDec(buf, sizeof(buf), pos, info ? info->si_code : 0);
        SafeAppendStr(buf, sizeof(buf), pos, "\nfault=");
        SafeAppendHex(buf, sizeof(buf), pos, info ? reinterpret_cast<uintptr_t>(info->si_addr) : 0);

        uintptr_t pc = 0;
#if defined(__aarch64__)
        if (ctx) {
            const auto* uc = static_cast<const ucontext_t*>(ctx);
            pc = static_cast<uintptr_t>(uc->uc_mcontext.pc);
        }
#endif
        SafeAppendStr(buf, sizeof(buf), pos, " pc=");
        SafeAppendHex(buf, sizeof(buf), pos, pc);
        if (pc != 0) {
            Dl_info di{};
            if (dladdr(reinterpret_cast<void*>(pc), &di)) {
                SafeAppendStr(buf, sizeof(buf), pos, "\nmodule=");
                SafeAppendStr(buf, sizeof(buf), pos, di.dli_fname ? di.dli_fname : "?");
                const uintptr_t base = reinterpret_cast<uintptr_t>(di.dli_fbase);
                SafeAppendStr(buf, sizeof(buf), pos, " offset=");
                SafeAppendHex(buf, sizeof(buf), pos, pc >= base ? pc - base : 0);
                if (di.dli_sname) {
                    SafeAppendStr(buf, sizeof(buf), pos, " sym=");
                    SafeAppendStr(buf, sizeof(buf), pos, di.dli_sname);
                }
            }
        }
        SafeAppendStr(buf, sizeof(buf), pos, "\nhooks=");
        SafeAppendDec(buf, sizeof(buf), pos, g_hookCount.load(std::memory_order_relaxed));
        SafeAppendStr(buf, sizeof(buf), pos, "\n");

        const int fd = open(g_crashLogPath, O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (fd >= 0) {
            (void)write(fd, buf, pos);
            (void)fsync(fd);
            close(fd);
        }
    }
    AppendNativeTrace("native: CRASH SIGNAL HANDLER FIRED");
    signal(sig, SIG_DFL);
    raise(sig);
}

void InstallCrashHandlerSignals() {
    struct sigaction sa{};
    sa.sa_sigaction = CrashSignalHandler;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = SA_SIGINFO | SA_RESETHAND;

    sigaction(SIGSEGV, &sa, nullptr);
    sigaction(SIGBUS, &sa, nullptr);
    sigaction(SIGILL, &sa, nullptr);
    sigaction(SIGABRT, &sa, nullptr);
}

// Resolved Unity icalls
int (*fnScreenGetWidth)() = nullptr;
int (*fnScreenGetHeight)() = nullptr;
void (*fnScreenGetSafeAreaInjected)(Rect* out) = nullptr;
bool (*fnCameraIsOrtho)(void* cam) = nullptr;
void (*fnCameraSetOrthoSize)(void* cam, float value) = nullptr;
int (*fnAppGetTargetFps)() = nullptr;
void (*fnAppSetTargetFps)(int fps) = nullptr;
void* (*fnComponentGetTransform)(void* comp) = nullptr;
void (*fnTransformSetLocalScaleInjected)(void* tf, const Vec3* scale) = nullptr;
void (*fnRectTransformGetRectInjected)(void* rt, Rect* out) = nullptr;
void (*fnRectTransformGetSizeDeltaInjected)(void* rt, Vec2* out) = nullptr;
void (*fnRectTransformSetSizeDeltaInjected)(void* rt, const Vec2* size) = nullptr;
void* (*fnComponentGetGameObject)(void* comp) = nullptr;
void (*fnGameObjectSetActive)(void* go, uint8_t value) = nullptr;
int (*fnQualityGetVsync)() = nullptr;
void (*fnQualitySetVsync)(int count) = nullptr;
int (*fnQualityGetVsyncIl2)(const void* method) = nullptr;
void (*fnQualitySetVsyncIl2)(int count, const void* method) = nullptr;

// Resolved URP methods (no extra hooks needed — invoked on UnityMain)
void* (*fnGraphicsGetCurrentRP)(const void* method) = nullptr;
il2cpp::Class* g_clsUrpAsset = nullptr;
void (*fnUrpSetRenderScale)(void* self, float scale, const void* method) = nullptr;
// URP asset upscalingFilter (Auto=0, Linear=1, Point=2, FSR=3). Solo actúa con renderScale < 1.
void (*fnUrpSetUpscalingFilter)(void* self, int filter, const void* method) = nullptr;
void (*fnUrpSetUpscaleMethod)(void* self, int legacy, const void* method) = nullptr; // fork antiguo
void (*fnUrpSetMsaa)(void* self, int count, const void* method) = nullptr;

// ===== Filtro de escalado final (Eclipse URP) =====
// upscalerMode: 0 = Pixel-AA (UpscaleMethod.PixelAA=2), 1 = Píxel Puro (Point=0), 2 = Suave (Bilinear=1)
il2cpp::Class* g_clsPpc = nullptr;
il2cpp::Class* g_clsSosPpc = nullptr;
il2cpp::Class* g_clsCamResCtrl = nullptr;
int32_t (*origUrpGetUpscaleMethod)(void* self, const void* method) = nullptr;
int32_t (*origPpcGetFinalBlitFilter)(void* self, const void* method) = nullptr;

// RenderTargetBufferSystem: hardware FilterMode del RT de color principal (0=Point, 1=Bilinear)
std::size_t g_offRtbsFilterMode = 0;
bool g_hasRtbsFilterMode = false;
void (*fnRtbsClear)(void* self, void* cmd, const void* method) = nullptr;
void (*origRtbsInit)(void* self, void* cmd, const void* method) = nullptr;
void (*origRtbsSetCameraSettings)(void* self, void* cmd, void* desc, int32_t filterMode, const void* method) = nullptr;
std::atomic<int32_t> g_lastAppliedRtbsFilter{-1};

// EclipseDeferredRenderer / EclipseFinalBlitPass: pase final real de Sea of Stars
std::size_t g_offEclipseColorBufSys = 0;
bool g_hasEclipseColorBufSys = false;
void (*origEclipseSetup)(void* self, void* context, void* renderingData, const void* method) = nullptr;
void (*origEclipseFinish)(void* self, void* cmd, const void* method) = nullptr;
void (*origEclipseFinalBlitExecute)(void* self, void* context, void* renderingData, const void* method) = nullptr;
void (*origEclipseFinalBlitExecNew)(void* self, void* context, void* renderingData, const void* method) = nullptr;
void (*origEclipseFinalBlitExecutePass)(void* renderingData, void* cameraTarget, void* source, int32_t shaderPass, const void* method) = nullptr;

// RenderingData.cameraData.upscaleMethod (offsets de struct IL2CPP: restar cabecera de 16 bytes)
std::size_t g_offRdCameraData = 0;
bool g_hasRdCameraData = false;
std::size_t g_offCdUpscaleMethod = 0;
bool g_hasCdUpscaleMethod = false;
std::atomic<int> g_lastLoggedUpscale{-1};
std::atomic<int32_t> g_lastLoggedExecPass{-1};

// Resolved URP camera AA methods (FXAA / SMAA High for HD smoothing)
void* (*fnGetCamData)(void* cam, const void* method) = nullptr;
void (*fnCamSetAA)(void* uacd, int32_t mode, const void* method) = nullptr;
void (*fnCamSetAAQuality)(void* uacd, int32_t quality, const void* method) = nullptr;
void (*fnCamSetPostProc)(void* uacd, uint8_t enabled, const void* method) = nullptr;
std::atomic<void*> g_gameCam{nullptr};
void* g_lastAppliedCam = nullptr;

// Resolved IL2CPP classes & field offsets
il2cpp::Class* g_clsCutsceneBars = nullptr;

std::size_t g_offGameResCam = 0;
bool g_hasGameResCam = false;
std::size_t g_offGameResPpc = 0;
bool g_hasGameResPpc = false;
std::atomic<void*> g_gamePpc{nullptr};

std::size_t g_offPpcRefX = 0;
std::size_t g_offPpcRefY = 0;
std::size_t g_offPpcStretch = 0;
bool g_hasPpcStretch = false;
bool g_hasPpcFields = false;

std::size_t g_offSosStretch = 0;
bool g_hasSosStretch = false;
std::size_t g_offSosRefSize = 0;
bool g_hasSosRefSize = false;

std::size_t g_offCamResStretch = 0;
bool g_hasCamResStretch = false;
std::size_t g_offCamResRefSize = 0;
bool g_hasCamResRefSize = false;

std::size_t g_offMobilePrevRes = 0;
bool g_hasMobilePrevRes = false;
std::size_t g_offMobileMinAR = 0;
bool g_hasMobileMinAR = false;
std::size_t g_offMobileMaxAR = 0;
bool g_hasMobileMaxAR = false;

std::size_t g_offResCtrlDirty = 0;
bool g_hasResCtrlDirty = false;
std::size_t g_offResCtrlMinAR = 0;
bool g_hasResCtrlMinAR = false;
std::size_t g_offResCtrlMaxAR = 0;
bool g_hasResCtrlMaxAR = false;

std::size_t g_offTouchLockedHidden = 0;
bool g_hasTouchLockedHidden = false;
std::size_t g_offTouchMenuBackBtn = 0;
bool g_hasTouchMenuBackBtn = false;
std::size_t g_offTouchActionBackBtn = 0;
bool g_hasTouchActionBackBtn = false;
std::size_t g_offTouchMainContainer = 0;
bool g_hasTouchMainContainer = false;
void (*fnTouchHideUI)(void* self, const void* method) = nullptr;
void (*fnTouchShowUI)(void* self, const void* method) = nullptr;

// v1.0.15: PauseManager, LogoTransitionScreen, DefaultSoSVideoPlayer, CoachmarkAction, LevelManager/LevelDefinition
void (*origPauseOnAppPause)(void* self, uint8_t pauseStatus, const void* method) = nullptr;
void (*origPauseOnAppFocus)(void* self, uint8_t focusStatus, const void* method) = nullptr;

std::size_t g_offLogoImage = 0;
bool g_hasLogoImage = false;
void (*fnImageSetPreserveAspect)(void* img, uint8_t preserve, const void* method) = nullptr;
void (*origLogoInit)(void* self, void* params, const void* method) = nullptr;
void (*origLogoShowNext)(void* self, const void* method) = nullptr;

void* (*fnGameObjectFind)(il2cpp::String* name, const void* method) = nullptr;
std::size_t g_offRuntimeSplashImage = 0;
bool g_hasRuntimeSplashImage = false;
void (*origRuntimeAwake)(void* self, const void* method) = nullptr;
void (*origRuntimeOnInitDone)(void* self, const void* method) = nullptr;
void (*origRuntimeStartSeq)(void* self, const void* method) = nullptr;
void (*origRuntimeLoadLogo)(void* self, const void* method) = nullptr;
std::atomic<bool> g_splashSwept{false};
std::atomic<bool> g_gameReadyNotified{false};

std::size_t g_offVideoPlayer = 0;
bool g_hasVideoPlayer = false;
std::size_t g_offVideoRawImage = 0;
bool g_hasVideoRawImage = false;
void (*fnVideoSetAspectRatio)(void* vp, int32_t ratio, const void* method) = nullptr;
void (*origVideoPlayVideo)(void* self, void* videoData, void* callback, float volMult, const void* method) = nullptr;
void (*origVideoOnPrepared)(void* self, void* vp, const void* method) = nullptr;

void (*origTitleScreenOnEnable)(void* self, const void* method) = nullptr;

std::size_t g_offCoachmarkText = 0;
bool g_hasCoachmarkText = false;
std::size_t g_offTextLocTmp = 0;
bool g_hasTextLocTmp = false;
il2cpp::String* (*fnTmpGetText)(void* tmp, const void* method) = nullptr;
void (*fnTmpSetText)(void* tmp, il2cpp::String* text, const void* method) = nullptr;
void (*origCoachmarkInit)(void* self, void* locId, void* player, void* textProcessor, const void* method) = nullptr;
void (*origCoachmarkOnCtrl)(void* self, void* controller, const void* method) = nullptr;
void (*origCoachmarkOnEnable)(void* self, const void* method) = nullptr;
il2cpp::String* (*origInputGetBtnTag)(void* self, void* controller, il2cpp::String* actionName, void* specifiedPlayer, const void* method) = nullptr;
void (*origTextLocSetInternal)(void* self, il2cpp::String* text, const void* method) = nullptr;
void (*origTmpSetTextInternal)(void* self, il2cpp::String* sourceText, const void* method) = nullptr;

void* (*fnLevelMgrGetDef)(void* self, il2cpp::String* levelRefGuid, const void* method) = nullptr;
il2cpp::String* (*fnLevelMgrGetCurrentLevel)(void* self, const void* method) = nullptr;
std::size_t g_offLevelDefId = 0;
bool g_hasLevelDefId = false;
std::size_t g_offLevelDefNameLocId = 0;
bool g_hasLevelDefNameLocId = false;

// Original function pointers
void (*origScreenGetSafeAreaInjected)(Rect* out) = nullptr;

Vec2Int (*origCalcFittedRes)(Vec2Int refRes, Vec2 maxAR, Vec2 minAR, const void* method) = nullptr;
void (*origMobileLateUpdate)(void* self, const void* method) = nullptr;
void (*origResCtrlProcess)(void* self, const void* method) = nullptr;
void (*origGameSetResolution)(void* self, Vec2Int res, const void* method) = nullptr;

Vec2Int (*origPpcOffscreenRTSize)(void* self, const void* method) = nullptr;
void (*origPpcUpdateCamera)(void* self, const void* method) = nullptr;
void (*origSosDoThing)(void* self, const void* method) = nullptr;
void (*origCamResDoThing)(void* self, const void* method) = nullptr;

void (*origUiApplyLetterbox)(void* self, Vec2Int res, const void* method) = nullptr;
void (*origViewPlayIn)(void* self, const void* method) = nullptr;
void (*origSafeAreaApply)(void* self, Rect safeArea, const void* method) = nullptr;

void (*origTouchShowUI)(void* self, const void* method) = nullptr;
void (*origTouchUpdate)(void* self, const void* method) = nullptr;
void (*origTouchOnCtrlChanged)(void* self, void* player, void* controller, const void* method) = nullptr;
void (*origTouchApplyUIConfig)(void* self, void* cfg, uint8_t force, const void* method) = nullptr;
void (*origTouchSetupUI)(void* self, void* params, const void* method) = nullptr;

template <typename T>
inline T& FieldAt(void* obj, std::size_t off) {
    return *reinterpret_cast<T*>(static_cast<uint8_t*>(obj) + off);
}

inline bool IsUnityObjectAlive(void* obj) {
    return obj != nullptr && *reinterpret_cast<void* const*>(static_cast<const uint8_t*>(obj) + 0x10) != nullptr;
}

inline int RoundToEven(float v) {
    return std::max(2, static_cast<int>(std::lround(v / 2.0f)) * 2);
}

inline Vec2Int CurrentScreen() {
    int w = fnScreenGetWidth ? fnScreenGetWidth() : 0;
    int h = fnScreenGetHeight ? fnScreenGetHeight() : 0;
    if (w > 0 && h > 0) {
        g_lastScreenW.store(w, std::memory_order_relaxed);
        g_lastScreenH.store(h, std::memory_order_relaxed);
    } else {
        w = g_lastScreenW.load(std::memory_order_relaxed);
        h = g_lastScreenH.load(std::memory_order_relaxed);
    }
    return {w, h};
}

inline float TargetAspect(Vec2Int screen) {
    switch (config::g.aspectMode.load(std::memory_order_relaxed)) {
        case 1: return 4.0f / 3.0f;
        case 2: return 16.0f / 9.0f;
        case 3: return 16.0f / 10.0f;
        case 4: return 3.0f / 2.0f;
        case 5: return 1.0f;
        default:
            return (screen.y > 0) ? (static_cast<float>(screen.x) / static_cast<float>(screen.y)) : kGameAspect;
    }
}

inline Vec2Int ComputeUiSize(Vec2Int screen) {
    const float aspect = TargetAspect(screen);
    Vec2Int out;
    if (std::fabs(aspect - 1.0f) < 0.01f) {
        out = {640, 640};
    } else if (std::fabs(aspect - (4.0f / 3.0f)) < 0.01f) {
        out = {640, 480};
    } else if (aspect >= kGameAspect) {
        out = {RoundToEven(kGameH * aspect), 360};
    } else {
        out = {640, RoundToEven(kGameW / aspect)};
    }
    g_lastFittedW.store(out.x, std::memory_order_relaxed);
    g_lastFittedH.store(out.y, std::memory_order_relaxed);
    return out;
}

template <typename Fn>
bool HookFn(void* target, Fn replacement, Fn* origOut, const char* name) {
    if (!target) {
        LOGW("Skip hook (not found): %s", name);
        return false;
    }
    if (!A64HookFunction(target, reinterpret_cast<void*>(replacement), reinterpret_cast<void**>(origOut))) {
        LOGW("Failed to hook: %s (%p)", name, target);
        return false;
    }
    g_hookCount.fetch_add(1, std::memory_order_relaxed);
    LOGI("Hooked: %s (%p)", name, target);
    return true;
}

uint32_t g_appliedGenMobile = 0;
uint32_t g_appliedGenRes = 0;
uint32_t g_appliedGenFps = 0xFFFFFFFFu;
uint32_t g_appliedGenUrp = 0xFFFFFFFFu;
uint32_t g_appliedGenTouch = 0;

void ApplyFpsIfNeeded() {
    if (!fnAppSetTargetFps) return;
    const uint32_t gen = config::g.generation.load(std::memory_order_acquire);
    const int fps = config::g.targetFps.load(std::memory_order_relaxed);
    const int curVsync = fnQualityGetVsync ? fnQualityGetVsync()
                       : (fnQualityGetVsyncIl2 ? fnQualityGetVsyncIl2(nullptr) : -1);
    const int curFps = fnAppGetTargetFps ? fnAppGetTargetFps() : -1;
    // Si el juego no deja leer el límite actual (curFps < 0), se reafirma una vez por segundo
    static int64_t lastApplyMs = 0;
    struct timespec now{};
    clock_gettime(CLOCK_MONOTONIC, &now);
    const int64_t nowMs = static_cast<int64_t>(now.tv_sec) * 1000LL + now.tv_nsec / 1000000LL;
    const bool changed = gen != g_appliedGenFps;
    const bool held = curFps == fps || (curFps < 0 && nowMs - lastApplyMs < 1000);
    if (!changed && curVsync <= 0 && held) return;
    lastApplyMs = nowMs;
    g_appliedGenFps = gen;
    if (fnQualitySetVsync) fnQualitySetVsync(0);
    else if (fnQualitySetVsyncIl2) fnQualitySetVsyncIl2(0, nullptr);
    fnAppSetTargetFps(fps);
    if (changed) {
        LOGI("Applied targetFrameRate=%d (vSyncCount=0, prevVsync=%d, prevFps=%d, vsyncSetter=%d)", fps, curVsync, curFps,
             (fnQualitySetVsync || fnQualitySetVsyncIl2) ? 1 : 0);
    }
}

int64_t MonotonicNowMs() {
    struct timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000LL + (ts.tv_nsec / 1000000LL);
}

bool IsQuickMenuSuppressingPause() {
    if (config::g.quickMenuOpen.load(std::memory_order_acquire)) return true;
    const int64_t closedAt = config::g.quickMenuCloseTimeMs.load(std::memory_order_acquire);
    if (closedAt > 0 && (MonotonicNowMs() - closedAt) < 750) return true;
    return false;
}

// ===== Escalado final Eclipse URP (Point / Bilineal / Pixel-AA) =====
// UpscaleMethod en Sea of Stars: 0 = Point, 1 = Bilinear, 2 = PixelAA
inline int32_t PfWantedUpscaleMethod() {
    const int m = config::g.upscalerMode.load(std::memory_order_relaxed);
    return (m == 1) ? 0 : (m == 2 ? 1 : 2);
}

// FilterMode hardware para _SourceTex: 0 = Point (Píxel Puro), 1 = Bilinear (Pixel-AA y Suave)
inline int32_t PfFinalFilterMode() {
    return (config::g.upscalerMode.load(std::memory_order_relaxed) == 1) ? 0 : 1;
}

void ForceCameraDataUpscale(void* renderingData) {
    if (!renderingData || !g_hasRdCameraData || !g_hasCdUpscaleMethod) return;
    if (g_offRdCameraData < 16 || g_offCdUpscaleMethod < 16) return;
    const std::size_t off = (g_offRdCameraData - 16) + (g_offCdUpscaleMethod - 16);
    int32_t& field = FieldAt<int32_t>(renderingData, off);
    if (field >= 0 && field <= 2) {
        const int32_t want = PfWantedUpscaleMethod();
        if (field != want) field = want;
    }
}

void ApplyUrpSettingsIfNeeded() {
    if (!fnGraphicsGetCurrentRP || !g_clsUrpAsset) return;
    const uint32_t gen = config::g.generation.load(std::memory_order_acquire);
    void* cam = g_gameCam.load(std::memory_order_relaxed);
    const bool camChanged = (cam != g_lastAppliedCam && IsUnityObjectAlive(cam));
    if (gen == g_appliedGenUrp && !camChanged) return;

    void* rp = fnGraphicsGetCurrentRP(nullptr);
    if (!IsUnityObjectAlive(rp) || !il2cpp::IsInstanceOf(rp, g_clsUrpAsset)) return;

    g_appliedGenUrp = gen;
    if (fnUrpSetRenderScale) {
        fnUrpSetRenderScale(rp, 1.0f, nullptr);
    }

    const int effectiveMode = config::g.upscalerMode.load(std::memory_order_relaxed);
    const int32_t wantedMethod = PfWantedUpscaleMethod();
    // Sea of Stars' custom URP 2D renderer / stripped Android build corrupts
    // tilemap & lighting buffers (cyan/magenta) when MSAA > 1 or FXAA/SMAA is forced.
    const int msaa = 1;
    const int32_t aaMode = 0; // None
    const int32_t aaQual = 0; // Low
    if (fnUrpSetUpscaleMethod) {
        fnUrpSetUpscaleMethod(rp, wantedMethod, nullptr);
    } else if (fnUrpSetUpscalingFilter) {
        const int urpFilter = (effectiveMode == 1) ? 2 : 1; // Point / Linear
        fnUrpSetUpscalingFilter(rp, urpFilter, nullptr);
    }
    if (fnUrpSetMsaa) {
        fnUrpSetMsaa(rp, msaa, nullptr);
    }
    if (IsUnityObjectAlive(cam)) {
        if (fnGetCamData) {
            void* uacd = fnGetCamData(cam, nullptr);
            if (IsUnityObjectAlive(uacd)) {
                if (fnCamSetAA) fnCamSetAA(uacd, aaMode, nullptr);
                if (fnCamSetAAQuality) fnCamSetAAQuality(uacd, aaQual, nullptr);
            }
        }
        g_lastAppliedCam = cam;
    }
    LOGI("Applied URP settings: scale=1.00 upscaleMethod=%d upscaler=%d filterMode=%d msaa=%d aa=%d/%d",
         wantedMethod, effectiveMode, PfFinalFilterMode(), msaa, aaMode, aaQual);
}

void HookScreenGetSafeAreaInjected(Rect* out) {
    if (config::g.ignoreSafeArea.load(std::memory_order_relaxed) && out) {
        const Vec2Int sc = CurrentScreen();
        if (sc.IsValid()) {
            *out = {0.0f, 0.0f, static_cast<float>(sc.x), static_cast<float>(sc.y)};
            return;
        }
    }
    origScreenGetSafeAreaInjected(out);
}

Vec2Int HookCalcFittedRes(Vec2Int refRes, Vec2 maxAR, Vec2 minAR, const void* method) {
    const Vec2Int sc = CurrentScreen();
    if (sc.IsValid()) {
        return ComputeUiSize(sc);
    }
    return origCalcFittedRes(refRes, maxAR, minAR, method);
}

void HookGameSetResolution(void* self, Vec2Int res, const void* method) {
    if (self && g_hasGameResPpc) {
        void* ppc = FieldAt<void*>(self, g_offGameResPpc);
        if (ppc) {
            g_gamePpc.store(ppc, std::memory_order_relaxed);
        }
    }
    const Vec2Int sc = CurrentScreen();
    // Keep offscreen RT locked 1:1 to UI resolution (640x480 on 4:3, 640x360 on 16:9) so stacked UI bitmap fonts never drop pixels.
    const Vec2Int rtRes = sc.IsValid() ? ComputeUiSize(sc) : res;
    if (self && g_hasGameResPpc && g_hasPpcStretch) {
        void* ppc = FieldAt<void*>(self, g_offGameResPpc);
        if (IsUnityObjectAlive(ppc)) {
            FieldAt<uint8_t>(ppc, g_offPpcStretch) = config::g.pixelStretch.load(std::memory_order_relaxed) ? 1 : 0;
        }
    }
    origGameSetResolution(self, rtRes, method);

    // Apply camera zoom exclusively to orthographicSize (PixelPerfectCamera never overwrites it).
    void* cam = (self && g_hasGameResCam) ? FieldAt<void*>(self, g_offGameResCam) : nullptr;
    if (IsUnityObjectAlive(cam)) {
        g_gameCam.store(cam, std::memory_order_relaxed);
        if (fnCameraIsOrtho && fnCameraSetOrthoSize && fnCameraIsOrtho(cam)) {
            const float targetOrtho = (kGameH / config::ZoomFactor()) / 48.0f;
            fnCameraSetOrthoSize(cam, targetOrtho);
        }
    }
}

void InstallRemainingHooksOnMainThread();
void HideInitialSplash(void* runtimeInit);

// SaveManager / TitleSequenceManager / TitleScreen bridge (Save, Load, Quick-Load)
std::atomic<void*> g_saveManager{nullptr};
std::atomic<void*> g_titleSeqMgr{nullptr};
std::atomic<bool> g_saveDataReady{false};
std::atomic<int> g_titleReadyFrames{0};
std::atomic<int> g_titleChoicesFrames{0}; // frames transcurridos desde que se mostraron las opciones del título

uint8_t (*fnSaveMgrCanSave)(void* self, const void* method) = nullptr;
uint8_t (*fnSaveMgrAutoSave)(void* self, const void* method) = nullptr;
uint8_t (*fnSaveMgrSaveLoaded)(void* self, const void* method) = nullptr;
void* (*fnSaveMgrSaveToSlot)(void* self, int32_t targetIndex, const void* method) = nullptr;
void* (*fnSaveMgrGetSlot)(void* self, int32_t slotIndex, const void* method) = nullptr;
void* (*fnSaveMgrGetMostRecent)(void* self, uint8_t includeAutoSaves, const void* method) = nullptr;
uint8_t (*fnSaveMgrCanContinue)(void* self, const void* method) = nullptr;

void (*fnTitleSeqContinueSaveFile)(void* saveSlot, const void* method) = nullptr;
void (*fnTitleSeqOnContinue)(void* self, const void* method) = nullptr;

void (*origSaveMgrOnInitDone)(void* self, const void* method) = nullptr;
void (*origSaveMgrLoadData)(void* self, const void* method) = nullptr;
uint8_t (*origSaveMgrCanSave)(void* self, const void* method) = nullptr;
uint8_t (*origSaveMgrCanContinue)(void* self, const void* method) = nullptr;
void (*origTitleSeqOnTitleLoaded)(void* self, const void* method) = nullptr;
void (*origTitleSeqOnSaveLoaded)(void* self, const void* method) = nullptr;
void (*origTitleSeqOnDestroy)(void* self, const void* method) = nullptr;
void (*origTitleScreenUpdate)(void* self, const void* method) = nullptr;

// v1.0.10: Turbo, Cheats, Heal, Difficulty/Relics, Slot Metadata & Stats Cache
il2cpp::Class* g_clsSaveMgr = nullptr;
il2cpp::Class* g_clsPartyMgr = nullptr;
il2cpp::Class* g_clsRelicMgr = nullptr;
il2cpp::Class* g_clsLevelMgr = nullptr;
il2cpp::Class* g_clsAchMgr = nullptr;

std::atomic<void*> g_charStatsMgr{nullptr};
std::atomic<void*> g_currencyMgr{nullptr};
std::atomic<void*> g_partyMgr{nullptr};
std::atomic<int> g_statsFrameCounter{0};
int g_appliedTurboMode = -1;
std::string g_cachedStats;

// Turbo (UnityEngine.Time)
float (*fnTimeGetTimeScale)(const void* method) = nullptr;
void (*origTimeSetTimeScale)(float value, const void* method) = nullptr;

// CombatDamage offsets & hooks
std::size_t g_offDmgFinal = 0;
bool g_hasDmgFinal = false;
std::size_t g_offDmgOverriden = 0;
bool g_hasDmgOverriden = false;
std::size_t g_offDmgOverride = 0;
bool g_hasDmgOverride = false;
void (*origDmgP2E)(void* self, void* attacker, void* target, const void* method) = nullptr;
void (*origDmgE2P)(void* self, void* attacker, void* target, const void* method) = nullptr;
void (*origDmgIncoming)(void* self, void* target, const void* method) = nullptr;

// CharacterStatsManager hooks & helpers
int32_t (*fnCharStatsGetLevel)(void* self, uint8_t includeUnspentXP, int32_t additionalXP, const void* method) = nullptr;
void (*origCharStatsAwardXP)(void* self, int32_t amount, const void* method) = nullptr;
void (*origCharStatsConsumeCombo)(void* self, int32_t amount, const void* method) = nullptr;
void (*origCharStatsConsumeUlt)(void* self, const void* method) = nullptr;

// CurrencyManager hooks
void (*origCurrencyAward3)(void* self, void* currencyRef, int32_t amount, uint8_t notif, const void* method) = nullptr;
void (*origCurrencyAward4)(void* self, void* currencyRef, int32_t amount, int32_t charId, uint8_t notif, const void* method) = nullptr;

// PlayableCharacterData infinite MP
std::size_t g_offCharCurSP = 0;
bool g_hasCharCurSP = false;
void (*origCharSetSP)(void* self, int32_t sp, const void* method) = nullptr;

// PlayerPartyManager & RelicManager
void (*fnPartyFullHeal)(void* self, const void* method) = nullptr;
void (*origPartySetState)(void* self, const void* method) = nullptr;
void (*fnRelicSetDiff)(void* self, int32_t difficulty, uint8_t updateRelics, const void* method) = nullptr;
void (*fnRelicDisableAll)(void* self, const void* method) = nullptr;

// SaveGameSlot / PartyData / ProgressionSaveData / CheckpointData / LevelReference offsets
std::size_t g_offSlotEmpty = 0;
bool g_hasSlotEmpty = false;
std::size_t g_offSlotParty = 0;
bool g_hasSlotParty = false;
std::size_t g_offSlotProg = 0;
bool g_hasSlotProg = false;
std::size_t g_offSlotCp = 0;
bool g_hasSlotCp = false;

std::size_t g_offPartyLevel = 0;
bool g_hasPartyLevel = false;
std::size_t g_offPartyXP = 0;
bool g_hasPartyXP = false;

std::size_t g_offProgPlayTime = 0;
bool g_hasProgPlayTime = false;
std::size_t g_offProgSaveCount = 0;
bool g_hasProgSaveCount = false;
std::size_t g_offProgDeathCount = 0;
bool g_hasProgDeathCount = false;

std::size_t g_offCpLevel = 0;
bool g_hasCpLevel = false;
std::size_t g_offLevelRefGuid = 0;
bool g_hasLevelRefGuid = false;

bool IsHexGuid(const std::string& s) {
    if (s.size() == 32 || s.size() == 36) {
        for (char c : s) {
            bool hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F') || c == '-';
            if (!hex) return false;
        }
        return true;
    }
    return false;
}

std::string PrettifyLevelId(const std::string& raw) {
    if (raw.empty() || IsHexGuid(raw)) return {};
    std::string s = raw;
    if (s.rfind("LVL_", 0) == 0 || s.rfind("lvl_", 0) == 0) s = s.substr(4);
    else if (s.rfind("Level_", 0) == 0 || s.rfind("level_", 0) == 0) s = s.substr(6);
    else if (s.rfind("SOS_", 0) == 0 || s.rfind("sos_", 0) == 0) s = s.substr(4);
    // Strip leading numeric prefix like "01_"
    if (s.size() > 2 && s[0] >= '0' && s[0] <= '9') {
        std::size_t p = 0;
        while (p < s.size() && s[p] >= '0' && s[p] <= '9') ++p;
        if (p < s.size() && (s[p] == '_' || s[p] == '-')) s = s.substr(p + 1);
    }
    std::string out;
    out.reserve(s.size() + 8);
    for (std::size_t i = 0; i < s.size(); ++i) {
        char c = s[i];
        if (c == '_' || c == '-') {
            if (!out.empty() && out.back() != ' ') out.push_back(' ');
            continue;
        }
        if (i > 0 && c >= 'A' && c <= 'Z') {
            char prev = s[i - 1];
            if (prev >= 'a' && prev <= 'z' && !out.empty() && out.back() != ' ') {
                out.push_back(' ');
            }
        }
        out.push_back(c);
    }
    while (!out.empty() && out.front() == ' ') out.erase(out.begin());
    while (!out.empty() && out.back() == ' ') out.pop_back();
    return out;
}

il2cpp::Class* g_clsLocMgr = nullptr;
std::string ResolveLocText(void* lm, void* dataObj, std::size_t offLocField, bool& outPendingCat);

std::string ResolveLevelGuidName(il2cpp::String* guidStr, bool& outPendingCat) {
    if (!guidStr) return {};
    const std::string raw = il2cpp::StringToUtf8(guidStr);
    if (!raw.empty() && !IsHexGuid(raw)) {
        return PrettifyLevelId(raw);
    }
    void* lvlMgr = g_clsLevelMgr ? il2cpp::GetManagerInstance(g_clsLevelMgr) : nullptr;
    if (!IsUnityObjectAlive(lvlMgr) || !fnLevelMgrGetDef) return {};
    void* def = fnLevelMgrGetDef(lvlMgr, guidStr, nullptr);
    if (!IsUnityObjectAlive(def)) return {};
    if (g_hasLevelDefNameLocId) {
        void* locMgr = g_clsLocMgr ? il2cpp::GetManagerInstance(g_clsLocMgr) : nullptr;
        std::string locName = ResolveLocText(locMgr, def, g_offLevelDefNameLocId, outPendingCat);
        if (!locName.empty()) return locName;
    }
    if (g_hasLevelDefId) {
        auto* lid = FieldAt<il2cpp::String*>(def, g_offLevelDefId);
        if (lid) {
            return PrettifyLevelId(il2cpp::StringToUtf8(lid));
        }
    }
    return {};
}

std::string FormatPlayTime(double seconds) {
    if (!(seconds > 0.0) || seconds > 36000000.0) return {};
    const int64_t totalMin = static_cast<int64_t>(seconds / 60.0);
    const int64_t hrs = totalMin / 60;
    const int64_t mins = totalMin % 60;
    char buf[32];
    std::snprintf(buf, sizeof(buf), "%02lldh %02lldm",
                  static_cast<long long>(hrs), static_cast<long long>(mins));
    return std::string(buf);
}

void ReadSlotSummary(void* slot, int& outLevel, int& outXp, double& outPlayTime,
                     uint32_t& outSaves, uint32_t& outDeaths, std::string& outZone,
                     std::string& outSummary, bool& outPendingCat) {
    outLevel = 0;
    outXp = 0;
    outPlayTime = 0.0;
    outSaves = 0;
    outDeaths = 0;
    outZone.clear();
    outSummary.clear();
    if (!slot) return;
    if (g_hasSlotEmpty && FieldAt<uint8_t>(slot, g_offSlotEmpty) != 0) return;

    if (g_hasSlotParty) {
        void* pd = FieldAt<void*>(slot, g_offSlotParty);
        if (pd) {
            if (g_hasPartyLevel) outLevel = FieldAt<int32_t>(pd, g_offPartyLevel);
            if (g_hasPartyXP) outXp = FieldAt<int32_t>(pd, g_offPartyXP);
        }
    }
    if (g_hasSlotProg) {
        void* pr = FieldAt<void*>(slot, g_offSlotProg);
        if (pr) {
            if (g_hasProgPlayTime) outPlayTime = FieldAt<double>(pr, g_offProgPlayTime);
            if (g_hasProgSaveCount) outSaves = FieldAt<uint32_t>(pr, g_offProgSaveCount);
            if (g_hasProgDeathCount) outDeaths = FieldAt<uint32_t>(pr, g_offProgDeathCount);
        }
    }
    if (g_hasSlotCp && g_hasCpLevel && g_hasLevelRefGuid && g_offCpLevel >= 0x10 && g_offLevelRefGuid >= 0x10) {
        const std::size_t off = g_offSlotCp + (g_offCpLevel - 0x10) + (g_offLevelRefGuid - 0x10);
        auto* str = FieldAt<il2cpp::String*>(slot, off);
        if (str) {
            outZone = ResolveLevelGuidName(str, outPendingCat);
        }
    }

    std::ostringstream oss;
    if (outLevel > 0 && outLevel < 999) {
        oss << "Nv." << outLevel;
    }
    const std::string pt = FormatPlayTime(outPlayTime);
    if (!pt.empty()) {
        if (oss.tellp() > 0) oss << " · ";
        oss << pt;
    }
    if (!outZone.empty()) {
        if (oss.tellp() > 0) oss << " · ";
        oss << outZone;
    }
    outSummary = oss.str();
}

// v1.0.12: Live Achievements reader & cache (AchievementManager, AchievementData, LocalizationManager)
std::atomic<void*> g_achMgr{nullptr};
std::string g_cachedAchievements;
int g_achUnlockedCount = 0;
int g_achTotalCount = 0;

void* (*fnAchMgrGetAll)(void* self, const void* method) = nullptr;
void* (*fnAchMgrGetState)(void* self, void* achRef, const void* method) = nullptr;
void* (*fnAchDataGetRef)(void* self, const void* method) = nullptr;
void* (*fnLocGetText1)(void* self, il2cpp::String* locId, const void* method) = nullptr;
void* (*fnLocGetText4)(void* self, il2cpp::String* cat, il2cpp::String* locId, void* controller, void* player, const void* method) = nullptr;
uint8_t (*fnLocIsCatLoaded)(void* self, il2cpp::String* cat, const void* method) = nullptr;
uint8_t (*fnLocIsCatLoading)(void* self, il2cpp::String* cat, const void* method) = nullptr;
void (*fnLocLoadCategory)(void* self, il2cpp::String* cat, const void* method) = nullptr;
void (*origAchRestoreSaveData)(void* self, void* saveData, const void* method) = nullptr;
std::atomic<bool> g_achLocPending{false};
std::atomic<int> g_achRetryFrames{0};

std::size_t g_offAchName = 0;
bool g_hasAchName = false;
std::size_t g_offAchDesc = 0;
bool g_hasAchDesc = false;
std::size_t g_offAchHidden = 0;
bool g_hasAchHidden = false;
std::size_t g_offAchValue = 0;
bool g_hasAchValue = false;
std::size_t g_offAchSort = 0;
bool g_hasAchSort = false;
std::size_t g_offAchSteamId = 0;
bool g_hasAchSteamId = false;
std::size_t g_offAchDisableMobile = 0;
bool g_hasAchDisableMobile = false;

std::size_t g_offAchStateUnlocked = 0;
bool g_hasAchStateUnlocked = false;
std::size_t g_offAchStateProgress = 0;
bool g_hasAchStateProgress = false;

std::size_t g_offLocCatStr = 0;
bool g_hasLocCatStr = false;
std::size_t g_offLocIdStr = 0;
bool g_hasLocIdStr = false;

std::string SanitizePipeField(const std::string& s) {
    std::string out;
    out.reserve(s.size());
    for (char c : s) {
        if (c == '|' || c == '\n' || c == '\r') out.push_back(' ');
        else out.push_back(c);
    }
    while (!out.empty() && out.front() == ' ') out.erase(out.begin());
    while (!out.empty() && out.back() == ' ') out.pop_back();
    return out;
}

std::string PrettifyAchievementId(const std::string& raw) {
    if (raw.empty()) return {};
    std::string s = raw;
    if (s.rfind("ACH_", 0) == 0 || s.rfind("ach_", 0) == 0) {
        s = s.substr(4);
    }
    std::string out;
    out.reserve(s.size() + 8);
    for (std::size_t i = 0; i < s.size(); ++i) {
        char c = s[i];
        if (c == '_' || c == '-') {
            if (!out.empty() && out.back() != ' ') out.push_back(' ');
            continue;
        }
        if (i > 0 && c >= 'A' && c <= 'Z') {
            char prev = s[i - 1];
            if (prev >= 'a' && prev <= 'z' && !out.empty() && out.back() != ' ') {
                out.push_back(' ');
            }
        }
        out.push_back(c);
    }
    return SanitizePipeField(out);
}

std::string ResolveLocText(void* lm, void* achData, std::size_t offLocField, bool& outPendingCat) {
    if (!achData || !g_hasLocIdStr || g_offLocIdStr < 0x10) return {};
    auto* catStr = (g_hasLocCatStr && g_offLocCatStr >= 0x10)
            ? FieldAt<il2cpp::String*>(achData, offLocField + (g_offLocCatStr - 0x10))
            : nullptr;
    auto* locStr = FieldAt<il2cpp::String*>(achData, offLocField + (g_offLocIdStr - 0x10));
    if (!locStr) return {};
    const std::string rawKey = il2cpp::StringToUtf8(locStr);
    if (rawKey.empty()) return {};
    if (IsUnityObjectAlive(lm)) {
        il2cpp::String* resolvedObj = nullptr;
        if (catStr != nullptr) {
            if (fnLocIsCatLoaded && !fnLocIsCatLoaded(lm, catStr, nullptr)) {
                outPendingCat = true;
                if (fnLocLoadCategory && (!fnLocIsCatLoading || !fnLocIsCatLoading(lm, catStr, nullptr))) {
                    fnLocLoadCategory(lm, catStr, nullptr);
                }
                return {};
            }
            if (fnLocGetText4) {
                resolvedObj = static_cast<il2cpp::String*>(fnLocGetText4(lm, catStr, locStr, nullptr, nullptr, nullptr));
            }
        }
        if (!resolvedObj && fnLocGetText1) {
            resolvedObj = static_cast<il2cpp::String*>(fnLocGetText1(lm, locStr, nullptr));
        }
        if (resolvedObj) {
            const std::string res = SanitizePipeField(il2cpp::StringToUtf8(resolvedObj));
            if (!res.empty()
                    && res != rawKey
                    && res.find("::") == std::string::npos
                    && res.find('[') == std::string::npos
                    && res.rfind("UnknownCategory", 0) != 0
                    && res.rfind("ACHIEVEMENT_", 0) != 0) {
                return res;
            }
        }
    }
    return {};
}

void ReadAndCacheAchievements() {
    void* am = g_achMgr.load(std::memory_order_relaxed);
    if (!IsUnityObjectAlive(am) && g_clsAchMgr) {
        am = il2cpp::GetManagerInstance(g_clsAchMgr);
        if (IsUnityObjectAlive(am)) g_achMgr.store(am, std::memory_order_relaxed);
    }
    if (!IsUnityObjectAlive(am) || !fnAchMgrGetAll) return;

    void* listObj = fnAchMgrGetAll(am, nullptr);
    if (!listObj || !il2cpp::g.object_get_class) return;

    il2cpp::Class* listCls = il2cpp::g.object_get_class(listObj);
    if (!listCls) return;
    std::size_t offItems = 0, offSize = 0;
    if (!il2cpp::FindFieldOffset(listCls, "_items", offItems) ||
        !il2cpp::FindFieldOffset(listCls, "_size", offSize)) {
        return;
    }
    void* items = FieldAt<void*>(listObj, offItems);
    const int32_t size = FieldAt<int32_t>(listObj, offSize);
    if (!items || size <= 0 || size > 256) return;

    uint32_t arrLen = 0;
    if (il2cpp::g.array_length) {
        arrLen = il2cpp::g.array_length(items);
    } else {
        arrLen = *reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(items) + 0x18);
    }
    const int32_t count = std::min<int32_t>(size, static_cast<int32_t>(std::min<uint32_t>(arrLen, 256u)));
    if (count <= 0) return;

    void* lm = g_clsLocMgr ? il2cpp::GetManagerInstance(g_clsLocMgr) : nullptr;

    struct AchRow {
        uint32_t sortOrder;
        bool unlocked;
        uint32_t progress;
        uint32_t target;
        bool hidden;
        std::string title;
        std::string desc;
    };
    std::vector<AchRow> rows;
    rows.reserve(static_cast<std::size_t>(count));
    int unlockedCount = 0;
    bool pendingCat = false;

    auto** dataArr = reinterpret_cast<void**>(static_cast<uint8_t*>(items) + 0x20);
    for (int32_t i = 0; i < count; ++i) {
        void* data = dataArr[i];
        if (!data) continue;
        if (g_hasAchDisableMobile && FieldAt<uint8_t>(data, g_offAchDisableMobile) != 0) continue;

        AchRow row{};
        row.sortOrder = g_hasAchSort ? FieldAt<uint32_t>(data, g_offAchSort) : static_cast<uint32_t>(i);
        row.hidden = g_hasAchHidden && (FieldAt<uint8_t>(data, g_offAchHidden) != 0);
        row.target = g_hasAchValue ? std::max<uint32_t>(1u, FieldAt<uint32_t>(data, g_offAchValue)) : 1u;

        if (fnAchDataGetRef && fnAchMgrGetState) {
            void* achRef = fnAchDataGetRef(data, nullptr);
            if (achRef) {
                void* st = fnAchMgrGetState(am, achRef, nullptr);
                if (st) {
                    row.unlocked = g_hasAchStateUnlocked && (FieldAt<uint8_t>(st, g_offAchStateUnlocked) != 0);
                    row.progress = g_hasAchStateProgress ? FieldAt<uint32_t>(st, g_offAchStateProgress) : 0u;
                }
            }
        }
        if (row.unlocked) {
            unlockedCount++;
            if (row.progress < row.target) row.progress = row.target;
        }

        if (g_hasAchName) row.title = ResolveLocText(lm, data, g_offAchName, pendingCat);
        if (row.title.empty() && g_hasAchSteamId) {
            auto* sid = FieldAt<il2cpp::String*>(data, g_offAchSteamId);
            if (sid) row.title = PrettifyAchievementId(il2cpp::StringToUtf8(sid));
        }
        if (row.title.empty()) {
            row.title = "Logro " + std::to_string(i + 1);
        }
        if (g_hasAchDesc) row.desc = ResolveLocText(lm, data, g_offAchDesc, pendingCat);
        row.title = SanitizePipeField(row.title);
        row.desc = SanitizePipeField(row.desc);

        rows.push_back(std::move(row));
    }

    g_achLocPending.store(pendingCat, std::memory_order_relaxed);
    if (pendingCat) {
        return; // wait until localization category finishes loading before writing cache
    }

    if (rows.empty()) return;
    std::sort(rows.begin(), rows.end(), [](const AchRow& a, const AchRow& b) {
        if (a.unlocked != b.unlocked) return a.unlocked > b.unlocked;
        return a.sortOrder < b.sortOrder;
    });

    std::ostringstream oss;
    for (const auto& r : rows) {
        oss << (r.unlocked ? 1 : 0) << '|'
            << r.progress << '|'
            << r.target << '|'
            << (r.hidden ? 1 : 0) << '|'
            << r.title << '|'
            << r.desc << '\n';
    }
    const std::string payload = oss.str();
    {
        std::lock_guard<std::mutex> lk(g_stateMutex);
        g_cachedAchievements = payload;
        g_achUnlockedCount = unlockedCount;
        g_achTotalCount = static_cast<int>(rows.size());
    }

    const std::string achPath = config::AchievementsCachePath();
    if (!achPath.empty()) {
        std::ofstream out(achPath, std::ios::trunc);
        if (out.is_open()) {
            out << payload;
        }
    }
}

void HookAchRestoreSaveData(void* self, void* saveData, const void* method) {
    if (self) g_achMgr.store(self, std::memory_order_relaxed);
    origAchRestoreSaveData(self, saveData, method);
    ReadAndCacheAchievements();
}

void RefreshSlotsAndStatsCache() {
    ReadAndCacheAchievements();

    void* sm = g_saveManager.load(std::memory_order_relaxed);
    if (!IsUnityObjectAlive(sm) && g_clsSaveMgr) {
        sm = il2cpp::GetManagerInstance(g_clsSaveMgr);
        if (IsUnityObjectAlive(sm)) g_saveManager.store(sm, std::memory_order_relaxed);
    }

    int liveLevel = 0, liveXp = 0;
    double livePlayTime = 0.0;
    uint32_t liveSaves = 0, liveDeaths = 0;
    std::string liveZone;

    std::ostringstream fileOut;
    bool pendingZoneCat = false;
    if (IsUnityObjectAlive(sm)) {
        for (int i = 0; i <= kSaveSlotCount; ++i) {
            void* slot = nullptr;
            if (i == 0 && fnSaveMgrGetMostRecent) {
                slot = fnSaveMgrGetMostRecent(sm, 1, nullptr);
            } else if (i >= 1 && fnSaveMgrGetSlot) {
                slot = fnSaveMgrGetSlot(sm, i - 1, nullptr);
            }
            if (!slot) continue;
            int lv = 0, xp = 0;
            double pt = 0.0;
            uint32_t sv = 0, dt = 0;
            std::string zn, sum;
            ReadSlotSummary(slot, lv, xp, pt, sv, dt, zn, sum, pendingZoneCat);
            if (!sum.empty()) {
                fileOut << "slot" << i << "=" << sum << "\n";
            }
            if (i == 0) {
                liveLevel = lv;
                liveXp = xp;
                livePlayTime = pt;
                liveSaves = sv;
                liveDeaths = dt;
                liveZone = zn;
            }
        }
    }

    if (liveZone.empty() && g_clsLevelMgr && fnLevelMgrGetCurrentLevel) {
        void* lvlMgr = il2cpp::GetManagerInstance(g_clsLevelMgr);
        if (IsUnityObjectAlive(lvlMgr)) {
            il2cpp::String* curGuid = fnLevelMgrGetCurrentLevel(lvlMgr, nullptr);
            if (curGuid) {
                liveZone = ResolveLevelGuidName(curGuid, pendingZoneCat);
            }
        }
    }
    if (pendingZoneCat) {
        g_achLocPending.store(true, std::memory_order_relaxed);
    }

    void* csm = g_charStatsMgr.load(std::memory_order_relaxed);
    if (IsUnityObjectAlive(csm) && fnCharStatsGetLevel) {
        const int32_t curLv = fnCharStatsGetLevel(csm, 0, 0, nullptr);
        if (curLv > 0 && curLv < 999) liveLevel = curLv;
    }

    int achUnl = 0, achTot = 0;
    {
        std::lock_guard<std::mutex> lk(g_stateMutex);
        achUnl = g_achUnlockedCount;
        achTot = g_achTotalCount;
    }

    std::ostringstream st;
    st << "level=" << liveLevel << "\n";
    st << "xp=" << liveXp << "\n";
    st << "playTime=" << FormatPlayTime(livePlayTime) << "\n";
    st << "zone=" << liveZone << "\n";
    st << "saves=" << liveSaves << "\n";
    st << "deaths=" << liveDeaths << "\n";
    if (achTot > 0) {
        st << "achievements=" << achUnl << "/" << achTot << "\n";
    }
    st << "hooks=" << g_hookCount.load(std::memory_order_relaxed) << "\n";
    st << "turbo=" << std::fixed << std::setprecision(1) << config::TurboScale() << "x\n";

    const std::string statsStr = st.str();
    {
        std::lock_guard<std::mutex> lk(g_stateMutex);
        g_cachedStats = statsStr;
    }

    const std::string path = config::SlotsCachePath();
    if (!path.empty()) {
        std::string content = fileOut.str();
        if (!content.empty() || achTot > 0) {
            content += "stats_level=" + std::to_string(liveLevel) + "\n";
            content += "stats_time=" + FormatPlayTime(livePlayTime) + "\n";
            content += "stats_saves=" + std::to_string(liveSaves) + "\n";
            content += "stats_deaths=" + std::to_string(liveDeaths) + "\n";
            content += "stats_zone=" + liveZone + "\n";
            if (achTot > 0) {
                content += "stats_ach=" + std::to_string(achUnl) + "/" + std::to_string(achTot) + "\n";
            }
            std::ofstream out(path, std::ios::trunc);
            if (out.is_open()) {
                out << content;
            }
        }
    }
}

void HookTimeSetTimeScale(float value, const void* method) {
    if (value <= 0.05f) {
        origTimeSetTimeScale(value, method);
        return;
    }
    const float mult = config::TurboScale();
    const float scaled = std::min(4.0f, value * mult);
    origTimeSetTimeScale(scaled, method);
}

void ApplyTurboIfNeeded() {
    if (!origTimeSetTimeScale) return;
    const int mode = config::g.turboMode.load(std::memory_order_relaxed);
    if (mode == g_appliedTurboMode) return;
    const float cur = fnTimeGetTimeScale ? fnTimeGetTimeScale(nullptr) : 1.0f;
    if (cur > 0.05f) {
        g_appliedTurboMode = mode;
        origTimeSetTimeScale(config::TurboScale(), nullptr);
        LOGI("Applied turbo timeScale=%.2fx (mode=%d)", config::TurboScale(), mode);
    }
}

void HookDmgP2E(void* self, void* attacker, void* target, const void* method) {
    origDmgP2E(self, attacker, target, method);
    if (!self || !g_hasDmgFinal) return;
    const int mult = config::g.damageMult.load(std::memory_order_relaxed);
    if (mult <= 0) return;
    int32_t& dmg = FieldAt<int32_t>(self, g_offDmgFinal);
    if (dmg <= 0) return;
    if (mult == 3) {
        dmg = 9999;
    } else {
        const int64_t factor = (mult == 1) ? 2 : 4;
        dmg = static_cast<int32_t>(std::min<int64_t>(99999, static_cast<int64_t>(dmg) * factor));
    }
}

void ZeroIncomingDamage(void* self) {
    if (!self || !config::g.godMode.load(std::memory_order_relaxed)) return;
    if (g_hasDmgFinal) FieldAt<int32_t>(self, g_offDmgFinal) = 0;
    if (g_hasDmgOverriden && g_hasDmgOverride) {
        FieldAt<uint8_t>(self, g_offDmgOverriden) = 1;
        FieldAt<int32_t>(self, g_offDmgOverride) = 0;
    }
}

void HookDmgE2P(void* self, void* attacker, void* target, const void* method) {
    origDmgE2P(self, attacker, target, method);
    ZeroIncomingDamage(self);
}

void HookDmgIncoming(void* self, void* target, const void* method) {
    origDmgIncoming(self, target, method);
    ZeroIncomingDamage(self);
}

void HookCharStatsAwardXP(void* self, int32_t amount, const void* method) {
    if (self) g_charStatsMgr.store(self, std::memory_order_relaxed);
    const int m = config::g.xpMult.load(std::memory_order_relaxed);
    if (amount > 0 && m > 0) {
        const int64_t factor = (m == 1) ? 2 : 4;
        amount = static_cast<int32_t>(std::min<int64_t>(9999999, static_cast<int64_t>(amount) * factor));
    }
    origCharStatsAwardXP(self, amount, method);
}

void HookCharStatsConsumeCombo(void* self, int32_t amount, const void* method) {
    if (self) g_charStatsMgr.store(self, std::memory_order_relaxed);
    if (config::g.infiniteComboUlt.load(std::memory_order_relaxed)) return;
    origCharStatsConsumeCombo(self, amount, method);
}

void HookCharStatsConsumeUlt(void* self, const void* method) {
    if (self) g_charStatsMgr.store(self, std::memory_order_relaxed);
    if (config::g.infiniteComboUlt.load(std::memory_order_relaxed)) return;
    origCharStatsConsumeUlt(self, method);
}

void HookCurrencyAward3(void* self, void* currencyRef, int32_t amount, uint8_t notif, const void* method) {
    if (self) g_currencyMgr.store(self, std::memory_order_relaxed);
    const int m = config::g.goldMult.load(std::memory_order_relaxed);
    if (amount > 0 && m > 0) {
        const int64_t factor = (m == 1) ? 2 : 4;
        amount = static_cast<int32_t>(std::min<int64_t>(999999, static_cast<int64_t>(amount) * factor));
    }
    origCurrencyAward3(self, currencyRef, amount, notif, method);
}

void HookCurrencyAward4(void* self, void* currencyRef, int32_t amount, int32_t charId, uint8_t notif, const void* method) {
    if (self) g_currencyMgr.store(self, std::memory_order_relaxed);
    const int m = config::g.goldMult.load(std::memory_order_relaxed);
    if (amount > 0 && m > 0) {
        const int64_t factor = (m == 1) ? 2 : 4;
        amount = static_cast<int32_t>(std::min<int64_t>(999999, static_cast<int64_t>(amount) * factor));
    }
    origCurrencyAward4(self, currencyRef, amount, charId, notif, method);
}

void HookCharSetSP(void* self, int32_t sp, const void* method) {
    if (self && g_hasCharCurSP && config::g.infiniteMp.load(std::memory_order_relaxed)) {
        const int32_t cur = FieldAt<int32_t>(self, g_offCharCurSP);
        if (sp < cur) sp = cur;
    }
    origCharSetSP(self, sp, method);
}

void HookPartySetState(void* self, const void* method) {
    if (self) g_partyMgr.store(self, std::memory_order_relaxed);
    origPartySetState(self, method);
}

void ProcessCheatActions() {
    if (config::g.pendingHealParty.exchange(false, std::memory_order_acq_rel)) {
        void* ppm = g_partyMgr.load(std::memory_order_relaxed);
        if (!IsUnityObjectAlive(ppm) && g_clsPartyMgr) {
            ppm = il2cpp::GetManagerInstance(g_clsPartyMgr);
            if (IsUnityObjectAlive(ppm)) g_partyMgr.store(ppm, std::memory_order_relaxed);
        }
        if (IsUnityObjectAlive(ppm) && fnPartyFullHeal) {
            fnPartyFullHeal(ppm, nullptr);
            jni_bridge::ShowGameToast("Grupo curado al 100% (HP y MP).");
            LOGI("FullHealParty executed");
        } else {
            jni_bridge::ShowGameToast("Entra en una partida para curar al grupo.");
        }
    }

    const int diffReq = config::g.pendingDifficulty.exchange(-1, std::memory_order_acq_rel);
    if (diffReq >= 0) {
        void* rm = g_clsRelicMgr ? il2cpp::GetManagerInstance(g_clsRelicMgr) : nullptr;
        if (!IsUnityObjectAlive(rm)) {
            jni_bridge::ShowGameToast("Entra en una partida para cambiar reliquias.");
        } else if (diffReq == 3) {
            if (fnRelicDisableAll) {
                fnRelicDisableAll(rm, nullptr);
                jni_bridge::ShowGameToast("Todas las reliquias desactivadas.");
            }
        } else if (fnRelicSetDiff) {
            // EGameDifficulty: 1=Easy, 2=Normal, 3=Hard
            const int32_t target = (diffReq == 0) ? 1 : (diffReq == 2 ? 3 : 2);
            fnRelicSetDiff(rm, target, 1, nullptr);
            jni_bridge::ShowGameToast(diffReq == 0 ? "Modo Historia (Reliquias fácil) activado."
                                                   : (diffReq == 2 ? "Modo Difícil activado." : "Modo Normal activado."));
        }
    }
}

void HookSaveMgrOnInitDone(void* self, const void* method) {
    if (self) g_saveManager.store(self, std::memory_order_relaxed);
    origSaveMgrOnInitDone(self, method);
    g_saveDataReady.store(true, std::memory_order_release);
    RefreshSlotsAndStatsCache();
}

void HookSaveMgrLoadData(void* self, const void* method) {
    if (self) g_saveManager.store(self, std::memory_order_relaxed);
    origSaveMgrLoadData(self, method);
}

uint8_t HookSaveMgrCanSave(void* self, const void* method) {
    if (self) g_saveManager.store(self, std::memory_order_relaxed);
    return origSaveMgrCanSave(self, method);
}

uint8_t HookSaveMgrCanContinue(void* self, const void* method) {
    if (self) {
        g_saveManager.store(self, std::memory_order_relaxed);
        g_saveDataReady.store(true, std::memory_order_release);
    }
    return origSaveMgrCanContinue(self, method);
}

void (*fnSaveMgrLoadSlotSetLast)(void* self, void* slot, const void* method) = nullptr;
void (*fnTitleAssignCtrl)(void* self, const void* method) = nullptr;
void (*fnTitleOnContinue)(void* self, const void* method) = nullptr;
std::atomic<void*> g_titleScreen{nullptr};
std::atomic<bool> g_titleSeqLoaded{false};
std::atomic<bool> g_titleChoicesShown{false};
std::atomic<int> g_inGameLoadDelay{0};

void HookTitleSeqOnTitleLoaded(void* self, const void* method) {
    if (self) {
        g_titleSeqMgr.store(self, std::memory_order_relaxed);
        g_titleSeqLoaded.store(true, std::memory_order_release);
        g_titleReadyFrames.store(0, std::memory_order_release);
        g_titleChoicesShown.store(false, std::memory_order_release);
        g_titleChoicesFrames.store(0, std::memory_order_release);
    }
    origTitleSeqOnTitleLoaded(self, method);
}

void HookTitleSeqOnSaveLoaded(void* self, const void* method) {
    if (self) g_titleSeqMgr.store(self, std::memory_order_relaxed);
    g_saveDataReady.store(true, std::memory_order_release);
    origTitleSeqOnSaveLoaded(self, method);
}

void HookTitleSeqOnDestroy(void* self, const void* method) {
    if (self && g_titleSeqMgr.load(std::memory_order_relaxed) == self) {
        g_titleSeqMgr.store(nullptr, std::memory_order_relaxed);
        g_titleSeqLoaded.store(false, std::memory_order_release);
        g_titleChoicesShown.store(false, std::memory_order_release);
        g_titleScreen.store(nullptr, std::memory_order_relaxed);
        g_titleReadyFrames.store(0, std::memory_order_release);
        g_titleChoicesFrames.store(0, std::memory_order_release);
    }
    origTitleSeqOnDestroy(self, method);
}

void TriggerLoadSlot(int req, void* titleScreen) {
    void* sm = g_saveManager.load(std::memory_order_relaxed);
    void* tsm = g_titleSeqMgr.load(std::memory_order_relaxed);
    if (!IsUnityObjectAlive(titleScreen)) {
        titleScreen = g_titleScreen.load(std::memory_order_relaxed);
    }
    if (IsUnityObjectAlive(titleScreen) && fnTitleAssignCtrl) {
        fnTitleAssignCtrl(titleScreen, nullptr);
    }
    if (req == 0) {
        if (IsUnityObjectAlive(tsm) && fnTitleSeqOnContinue) {
            LOGI("QuickLoad req=0 via TitleSequenceManager.OnContinueSelected");
            fnTitleSeqOnContinue(tsm, nullptr);
            jni_bridge::ShowGameToast("Cargando partida…");
            return;
        }
        if (IsUnityObjectAlive(titleScreen) && fnTitleOnContinue) {
            LOGI("QuickLoad req=0 via TitleScreen.OnContinue");
            fnTitleOnContinue(titleScreen, nullptr);
            jni_bridge::ShowGameToast("Cargando partida…");
            return;
        }
    }
    if (IsUnityObjectAlive(sm) && fnTitleSeqContinueSaveFile) {
        if (req > kSaveSlotCount) {
            LOGW("QuickLoad req=%d fuera de rango (max %d)", req, kSaveSlotCount);
            jni_bridge::ShowGameToast("Esa ranura no existe.");
            return;
        }
        void* slot = nullptr;
        if (req >= 1 && fnSaveMgrGetSlot) {
            slot = fnSaveMgrGetSlot(sm, req - 1, nullptr);
        }
        // Solo la carga de "última partida" (req=0) usa la más reciente.
        // Una ranura concreta vacía no debe cargar otra partida.
        if (req == 0 && !slot && fnSaveMgrGetMostRecent) {
            slot = fnSaveMgrGetMostRecent(sm, 1, nullptr);
        }
        if (!slot && req >= 1) {
            LOGI("QuickLoad req=%d: ranura vacía", req);
            jni_bridge::ShowGameToast("Esta ranura está vacía.");
            return;
        }
        if (slot) {
            if (fnSaveMgrLoadSlotSetLast) {
                fnSaveMgrLoadSlotSetLast(sm, slot, nullptr);
            }
            LOGI("Triggering ContinueSaveFile for req=%d (LoadSaveSlotAndSetLastIndex called=%d)",
                 req, fnSaveMgrLoadSlotSetLast ? 1 : 0);
            fnTitleSeqContinueSaveFile(slot, nullptr);
            jni_bridge::ShowGameToast("Cargando partida…");
            return;
        }
    }
    jni_bridge::ShowGameToast("No se encontraron partidas guardadas.");
}

// v1.0.12: Hide TitleScreen native Options / More Games / Support buttons
il2cpp::Class* g_clsGameObject = nullptr;
il2cpp::Class* g_clsTitleMobile = nullptr;
std::size_t g_offTitleOptionsBtn = 0;
bool g_hasTitleOptionsBtn = false;
std::size_t g_offTitleMoreGamesBtn = 0;
bool g_hasTitleMoreGamesBtn = false;
std::size_t g_offTitleSupportBtn = 0;
bool g_hasTitleSupportBtn = false;
void (*origTitleMobileRefresh)(void* self, const void* method) = nullptr;
void (*origTitleMobileShowChoices)(void* self, const void* method) = nullptr;

// v1.0.12: Synced Audio, Brightness, and Language (AudioManager, PostProcessManager, LocalizationManager)
il2cpp::Class* g_clsAudioMgr = nullptr;
il2cpp::Class* g_clsPostProcMgr = nullptr;
int32_t (*fnAudioGetVol)(void* self, int32_t bus, const void* method) = nullptr;
void (*fnAudioSetVol)(void* self, int32_t bus, int32_t value, const void* method) = nullptr;
float (*fnPpGetBright)(void* self, const void* method) = nullptr;
void (*fnPpSetBright)(void* self, float brightness, const void* method) = nullptr;
int32_t (*fnLocGetLang)(void* self, const void* method) = nullptr;
void (*fnLocSetLang)(void* self, int32_t lang, const void* method) = nullptr;
uint32_t g_appliedGameOptsGen = 0;
int g_detectedAudioMax = 0;
bool g_hasOrigBrightness = false;
float g_origBrightness = 0.0f;

void HideUnityObject(void* obj) {
    if (!IsUnityObjectAlive(obj) || !fnGameObjectSetActive) return;
    if (g_clsGameObject && il2cpp::IsInstanceOf(obj, g_clsGameObject)) {
        fnGameObjectSetActive(obj, 0);
        return;
    }
    if (fnComponentGetGameObject) {
        void* go = fnComponentGetGameObject(obj);
        if (IsUnityObjectAlive(go)) {
            fnGameObjectSetActive(go, 0);
        }
    }
}

void HideTitleScreenButtons(void* titleScreen) {
    if (!IsUnityObjectAlive(titleScreen)) return;
    if (g_hasTitleOptionsBtn) {
        HideUnityObject(FieldAt<void*>(titleScreen, g_offTitleOptionsBtn));
    }
    if (g_clsTitleMobile && il2cpp::IsInstanceOf(titleScreen, g_clsTitleMobile)) {
        if (g_hasTitleMoreGamesBtn) {
            HideUnityObject(FieldAt<void*>(titleScreen, g_offTitleMoreGamesBtn));
        }
        if (g_hasTitleSupportBtn) {
            HideUnityObject(FieldAt<void*>(titleScreen, g_offTitleSupportBtn));
        }
    }
}

void HookTitleMobileRefresh(void* self, const void* method) {
    origTitleMobileRefresh(self, method);
    HideTitleScreenButtons(self);
}

void HookTitleMobileShowChoices(void* self, const void* method) {
    if (self) {
        g_titleScreen.store(self, std::memory_order_relaxed);
    }
    origTitleMobileShowChoices(self, method);
    if (self) {
        // Marcar solo cuando las opciones ya están mostradas de verdad
        g_titleChoicesFrames.store(0, std::memory_order_release);
        g_titleChoicesShown.store(true, std::memory_order_release);
    }
    HideTitleScreenButtons(self);
}

void ApplyGameOptionsIfNeeded() {
    const uint32_t gen = config::g.gameOptsGen.load(std::memory_order_acquire);
    if (gen == g_appliedGameOptsGen) return;

    void* am = g_clsAudioMgr ? il2cpp::GetManagerInstance(g_clsAudioMgr) : nullptr;
    if (!IsUnityObjectAlive(am)) return;

    g_appliedGameOptsGen = gen;

    if (fnAudioSetVol) {
        if (g_detectedAudioMax <= 0) {
            int cur = fnAudioGetVol ? fnAudioGetVol(am, 0, nullptr) : 100;
            g_detectedAudioMax = (cur > 0 && cur <= 20) ? 15 : 100;
            LOGI("Detected AudioManager volume max=%d (cur=%d)", g_detectedAudioMax, cur);
        }
        auto scale = [](int pct) -> int32_t {
            return static_cast<int32_t>(std::lround(std::clamp(pct, 0, 100) * g_detectedAudioMax / 100.0f));
        };
        const int32_t vMaster = scale(config::g.volMaster.load(std::memory_order_relaxed));
        const int32_t vMusic = scale(config::g.volMusic.load(std::memory_order_relaxed));
        const int32_t vSfx = scale(config::g.volSfx.load(std::memory_order_relaxed));
        const int32_t vAmb = scale(config::g.volAmbience.load(std::memory_order_relaxed));
        // AudioBus: 0=Master, 1=Ambience, 2=Environmental, 3=Music, 4=SFX, 5=UI, 6=Dialog
        fnAudioSetVol(am, 0, vMaster, nullptr);
        fnAudioSetVol(am, 1, vAmb, nullptr);
        fnAudioSetVol(am, 2, vAmb, nullptr);
        fnAudioSetVol(am, 3, vMusic, nullptr);
        fnAudioSetVol(am, 4, vSfx, nullptr);
        fnAudioSetVol(am, 5, vSfx, nullptr);
        fnAudioSetVol(am, 6, vSfx, nullptr);
    }

    void* ppm = g_clsPostProcMgr ? il2cpp::GetManagerInstance(g_clsPostProcMgr) : nullptr;
    if (IsUnityObjectAlive(ppm) && fnPpSetBright) {
        if (!g_hasOrigBrightness && fnPpGetBright) {
            g_origBrightness = fnPpGetBright(ppm, nullptr);
            g_hasOrigBrightness = true;
            LOGI("Captured original game brightness=%.3f", g_origBrightness);
        }
        const int bPct = config::g.brightness.load(std::memory_order_relaxed);
        float targetB = g_origBrightness;
        if (bPct != 100) {
            if (std::fabs(g_origBrightness) < 0.25f) {
                targetB = g_origBrightness + (bPct - 100) * 0.01f;
            } else {
                targetB = g_origBrightness * (bPct / 100.0f);
            }
        }
        fnPpSetBright(ppm, targetB, nullptr);
    }

    const int langPref = config::g.gameLang.load(std::memory_order_relaxed);
    if (langPref == 1 || langPref == 2) {
        void* lm = g_clsLocMgr ? il2cpp::GetManagerInstance(g_clsLocMgr) : nullptr;
        if (IsUnityObjectAlive(lm) && fnLocGetLang && fnLocSetLang) {
            // Sabotage.Localization.ELanguage: EN=0, ES=7
            const int32_t targetLang = (langPref == 1) ? 7 : 0;
            if (fnLocGetLang(lm, nullptr) != targetLang) {
                fnLocSetLang(lm, targetLang, nullptr);
                g_achLocPending.store(true, std::memory_order_relaxed);
                LOGI("Synced LocalizationManager language=%d", targetLang);
            }
        }
    }
}

void HookTitleScreenUpdate(void* self, const void* method) {
    if (self) g_titleScreen.store(self, std::memory_order_relaxed);
    origTitleScreenUpdate(self, method);
    HideTitleScreenButtons(self);
    const int pending = config::g.pendingQuickLoad.load(std::memory_order_acquire);
    if (pending < 0 || !g_saveDataReady.load(std::memory_order_acquire) || !g_titleSeqLoaded.load(std::memory_order_acquire)) return;
    const int frames = g_titleReadyFrames.fetch_add(1, std::memory_order_relaxed);
    const bool choicesShown = g_titleChoicesShown.load(std::memory_order_acquire);
    // Solo cargar cuando el título ya mostró sus opciones y terminó la transición.
    // Antes se disparaba por número de frames y podía empezar la carga con el
    // título a medias (faltaban personajes, escenas no salían...).
    if (!choicesShown) {
        if (frames < 900) return; // respaldo (~15 s) si nunca se muestran las opciones
    } else {
        const int shownFrames = g_titleChoicesFrames.fetch_add(1, std::memory_order_relaxed);
        if (shownFrames < 30) return; // margen para que asienten título y transiciones
    }
    const int req = config::g.pendingQuickLoad.exchange(-1, std::memory_order_acq_rel);
    if (req >= 0) {
        LOGI("TitleQuickLoad firing req=%d choices=%d frames=%d", req, choicesShown ? 1 : 0, frames);
        TriggerLoadSlot(req, self);
    }
}

void ProcessSaveLoadRequests() {
    const int saveReq = config::g.pendingSaveSlot.exchange(-2, std::memory_order_acq_rel);
    if (saveReq != -2) {
        void* sm = g_saveManager.load(std::memory_order_relaxed);
        if (!IsUnityObjectAlive(sm)) {
            jni_bridge::ShowGameToast("Cargando gestor de guardado… inténtalo de nuevo.");
        } else if (fnSaveMgrCanSave && !fnSaveMgrCanSave(sm, nullptr)) {
            jni_bridge::ShowGameToast("No se puede guardar ahora (combate o cinemática).");
        } else {
            bool ok = false;
            bool slotOutOfRange = false;
            if (saveReq < 0) {
                if (fnSaveMgrAutoSave) ok = fnSaveMgrAutoSave(sm, nullptr) != 0;
                if (!ok && fnSaveMgrSaveLoaded) ok = fnSaveMgrSaveLoaded(sm, nullptr) != 0;
            } else if (saveReq >= kSaveSlotCount) {
                slotOutOfRange = true;
                LOGW("QuickSave req=%d fuera de rango (max %d)", saveReq, kSaveSlotCount);
            } else if (fnSaveMgrSaveToSlot) {
                void* res = fnSaveMgrSaveToSlot(sm, saveReq, nullptr);
                ok = (res != nullptr);
            }
            if (ok) RefreshSlotsAndStatsCache();
            if (slotOutOfRange) {
                jni_bridge::ShowGameToast("Esa ranura no existe.");
            } else {
                jni_bridge::ShowGameToast(ok ? "Partida guardada correctamente." : "No se pudo guardar en este momento.");
            }
            LOGI("QuickSave req=%d ok=%d", saveReq, ok ? 1 : 0);
        }
    }

    if (config::g.pendingInGameLoadSlot.load(std::memory_order_acquire) >= 0) {
        const int d = g_inGameLoadDelay.fetch_add(1, std::memory_order_relaxed);
        if (d < 3) return;
        g_inGameLoadDelay.store(0, std::memory_order_relaxed);
        const int loadReq = config::g.pendingInGameLoadSlot.exchange(-1, std::memory_order_acq_rel);
        if (loadReq >= 0) {
            void* sm = g_saveManager.load(std::memory_order_relaxed);
            void* tsm = g_titleSeqMgr.load(std::memory_order_relaxed);
            if (loadReq == 0 && IsUnityObjectAlive(tsm) && fnTitleSeqOnContinue) {
                fnTitleSeqOnContinue(tsm, nullptr);
                jni_bridge::ShowGameToast("Cargando partida…");
                LOGI("InGameLoad req=0 via TitleSequenceManager.OnContinueSelected");
            } else if (!IsUnityObjectAlive(sm) || !fnTitleSeqContinueSaveFile) {
                jni_bridge::ShowGameToast("No se pudo acceder a las partidas guardadas.");
            } else {
                void* slot = nullptr;
                if (loadReq == 0) {
                    if (fnSaveMgrGetMostRecent) slot = fnSaveMgrGetMostRecent(sm, 1, nullptr);
                } else if (loadReq > kSaveSlotCount) {
                    LOGW("InGameLoad req=%d fuera de rango (max %d)", loadReq, kSaveSlotCount);
                } else if (fnSaveMgrGetSlot) {
                    slot = fnSaveMgrGetSlot(sm, loadReq - 1, nullptr);
                }
                if (slot != nullptr) {
                    if (fnSaveMgrLoadSlotSetLast) {
                        fnSaveMgrLoadSlotSetLast(sm, slot, nullptr);
                    }
                    fnTitleSeqContinueSaveFile(slot, nullptr);
                    jni_bridge::ShowGameToast("Cargando partida…");
                    LOGI("InGameLoad req=%d triggered (LoadSaveSlotAndSetLastIndex=%d)",
                         loadReq, fnSaveMgrLoadSlotSetLast ? 1 : 0);
                } else {
                    jni_bridge::ShowGameToast("Esta ranura está vacía.");
                }
            }
        }
    }
}

// v1.0.16: Real GPU Color Grading & Bloom (PostProcessManager / ColorAdjustments / Bloom) + InputManager deadzone
std::size_t g_offPpLevelVol = 0;
bool g_hasPpLevelVol = false;
void* (*fnVolGetProfile)(void* vol, const void* method) = nullptr;
std::size_t g_offProfileComponents = 0;
bool g_hasProfileComponents = false;
il2cpp::Class* g_clsColorAdj = nullptr;
std::size_t g_offColorAdjSat = 0;
bool g_hasColorAdjSat = false;
std::size_t g_offColorAdjCon = 0;
bool g_hasColorAdjCon = false;
il2cpp::Class* g_clsBloom = nullptr;
std::size_t g_offBloomIntensity = 0;
bool g_hasBloomIntensity = false;

void* g_lastPpProfile = nullptr;
uint32_t g_appliedTuningGen = 0;
uint32_t g_appliedDzGen = 0;
bool g_ppModified = false;
bool g_hasOrigSat = false;
float g_origSat = 0.0f;
uint8_t g_origSatOvr = 0;
bool g_hasOrigCon = false;
float g_origCon = 0.0f;
uint8_t g_origConOvr = 0;
bool g_hasOrigBloom = false;
float g_origBloom = 0.0f;
uint8_t g_origBloomOvr = 0;

il2cpp::Class* g_clsInputMgr = nullptr;
std::size_t g_offInputDeadZone = 0;
bool g_hasInputDeadZone = false;

// v1.0.16: Timed Hits Assist hooks
std::size_t g_offTimedWinMult = 0;
bool g_hasTimedWinMult = false;
void (*origTimedSetWinMult)(void* self, float mult, const void* method) = nullptr;
void (*origTimedBeginInput)(void* self, const void* method) = nullptr;
void (*origAbstractAttackFlash)(void* self, const void* method) = nullptr;
void (*origTimedAttackFlash)(void* self, const void* method) = nullptr;
void (*origTimedBlockFlash)(void* self, const void* method) = nullptr;
uint8_t (*origCanAutoTimeHit)(void* self, void* moveDef, const void* method) = nullptr;
uint8_t (*origCanAutoTimeBlock)(void* self, const void* method) = nullptr;
std::atomic<int64_t> g_lastTimedCueMs{0};

void ReadFloatVolumeParamOrig(void* paramObj, bool& hasOrig, float& origVal, uint8_t& origOvr) {
    if (hasOrig || !paramObj || !il2cpp::g.object_get_class) return;
    il2cpp::Class* pcls = il2cpp::g.object_get_class(paramObj);
    if (!pcls) return;
    std::size_t offOvr = 0;
    std::size_t offVal = 0;
    if (!il2cpp::FindFieldOffsetHierarchy(pcls, "m_OverrideState", offOvr) ||
        !il2cpp::FindFieldOffsetHierarchy(pcls, "m_Value", offVal)) {
        return;
    }
    origOvr = FieldAt<uint8_t>(paramObj, offOvr);
    origVal = FieldAt<float>(paramObj, offVal);
    hasOrig = true;
}

void ModifyFloatVolumeParam(void* paramObj, bool restoreOrig, float targetVal, uint8_t targetOvr,
                            bool& hasOrig, float& origVal, uint8_t& origOvr) {
    if (!paramObj || !il2cpp::g.object_get_class) return;
    il2cpp::Class* pcls = il2cpp::g.object_get_class(paramObj);
    if (!pcls) return;
    std::size_t offOvr = 0;
    std::size_t offVal = 0;
    if (!il2cpp::FindFieldOffsetHierarchy(pcls, "m_OverrideState", offOvr) ||
        !il2cpp::FindFieldOffsetHierarchy(pcls, "m_Value", offVal)) {
        return;
    }
    if (!hasOrig) {
        origOvr = FieldAt<uint8_t>(paramObj, offOvr);
        origVal = FieldAt<float>(paramObj, offVal);
        hasOrig = true;
    }
    if (restoreOrig) {
        FieldAt<uint8_t>(paramObj, offOvr) = origOvr;
        FieldAt<float>(paramObj, offVal) = origVal;
    } else {
        FieldAt<uint8_t>(paramObj, offOvr) = targetOvr;
        FieldAt<float>(paramObj, offVal) = targetVal;
    }
}

void ApplyPostProcessAndInputIfNeeded() {
    const uint32_t tgen = config::g.tuningGen.load(std::memory_order_acquire);

    // 1. InputManager.joystickDeadZone
    if (tgen != g_appliedDzGen && g_clsInputMgr && g_hasInputDeadZone) {
        void* im = il2cpp::GetManagerInstance(g_clsInputMgr);
        if (IsUnityObjectAlive(im)) {
            const float dz = std::clamp(config::g.stickDeadzonePct.load(std::memory_order_relaxed), 5, 30) / 100.0f;
            FieldAt<float>(im, g_offInputDeadZone) = dz;
            g_appliedDzGen = tgen;
            LOGI("Applied InputManager.joystickDeadZone=%.2f", dz);
        }
    }

    // 2. PostProcessManager.levelVolume -> VolumeProfile.components (ColorAdjustments & Bloom)
    if (!g_clsPostProcMgr || !g_hasPpLevelVol || !fnVolGetProfile || !g_hasProfileComponents) return;
    void* ppm = il2cpp::GetManagerInstance(g_clsPostProcMgr);
    if (!IsUnityObjectAlive(ppm)) return;
    void* vol = FieldAt<void*>(ppm, g_offPpLevelVol);
    if (!IsUnityObjectAlive(vol)) return;
    void* profile = fnVolGetProfile(vol, nullptr);
    if (!IsUnityObjectAlive(profile)) return;

    const bool profileChanged = (profile != g_lastPpProfile);
    if (profileChanged) {
        g_lastPpProfile = profile;
        g_hasOrigSat = false;
        g_hasOrigCon = false;
        g_hasOrigBloom = false;
        g_ppModified = false;
    }

    const int sat = config::g.ppSaturation.load(std::memory_order_relaxed);
    const int con = config::g.ppContrast.load(std::memory_order_relaxed);
    const int bloomPct = config::g.ppBloomPct.load(std::memory_order_relaxed);
    const bool isDefault = (sat == 0 && con == 0 && bloomPct == 100);

    if (!profileChanged && tgen == g_appliedTuningGen) return;
    if (isDefault && !g_ppModified) {
        g_appliedTuningGen = tgen;
        return;
    }

    void* listObj = FieldAt<void*>(profile, g_offProfileComponents);
    if (!listObj || !il2cpp::g.object_get_class) return;
    il2cpp::Class* listCls = il2cpp::g.object_get_class(listObj);
    if (!listCls) return;
    std::size_t offItems = 0, offSize = 0;
    if (!il2cpp::FindFieldOffset(listCls, "_items", offItems) ||
        !il2cpp::FindFieldOffset(listCls, "_size", offSize)) {
        return;
    }
    void* items = FieldAt<void*>(listObj, offItems);
    const int32_t size = FieldAt<int32_t>(listObj, offSize);
    if (!items || size <= 0) return;

    uint32_t arrLen = il2cpp::g.array_length
            ? il2cpp::g.array_length(items)
            : *reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(items) + 0x18);
    const int32_t count = std::min<int32_t>(size, static_cast<int32_t>(std::min<uint32_t>(arrLen, 64u)));
    auto** comps = reinterpret_cast<void**>(static_cast<uint8_t*>(items) + 0x20);

    for (int32_t i = 0; i < count; ++i) {
        void* comp = comps[i];
        if (!IsUnityObjectAlive(comp)) continue;
        if (g_clsColorAdj && il2cpp::IsInstanceOf(comp, g_clsColorAdj)) {
            if (g_hasColorAdjSat) {
                void* p = FieldAt<void*>(comp, g_offColorAdjSat);
                ReadFloatVolumeParamOrig(p, g_hasOrigSat, g_origSat, g_origSatOvr);
                const float base = g_hasOrigSat ? g_origSat : 0.0f;
                const float target = std::clamp(base + static_cast<float>(sat), -100.0f, 100.0f);
                ModifyFloatVolumeParam(p, sat == 0, target, 1, g_hasOrigSat, g_origSat, g_origSatOvr);
            }
            if (g_hasColorAdjCon) {
                void* p = FieldAt<void*>(comp, g_offColorAdjCon);
                ReadFloatVolumeParamOrig(p, g_hasOrigCon, g_origCon, g_origConOvr);
                const float base = g_hasOrigCon ? g_origCon : 0.0f;
                const float target = std::clamp(base + static_cast<float>(con), -100.0f, 100.0f);
                ModifyFloatVolumeParam(p, con == 0, target, 1, g_hasOrigCon, g_origCon, g_origConOvr);
            }
        } else if (g_clsBloom && il2cpp::IsInstanceOf(comp, g_clsBloom)) {
            if (g_hasBloomIntensity) {
                void* p = FieldAt<void*>(comp, g_offBloomIntensity);
                ReadFloatVolumeParamOrig(p, g_hasOrigBloom, g_origBloom, g_origBloomOvr);
                float base = g_hasOrigBloom ? g_origBloom : 0.45f;
                if (base <= 0.001f) base = 0.45f;
                const float target = (bloomPct == 0)
                        ? 0.0f
                        : std::clamp(std::max(0.15f, base) * (bloomPct / 100.0f), 0.0f, 4.0f);
                ModifyFloatVolumeParam(p, bloomPct == 100, target, 1, g_hasOrigBloom, g_origBloom, g_origBloomOvr);
            }
        }
    }

    g_ppModified = !isDefault;
    g_appliedTuningGen = tgen;
    LOGI("Applied PostProcess tuning: sat=%d con=%d bloom=%d%%", sat, con, bloomPct);
}

void FireTimedHitCue(bool isBlock) {
    const int assist = config::g.timedHitAssist.load(std::memory_order_relaxed);
    if (assist != 1 && assist != 2) return;
    const int64_t now = MonotonicNowMs();
    const int64_t prev = g_lastTimedCueMs.load(std::memory_order_relaxed);
    if (now - prev < 90) return;
    g_lastTimedCueMs.store(now, std::memory_order_relaxed);
    if (isBlock) {
        jni_bridge::TriggerVibration(0.88f, 0.075f, 0);
    } else {
        jni_bridge::TriggerVibration(0.62f, 0.055f, 1);
    }
}

void HookTimedSetWinMult(void* self, float mult, const void* method) {
    if (config::g.timedHitAssist.load(std::memory_order_relaxed) == 2 && mult > 0.05f) {
        mult = std::min(2.5f, mult * 1.5f);
    }
    origTimedSetWinMult(self, mult, method);
}

void HookTimedBeginInput(void* self, const void* method) {
    origTimedBeginInput(self, method);
    if (self && g_hasTimedWinMult && config::g.timedHitAssist.load(std::memory_order_relaxed) == 2) {
        float& m = FieldAt<float>(self, g_offTimedWinMult);
        if (m > 0.05f && m < 1.45f) {
            m = std::min(2.5f, m * 1.5f);
        }
    }
}

void HookAbstractAttackFlash(void* self, const void* method) {
    origAbstractAttackFlash(self, method);
    FireTimedHitCue(false);
}

void HookTimedAttackFlash(void* self, const void* method) {
    origTimedAttackFlash(self, method);
    FireTimedHitCue(false);
}

void HookTimedBlockFlash(void* self, const void* method) {
    origTimedBlockFlash(self, method);
    FireTimedHitCue(true);
}

uint8_t HookCanAutoTimeHit(void* self, void* moveDef, const void* method) {
    if (config::g.timedHitAssist.load(std::memory_order_relaxed) == 3) return 1;
    return origCanAutoTimeHit(self, moveDef, method);
}

uint8_t HookCanAutoTimeBlock(void* self, const void* method) {
    if (config::g.timedHitAssist.load(std::memory_order_relaxed) == 3) return 1;
    return origCanAutoTimeBlock(self, method);
}

void HookMobileLateUpdate(void* self, const void* method) {
    if (!g_mainHooksInstalled.exchange(true)) {
        InstallRemainingHooksOnMainThread();
    }
    if (!g_splashSwept.exchange(true, std::memory_order_relaxed)) {
        HideInitialSplash(nullptr);
    }
    config::g.gameFrames.fetch_add(1, std::memory_order_relaxed);
    ApplyFpsIfNeeded();
    ApplyUrpSettingsIfNeeded();
    ApplyTurboIfNeeded();
    ApplyGameOptionsIfNeeded();
    ApplyPostProcessAndInputIfNeeded();
    ProcessCheatActions();
    ProcessSaveLoadRequests();
    if (g_achLocPending.load(std::memory_order_relaxed)) {
        if (g_achRetryFrames.fetch_add(1, std::memory_order_relaxed) >= 30) {
            g_achRetryFrames.store(0, std::memory_order_relaxed);
            RefreshSlotsAndStatsCache();
        }
    }
    if (g_statsFrameCounter.fetch_add(1, std::memory_order_relaxed) >= 150) {
        g_statsFrameCounter.store(0, std::memory_order_relaxed);
        RefreshSlotsAndStatsCache();
    }
    if (self) {
        if (g_hasMobileMinAR) FieldAt<Vec2>(self, g_offMobileMinAR) = {1.0f, 2.0f};
        if (g_hasMobileMaxAR) FieldAt<Vec2>(self, g_offMobileMaxAR) = {4.0f, 1.0f};
        if (g_hasMobilePrevRes) {
            const uint32_t gen = config::g.generation.load(std::memory_order_acquire);
            if (gen != g_appliedGenMobile) {
                g_appliedGenMobile = gen;
                FieldAt<Vec2Int>(self, g_offMobilePrevRes) = {0, 0};
                LOGI("Triggered MobileResolutionManager refresh (gen=%u)", gen);
            }
        }
    }
    origMobileLateUpdate(self, method);
}

void HookResCtrlProcess(void* self, const void* method) {
    if (self) {
        if (g_hasResCtrlMinAR) FieldAt<Vec2>(self, g_offResCtrlMinAR) = {1.0f, 2.0f};
        if (g_hasResCtrlMaxAR) FieldAt<Vec2>(self, g_offResCtrlMaxAR) = {4.0f, 1.0f};
        if (g_hasResCtrlDirty) {
            const uint32_t gen = config::g.generation.load(std::memory_order_acquire);
            if (gen != g_appliedGenRes) {
                g_appliedGenRes = gen;
                FieldAt<uint8_t>(self, g_offResCtrlDirty) = 1;
            }
        }
    }
    origResCtrlProcess(self, method);
}

void FitPixelPerfectCamera(void* ppc) {
    if (!ppc || !g_hasPpcFields) return;
    void* gamePpc = g_gamePpc.load(std::memory_order_relaxed);
    if (IsUnityObjectAlive(gamePpc) && ppc != gamePpc) return;
    const Vec2Int sc = CurrentScreen();
    if (!sc.IsValid()) return;
    const Vec2Int fitted = ComputeUiSize(sc);
    int32_t& refX = FieldAt<int32_t>(ppc, g_offPpcRefX);
    int32_t& refY = FieldAt<int32_t>(ppc, g_offPpcRefY);
    if (refX != fitted.x || refY != fitted.y) {
        refX = fitted.x;
        refY = fitted.y;
    }
    if (g_hasPpcStretch) {
        FieldAt<uint8_t>(ppc, g_offPpcStretch) = config::g.pixelStretch.load(std::memory_order_relaxed) ? 1 : 0;
    }
}

int32_t HookUrpGetUpscaleMethod(void* self, const void* method) {
    (void)self; (void)method;
    return PfWantedUpscaleMethod();
}

int32_t HookPpcGetFinalBlitFilter(void* self, const void* method) {
    (void)self; (void)method;
    return PfFinalFilterMode();
}

void HookRtbsInit(void* self, void* cmd, const void* method) {
    if (self && g_hasRtbsFilterMode) {
        FieldAt<int32_t>(self, g_offRtbsFilterMode) = PfFinalFilterMode();
    }
    origRtbsInit(self, cmd, method);
}

void HookRtbsSetCameraSettings(void* self, void* cmd, void* desc, int32_t filterMode, const void* method) {
    (void)filterMode;
    const int32_t want = PfFinalFilterMode();
    g_lastAppliedRtbsFilter.store(want, std::memory_order_relaxed);
    origRtbsSetCameraSettings(self, cmd, desc, want, method);
}

void HookEclipseSetup(void* self, void* context, void* renderingData, const void* method) {
    ForceCameraDataUpscale(renderingData);
    origEclipseSetup(self, context, renderingData, method);
    if (self && g_hasEclipseColorBufSys && g_hasRtbsFilterMode) {
        void* cbs = FieldAt<void*>(self, g_offEclipseColorBufSys);
        if (cbs) {
            FieldAt<int32_t>(cbs, g_offRtbsFilterMode) = PfFinalFilterMode();
        }
    }
}

void HookEclipseFinish(void* self, void* cmd, const void* method) {
    origEclipseFinish(self, cmd, method);
    if (self && cmd && g_hasEclipseColorBufSys && g_hasRtbsFilterMode && fnRtbsClear) {
        void* cbs = FieldAt<void*>(self, g_offEclipseColorBufSys);
        const int32_t want = PfFinalFilterMode();
        if (cbs && g_lastAppliedRtbsFilter.exchange(want, std::memory_order_relaxed) != want) {
            FieldAt<int32_t>(cbs, g_offRtbsFilterMode) = want;
            fnRtbsClear(cbs, cmd, nullptr);
        }
    }
}

void HookEclipseFinalBlitExecute(void* self, void* context, void* renderingData, const void* method) {
    ForceCameraDataUpscale(renderingData);
    const int cur = config::g.upscalerMode.load(std::memory_order_relaxed);
    if (g_lastLoggedUpscale.exchange(cur, std::memory_order_relaxed) != cur) {
        LOGI("EclipseFinalBlitPass active: upscalerMode=%d upscaleMethod=%d filterMode=%d",
             cur, PfWantedUpscaleMethod(), PfFinalFilterMode());
    }
    origEclipseFinalBlitExecute(self, context, renderingData, method);
}

void HookEclipseFinalBlitExecNew(void* self, void* context, void* renderingData, const void* method) {
    ForceCameraDataUpscale(renderingData);
    origEclipseFinalBlitExecNew(self, context, renderingData, method);
}

void HookEclipseFinalBlitExecutePass(void* renderingData, void* cameraTarget, void* source, int32_t shaderPass, const void* method) {
    ForceCameraDataUpscale(renderingData);
    const int32_t want = PfWantedUpscaleMethod();
    if (g_lastLoggedExecPass.exchange(want, std::memory_order_relaxed) != want) {
        LOGI("EclipseFinalBlitPass.ExecutePass: origPass=%d -> forcedPass=%d (upscalerMode=%d filterMode=%d)",
             shaderPass, want, config::g.upscalerMode.load(std::memory_order_relaxed), PfFinalFilterMode());
    }
    origEclipseFinalBlitExecutePass(renderingData, cameraTarget, source, want, method);
}

Vec2Int HookPpcOffscreenRTSize(void* self, const void* method) {
    FitPixelPerfectCamera(self);
    return origPpcOffscreenRTSize(self, method);
}

void HookPpcUpdateCamera(void* self, const void* method) {
    FitPixelPerfectCamera(self);
    origPpcUpdateCamera(self, method);
}

void HookSosDoThing(void* self, const void* method) {
    if (self) {
        if (g_hasSosRefSize) {
            const Vec2Int sc = CurrentScreen();
            if (sc.IsValid()) {
                FieldAt<Vec2Int>(self, g_offSosRefSize) = ComputeUiSize(sc);
            }
        }
        if (g_hasSosStretch) {
            FieldAt<uint8_t>(self, g_offSosStretch) = config::g.pixelStretch.load(std::memory_order_relaxed) ? 1 : 0;
        }
    }
    origSosDoThing(self, method);
}

void HookCamResDoThing(void* self, const void* method) {
    if (self) {
        if (g_hasCamResRefSize) {
            const Vec2Int sc = CurrentScreen();
            if (sc.IsValid()) {
                FieldAt<Vec2Int>(self, g_offCamResRefSize) = ComputeUiSize(sc);
            }
        }
        if (g_hasCamResStretch) {
            FieldAt<uint8_t>(self, g_offCamResStretch) = config::g.pixelStretch.load(std::memory_order_relaxed) ? 1 : 0;
        }
    }
    origCamResDoThing(self, method);
}

void HookUiApplyLetterbox(void* self, Vec2Int res, const void* method) {
    const int mode = config::g.aspectMode.load(std::memory_order_relaxed);
    const Vec2Int sc = CurrentScreen();
    if (mode == 0 || (sc.IsValid() && std::fabs((static_cast<float>(sc.x) / sc.y) - TargetAspect(sc)) < 0.02f)) {
        if (sc.IsValid()) {
            const Vec2Int uiRes = ComputeUiSize(sc);
            origUiApplyLetterbox(self, uiRes, method);
            return;
        }
    }
    origUiApplyLetterbox(self, res, method);
}

void HookViewPlayIn(void* self, const void* method) {
    origViewPlayIn(self, method);
    if (!IsUnityObjectAlive(self) || !g_clsCutsceneBars || !fnComponentGetTransform || !fnTransformSetLocalScaleInjected) return;
    if (!il2cpp::IsInstanceOf(self, g_clsCutsceneBars)) return;

    void* tf = fnComponentGetTransform(self);
    if (!IsUnityObjectAlive(tf)) return;
    if (config::g.hideCutsceneBars.load(std::memory_order_relaxed)) {
        const Vec3 zero{0.0f, 0.0f, 1.0f};
        fnTransformSetLocalScaleInjected(tf, &zero);
    } else {
        const Vec3 one{1.0f, 1.0f, 1.0f};
        fnTransformSetLocalScaleInjected(tf, &one);
        if (fnRectTransformGetRectInjected && fnRectTransformGetSizeDeltaInjected && fnRectTransformSetSizeDeltaInjected) {
            const Vec2Int sc = CurrentScreen();
            if (sc.IsValid()) {
                Rect r{};
                Vec2 sd{};
                fnRectTransformGetRectInjected(tf, &r);
                fnRectTransformGetSizeDeltaInjected(tf, &sd);
                const float lx = r.width - sd.x;
                const float ly = r.height - sd.y;
                if (lx > 0.0f && ly > 0.0f) {
                    const float aspect = TargetAspect(sc);
                    const float la = lx / ly;
                    Vec2 vis = (aspect >= la) ? Vec2{ly * aspect, ly} : Vec2{lx, lx / aspect};
                    Vec2 stretched{vis.x - lx, vis.y - ly};
                    fnRectTransformSetSizeDeltaInjected(tf, &stretched);
                }
            }
        }
    }
}

void HookSafeAreaApply(void* self, Rect safeArea, const void* method) {
    if (config::g.ignoreSafeArea.load(std::memory_order_relaxed)) {
        const Vec2Int sc = CurrentScreen();
        if (sc.IsValid()) {
            safeArea = {0.0f, 0.0f, static_cast<float>(sc.x), static_cast<float>(sc.y)};
        }
    }
    origSafeAreaApply(self, safeArea, method);
}

void HideTouchControlsStrict(void* self) {
    if (!self) return;
    if (g_hasTouchLockedHidden) FieldAt<uint8_t>(self, g_offTouchLockedHidden) = 1;
    if (fnTouchHideUI) fnTouchHideUI(self, nullptr);
    if (g_hasTouchMenuBackBtn) HideUnityObject(FieldAt<void*>(self, g_offTouchMenuBackBtn));
    if (g_hasTouchActionBackBtn) HideUnityObject(FieldAt<void*>(self, g_offTouchActionBackBtn));
    if (g_hasTouchMainContainer) HideUnityObject(FieldAt<void*>(self, g_offTouchMainContainer));
}

void ApplyTouchMode(void* self, bool forceApply) {
    if (!self) return;
    const int mode = config::g.touchMode.load(std::memory_order_relaxed);
    if (mode == 2) {
        if (forceApply) {
            HideTouchControlsStrict(self);
        } else {
            if (g_hasTouchLockedHidden) FieldAt<uint8_t>(self, g_offTouchLockedHidden) = 1;
            if (g_hasTouchMenuBackBtn) HideUnityObject(FieldAt<void*>(self, g_offTouchMenuBackBtn));
            if (g_hasTouchActionBackBtn) HideUnityObject(FieldAt<void*>(self, g_offTouchActionBackBtn));
        }
    } else if (mode == 1) {
        if (g_hasTouchLockedHidden) FieldAt<uint8_t>(self, g_offTouchLockedHidden) = 0;
        if (fnTouchShowUI && forceApply) {
            origTouchShowUI ? origTouchShowUI(self, nullptr) : fnTouchShowUI(self, nullptr);
        }
    } else {
        if (g_hasTouchLockedHidden && forceApply) FieldAt<uint8_t>(self, g_offTouchLockedHidden) = 0;
    }
}

void HookTouchShowUI(void* self, const void* method) {
    if (config::g.touchMode.load(std::memory_order_relaxed) == 2) {
        HideTouchControlsStrict(self);
        return;
    }
    origTouchShowUI(self, method);
}

void HookTouchUpdate(void* self, const void* method) {
    ApplyFpsIfNeeded();
    if (self) {
        const uint32_t gen = config::g.generation.load(std::memory_order_acquire);
        if (gen != g_appliedGenTouch) {
            g_appliedGenTouch = gen;
            ApplyTouchMode(self, true);
        } else if (config::g.touchMode.load(std::memory_order_relaxed) == 2) {
            if (g_hasTouchLockedHidden) FieldAt<uint8_t>(self, g_offTouchLockedHidden) = 1;
            if (g_hasTouchMenuBackBtn) HideUnityObject(FieldAt<void*>(self, g_offTouchMenuBackBtn));
            if (g_hasTouchActionBackBtn) HideUnityObject(FieldAt<void*>(self, g_offTouchActionBackBtn));
        }
    }
    origTouchUpdate(self, method);
}

void HookTouchOnCtrlChanged(void* self, void* player, void* controller, const void* method) {
    const int mode = config::g.touchMode.load(std::memory_order_relaxed);
    if (mode == 2 || mode == 1) {
        ApplyTouchMode(self, true);
        return;
    }
    origTouchOnCtrlChanged(self, player, controller, method);
}

void HookTouchApplyUIConfig(void* self, void* cfg, uint8_t force, const void* method) {
    origTouchApplyUIConfig(self, cfg, force, method);
    if (config::g.touchMode.load(std::memory_order_relaxed) == 2) {
        HideTouchControlsStrict(self);
    }
}

void HookTouchSetupUI(void* self, void* params, const void* method) {
    origTouchSetupUI(self, params, method);
    if (config::g.touchMode.load(std::memory_order_relaxed) == 2) {
        HideTouchControlsStrict(self);
    }
}

// v1.0.15: Suppress PauseManager when Quick Menu pauses/resumes UnityPlayer
void HookPauseOnAppPause(void* self, uint8_t pauseStatus, const void* method) {
    if (IsQuickMenuSuppressingPause()) {
        LOGI("Suppressed PauseManager.OnApplicationPause(%d) for Quick Menu", pauseStatus ? 1 : 0);
        return;
    }
    origPauseOnAppPause(self, pauseStatus, method);
}

void HookPauseOnAppFocus(void* self, uint8_t focusStatus, const void* method) {
    if (IsQuickMenuSuppressingPause()) {
        LOGI("Suppressed PauseManager.OnApplicationFocus(%d) for Quick Menu", focusStatus ? 1 : 0);
        return;
    }
    origPauseOnAppFocus(self, focusStatus, method);
}

// v1.0.15: Preserve aspect ratio on splash/logo images (v3.0.60170 & v1.1.59964)
void FitLogoImageAspect(void* self) {
    if (!self || !g_hasLogoImage || !fnImageSetPreserveAspect) return;
    void* img = FieldAt<void*>(self, g_offLogoImage);
    if (IsUnityObjectAlive(img)) {
        fnImageSetPreserveAspect(img, 1, nullptr);
    }
}

void NotifyGameReadyOnce() {
    if (!g_gameReadyNotified.exchange(true, std::memory_order_relaxed)) {
        jni_bridge::NotifyGameReady();
    }
}

void HideInitialSplash(void* runtimeInit) {
    if (runtimeInit && g_hasRuntimeSplashImage) {
        HideUnityObject(FieldAt<void*>(runtimeInit, g_offRuntimeSplashImage));
    }
    if (fnGameObjectFind && il2cpp::g.string_new) {
        il2cpp::String* name = il2cpp::g.string_new("SplashScreen/Image");
        if (name) {
            void* imgGo = fnGameObjectFind(name, nullptr);
            if (IsUnityObjectAlive(imgGo)) {
                HideUnityObject(imgGo);
            }
        }
    }
}

void HookRuntimeAwake(void* self, const void* method) {
    HideInitialSplash(self);
    origRuntimeAwake(self, method);
    HideInitialSplash(self);
}

void HookRuntimeOnInitDone(void* self, const void* method) {
    HideInitialSplash(self);
    origRuntimeOnInitDone(self, method);
    HideInitialSplash(self);
}

void HookRuntimeStartSeq(void* self, const void* method) {
    HideInitialSplash(self);
    origRuntimeStartSeq(self, method);
    HideInitialSplash(self);
}

void HookRuntimeLoadLogo(void* self, const void* method) {
    HideInitialSplash(self);
    origRuntimeLoadLogo(self, method);
    HideInitialSplash(self);
}

void HookLogoInit(void* self, void* params, const void* method) {
    HideInitialSplash(nullptr);
    origLogoInit(self, params, method);
    FitLogoImageAspect(self);
    NotifyGameReadyOnce();
}

void HookLogoShowNext(void* self, const void* method) {
    origLogoShowNext(self, method);
    FitLogoImageAspect(self);
    NotifyGameReadyOnce();
}

// v1.0.15: Fit opening/cinematic 16:9 videos inside 4:3 / 1:1 screens without stretching
void FitVideoAspect(void* self) {
    if (!self) return;
    if (g_hasVideoPlayer && fnVideoSetAspectRatio) {
        void* vp = FieldAt<void*>(self, g_offVideoPlayer);
        if (IsUnityObjectAlive(vp)) {
            fnVideoSetAspectRatio(vp, 3, nullptr); // VideoAspectRatio.FitInside
        }
    }
    if (g_hasVideoRawImage && fnComponentGetTransform && fnTransformSetLocalScaleInjected) {
        void* rawImg = FieldAt<void*>(self, g_offVideoRawImage);
        if (IsUnityObjectAlive(rawImg)) {
            void* tf = fnComponentGetTransform(rawImg);
            if (IsUnityObjectAlive(tf)) {
                const float aspect = TargetAspect(CurrentScreen());
                Vec3 scale{1.0f, 1.0f, 1.0f};
                if (aspect < kGameAspect - 0.01f) {
                    scale = {1.0f, aspect / kGameAspect, 1.0f};
                } else if (aspect > kGameAspect + 0.01f) {
                    scale = {kGameAspect / aspect, 1.0f, 1.0f};
                }
                fnTransformSetLocalScaleInjected(tf, &scale);
            }
        }
    }
}

void HookVideoPlayVideo(void* self, void* videoData, void* callback, float volMult, const void* method) {
    origVideoPlayVideo(self, videoData, callback, volMult, method);
    FitVideoAspect(self);
}

void HookVideoOnPrepared(void* self, void* vp, const void* method) {
    origVideoOnPrepared(self, vp, method);
    FitVideoAspect(self);
}

void HookTitleScreenOnEnable(void* self, const void* method) {
    origTitleScreenOnEnable(self, method);
    g_appliedGenMobile = 0xFFFFFFFFu;
    g_appliedGenRes = 0xFFFFFFFFu;
    NotifyGameReadyOnce();
}

static std::string ToLowerAscii(const std::string& in) {
    std::string low = in;
    for (char& ch : low) {
        if (ch >= 'A' && ch <= 'Z') ch = static_cast<char>(ch - 'A' + 'a');
    }
    return low;
}

static std::string CollapseSpaces(const std::string& in) {
    std::string out;
    out.reserve(in.size());
    bool prevSpace = true;
    for (char ch : in) {
        const bool isSp = (ch == ' ' || ch == '\t');
        if (isSp) {
            if (!prevSpace) out.push_back(' ');
            prevSpace = true;
        } else {
            out.push_back(ch);
            prevSpace = false;
        }
    }
    while (!out.empty() && out.back() == ' ') out.pop_back();
    return out;
}

// Elimina etiquetas rotas <sprite="mobileButtons" ...> / UI_Back / MissingButtons
// sin insertar '↩' (que no existe en la fuente pixel de Sea of Stars).
il2cpp::String* SanitizeSpriteTags(il2cpp::String* value) {
    if (!value || !il2cpp::g.string_new) return value;
    std::string txt = il2cpp::StringToUtf8(value);
    if (txt.find('<') == std::string::npos) return value;
    std::string low = ToLowerAscii(txt);
    if (low.find("<sprite") == std::string::npos) return value;

    bool changed = false;
    size_t pos = 0;
    while (pos < low.size()) {
        const size_t open = low.find("<sprite", pos);
        if (open == std::string::npos) break;
        const size_t close = low.find('>', open);
        if (close == std::string::npos) break;
        const std::string tagLow = low.substr(open, close - open + 1);
        const bool isMobile = tagLow.find("mobilebuttons") != std::string::npos;
        const bool isBack = tagLow.find("ui_back") != std::string::npos;
        const bool isMissing = tagLow.find("missingbuttons") != std::string::npos;
        if (isMobile || isBack || isMissing) {
            const char* repl = (isMissing && isBack) ? "(B)" : "";
            txt.replace(open, close - open + 1, repl);
            low.replace(open, close - open + 1, repl);
            changed = true;
            pos = open + std::strlen(repl);
        } else {
            pos = close + 1;
        }
    }
    if (!changed) return value;
    const std::string cleaned = CollapseSpaces(txt);
    il2cpp::String* result = il2cpp::g.string_new(cleaned.c_str());
    return result ? result : value;
}

// v1.0.40: CoachmarkAction.text es Sabotage.Localization.TextLocalizer (no TMP_Text)
void SanitizeCoachmarkAction(void* self) {
    if (!self || !g_hasCoachmarkText || !fnTmpGetText) return;
    void* loc = FieldAt<void*>(self, g_offCoachmarkText);
    if (!IsUnityObjectAlive(loc)) return;
    void* tmp = g_hasTextLocTmp ? FieldAt<void*>(loc, g_offTextLocTmp) : nullptr;
    if (!IsUnityObjectAlive(tmp)) tmp = loc;
    if (!IsUnityObjectAlive(tmp)) return;

    il2cpp::String* sObj = fnTmpGetText(tmp, nullptr);
    if (!sObj) return;
    const std::string txt = il2cpp::StringToUtf8(sObj);
    if (txt.empty()) return;

    const std::string low = ToLowerAscii(txt);
    if (low.find("<sprite") == std::string::npos) return;
    if (low.find("mobilebuttons") == std::string::npos
        && low.find("ui_back") == std::string::npos
        && low.find("missingbuttons") == std::string::npos) {
        return;
    }

    if (config::g.touchMode.load(std::memory_order_relaxed) == 2) {
        HideUnityObject(self);
        return;
    }
    if (fnTmpSetText) {
        il2cpp::String* cleaned = SanitizeSpriteTags(sObj);
        if (cleaned && cleaned != sObj) {
            fnTmpSetText(tmp, cleaned, nullptr);
        }
    }
}

void (*origTmpTextAssign)(void* self, il2cpp::String* value, const void* method) = nullptr;
void (*origUiTextAssign)(void* self, il2cpp::String* value, const void* method) = nullptr;

il2cpp::String* HookInputGetBtnTag(void* self, void* controller, il2cpp::String* actionName, void* specifiedPlayer, const void* method) {
    il2cpp::String* res = origInputGetBtnTag(self, controller, actionName, specifiedPlayer, method);
    if (!res || !il2cpp::g.string_new) return res;
    const std::string low = ToLowerAscii(il2cpp::StringToUtf8(res));
    if (low.find("mobilebuttons") != std::string::npos
        || (low.find("<sprite") != std::string::npos && low.find("ui_back") != std::string::npos)) {
        return il2cpp::g.string_new("");
    }
    if (low.find("missingbuttons") != std::string::npos) {
        const std::string actLow = actionName ? ToLowerAscii(il2cpp::StringToUtf8(actionName)) : "";
        if (actLow.find("ui_back") != std::string::npos) return il2cpp::g.string_new("(B)");
        if (actLow.find("ui_confirm") != std::string::npos) return il2cpp::g.string_new("(A)");
        return il2cpp::g.string_new("");
    }
    return res;
}

void HookTextLocSetInternal(void* self, il2cpp::String* text, const void* method) {
    origTextLocSetInternal(self, SanitizeSpriteTags(text), method);
}

void HookTmpSetTextInternal(void* self, il2cpp::String* sourceText, const void* method) {
    origTmpSetTextInternal(self, SanitizeSpriteTags(sourceText), method);
}

void HookTmpTextAssign(void* self, il2cpp::String* value, const void* method) {
    origTmpTextAssign(self, SanitizeSpriteTags(value), method);
}

void HookUiTextAssign(void* self, il2cpp::String* value, const void* method) {
    origUiTextAssign(self, SanitizeSpriteTags(value), method);
}

void HookCoachmarkInit(void* self, void* locId, void* player, void* textProcessor, const void* method) {
    origCoachmarkInit(self, locId, player, textProcessor, method);
    SanitizeCoachmarkAction(self);
}

void HookCoachmarkOnCtrl(void* self, void* controller, const void* method) {
    origCoachmarkOnCtrl(self, controller, method);
    SanitizeCoachmarkAction(self);
}

void HookCoachmarkOnEnable(void* self, const void* method) {
    origCoachmarkOnEnable(self, method);
    SanitizeCoachmarkAction(self);
}

// In-game rumble / haptic bridge (InputManager & HapticManager -> JuegoActivity via JNI)
thread_local bool g_inRumbleHook = false;
void (*origRumbleAll)(void* self, float strength, float duration, const void* method) = nullptr;
void (*origRumbleCtrl)(void* self, void* player, float strength, float duration, const void* method) = nullptr;
void (*origStopRumbleAll)(void* self, const void* method) = nullptr;
void (*origStopRumbleCtrl)(void* self, void* player, const void* method) = nullptr;
void (*origHapticVibrate)(float duration, const void* method) = nullptr;

void HookRumbleAll(void* self, float strength, float duration, const void* method) {
    const bool outer = !g_inRumbleHook;
    if (outer) {
        g_inRumbleHook = true;
        jni_bridge::TriggerVibration(strength, duration, 0);
    }
    origRumbleAll(self, strength, duration, method);
    if (outer) g_inRumbleHook = false;
}

void HookRumbleCtrl(void* self, void* player, float strength, float duration, const void* method) {
    const bool outer = !g_inRumbleHook;
    if (outer) {
        g_inRumbleHook = true;
        jni_bridge::TriggerVibration(strength, duration, 0);
    }
    origRumbleCtrl(self, player, strength, duration, method);
    if (outer) g_inRumbleHook = false;
}

void HookStopRumbleAll(void* self, const void* method) {
    jni_bridge::StopVibration();
    origStopRumbleAll(self, method);
}

void HookStopRumbleCtrl(void* self, void* player, const void* method) {
    jni_bridge::StopVibration();
    origStopRumbleCtrl(self, player, method);
}

void HookHapticVibrate(float duration, const void* method) {
    const bool outer = !g_inRumbleHook;
    if (outer) {
        g_inRumbleHook = true;
        jni_bridge::TriggerVibration(0.85f, duration, 0);
    }
    origHapticVibrate(duration, method);
    if (outer) g_inRumbleHook = false;
}

void ResolveUnityIcalls() {
    auto icall = [](const char* n) -> void* { return il2cpp::g.resolve_icall(n); };
    fnScreenGetWidth = reinterpret_cast<decltype(fnScreenGetWidth)>(icall("UnityEngine.Screen::get_width"));
    fnScreenGetHeight = reinterpret_cast<decltype(fnScreenGetHeight)>(icall("UnityEngine.Screen::get_height"));
    fnScreenGetSafeAreaInjected = reinterpret_cast<decltype(fnScreenGetSafeAreaInjected)>(icall("UnityEngine.Screen::get_safeArea_Injected"));
    fnCameraIsOrtho = reinterpret_cast<decltype(fnCameraIsOrtho)>(icall("UnityEngine.Camera::get_orthographic"));
    fnCameraSetOrthoSize = reinterpret_cast<decltype(fnCameraSetOrthoSize)>(icall("UnityEngine.Camera::set_orthographicSize"));
    fnAppGetTargetFps = reinterpret_cast<decltype(fnAppGetTargetFps)>(icall("UnityEngine.Application::get_targetFrameRate"));
    fnAppSetTargetFps = reinterpret_cast<decltype(fnAppSetTargetFps)>(icall("UnityEngine.Application::set_targetFrameRate"));
    fnComponentGetTransform = reinterpret_cast<decltype(fnComponentGetTransform)>(icall("UnityEngine.Component::get_transform"));
    fnTransformSetLocalScaleInjected = reinterpret_cast<decltype(fnTransformSetLocalScaleInjected)>(icall("UnityEngine.Transform::set_localScale_Injected"));
    fnRectTransformGetRectInjected = reinterpret_cast<decltype(fnRectTransformGetRectInjected)>(icall("UnityEngine.RectTransform::get_rect_Injected"));
    fnRectTransformGetSizeDeltaInjected = reinterpret_cast<decltype(fnRectTransformGetSizeDeltaInjected)>(icall("UnityEngine.RectTransform::get_sizeDelta_Injected"));
    fnRectTransformSetSizeDeltaInjected = reinterpret_cast<decltype(fnRectTransformSetSizeDeltaInjected)>(icall("UnityEngine.RectTransform::set_sizeDelta_Injected"));
    fnComponentGetGameObject = reinterpret_cast<decltype(fnComponentGetGameObject)>(icall("UnityEngine.Component::get_gameObject"));
    fnGameObjectSetActive = reinterpret_cast<decltype(fnGameObjectSetActive)>(icall("UnityEngine.GameObject::SetActive"));
    fnQualityGetVsync = reinterpret_cast<decltype(fnQualityGetVsync)>(icall("UnityEngine.QualitySettings::get_vSyncCount"));
    fnQualitySetVsync = reinterpret_cast<decltype(fnQualitySetVsync)>(icall("UnityEngine.QualitySettings::set_vSyncCount"));
}

void InstallRemainingHooksOnMainThread() {
    LOGI("Installing Mardestrella remaining hooks on UnityMain...");

    // Unity icall hooks (NOTE: Application::set_targetFrameRate is a 4-byte tail-call thunk and is NOT hooked!)
    HookFn(reinterpret_cast<void*>(fnScreenGetSafeAreaInjected), HookScreenGetSafeAreaInjected, &origScreenGetSafeAreaInjected, "Screen.get_safeArea_Injected");

    // 1. MobileResolutionManager.CalculateAspectFittedResolution (get_minAspect/get_maxAspect are 12-byte methods; fields are written directly)
    if (auto* cls = il2cpp::FindClass("", "MobileResolutionManager")) {
        HookFn(il2cpp::FindMethodPtr(cls, "CalculateAspectFittedResolution", 3), HookCalcFittedRes, &origCalcFittedRes, "MobileResolutionManager.CalculateAspectFittedResolution");
    }

    // 2. ResolutionController
    if (auto* cls = il2cpp::FindClass("", "ResolutionController")) {
        g_hasResCtrlDirty = il2cpp::FindFieldOffset(cls, "dirty", g_offResCtrlDirty);
        g_hasResCtrlMinAR = il2cpp::FindFieldOffset(cls, "minReferenceAspectRatio", g_offResCtrlMinAR);
        g_hasResCtrlMaxAR = il2cpp::FindFieldOffset(cls, "maxReferenceAspectRatio", g_offResCtrlMaxAR);
        HookFn(il2cpp::FindMethodPtr(cls, "Process", 0), HookResCtrlProcess, &origResCtrlProcess, "ResolutionController.Process");
    }

    // 2b. GameResolutionController (keeps RT 1:1 with UI while zooming cam.orthographicSize)
    if (auto* cls = il2cpp::FindClass("", "GameResolutionController")) {
        g_hasGameResCam = il2cpp::FindFieldOffset(cls, "cam", g_offGameResCam);
        g_hasGameResPpc = il2cpp::FindFieldOffset(cls, "pixelPerfectCamera", g_offGameResPpc);
        HookFn(il2cpp::FindMethodPtr(cls, "SetResolution", 1), HookGameSetResolution, &origGameSetResolution, "GameResolutionController.SetResolution");
    }

    // 3. PixelPerfectCamera (incluye get_finalBlitFilterMode real)
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "PixelPerfectCamera")) {
        g_clsPpc = cls;
        bool okX = il2cpp::FindFieldOffset(cls, "m_RefResolutionX", g_offPpcRefX);
        bool okY = il2cpp::FindFieldOffset(cls, "m_RefResolutionY", g_offPpcRefY);
        g_hasPpcStretch = il2cpp::FindFieldOffset(cls, "m_StretchFill", g_offPpcStretch);
        g_hasPpcFields = okX && okY;
        HookFn(il2cpp::FindMethodPtr(cls, "get_offscreenRTSize", 0), HookPpcOffscreenRTSize, &origPpcOffscreenRTSize, "PixelPerfectCamera.get_offscreenRTSize");
        HookFn(il2cpp::FindMethodPtr(cls, "UpdateCameraProperties", 0), HookPpcUpdateCamera, &origPpcUpdateCamera, "PixelPerfectCamera.UpdateCameraProperties");
        HookFn(il2cpp::FindMethodPtr(cls, "get_finalBlitFilterMode", 0), HookPpcGetFinalBlitFilter, &origPpcGetFinalBlitFilter, "PixelPerfectCamera.get_finalBlitFilterMode");
    }

    // 4. SosPixelPerfectCamera & CameraResolutionController (optional)
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "SosPixelPerfectCamera")) {
        g_clsSosPpc = cls;
        g_hasSosStretch = il2cpp::FindFieldOffset(cls, "stretchFill", g_offSosStretch);
        g_hasSosRefSize = il2cpp::FindFieldOffset(cls, "referenceSize", g_offSosRefSize);
        HookFn(il2cpp::FindMethodPtr(cls, "DoThing", 0), HookSosDoThing, &origSosDoThing, "SosPixelPerfectCamera.DoThing");
    }
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "CameraResolutionController")) {
        g_clsCamResCtrl = cls;
        g_hasCamResStretch = il2cpp::FindFieldOffset(cls, "stretchFill", g_offCamResStretch);
        g_hasCamResRefSize = il2cpp::FindFieldOffset(cls, "referenceSize", g_offCamResRefSize);
        HookFn(il2cpp::FindMethodPtr(cls, "DoThing", 0), HookCamResDoThing, &origCamResDoThing, "CameraResolutionController.DoThing");
    }

    // 5. UIResolutionController (Android already scales CanvasScaler/fixedSizeCanvasLayers; no Graphic.GetPixelAdjustedRect double-stretch!)
    if (auto* cls = il2cpp::FindClass("", "UIResolutionController")) {
        HookFn(il2cpp::FindMethodPtr(cls, "ApplyLetterboxing", 1), HookUiApplyLetterbox, &origUiApplyLetterbox, "UIResolutionController.ApplyLetterboxing");
    }

    // 6. Cutscene bars
    g_clsCutsceneBars = il2cpp::FindClass("", "CutsceneBars");
    if (auto* cls = il2cpp::FindClass("", "View")) {
        HookFn(il2cpp::FindMethodPtr(cls, "PlayInAnimation", 0), HookViewPlayIn, &origViewPlayIn, "View.PlayInAnimation");
    }

    // 7. SafeAreaContainer
    if (auto* cls = il2cpp::FindClass("", "SafeAreaContainer")) {
        HookFn(il2cpp::FindMethodPtr(cls, "ApplySafeArea", 1), HookSafeAreaApply, &origSafeAreaApply, "SafeAreaContainer.ApplySafeArea");
    }

    // 8. InGameTouchUI (handheld control toggle + strict back-arrow hiding)
    if (auto* cls = il2cpp::FindClass("", "InGameTouchUI")) {
        g_hasTouchLockedHidden = il2cpp::FindFieldOffset(cls, "<isLockedHidden>k__BackingField", g_offTouchLockedHidden);
        g_hasTouchMenuBackBtn = il2cpp::FindFieldOffset(cls, "menuBackBtn", g_offTouchMenuBackBtn);
        g_hasTouchActionBackBtn = il2cpp::FindFieldOffset(cls, "actionBackBtn", g_offTouchActionBackBtn);
        g_hasTouchMainContainer = il2cpp::FindFieldOffset(cls, "mainUIContainer", g_offTouchMainContainer);
        fnTouchHideUI = reinterpret_cast<decltype(fnTouchHideUI)>(il2cpp::FindMethodPtr(cls, "HideUI", 0));
        fnTouchShowUI = reinterpret_cast<decltype(fnTouchShowUI)>(il2cpp::FindMethodPtr(cls, "ShowUI", 0));
        HookFn(reinterpret_cast<void*>(fnTouchShowUI), HookTouchShowUI, &origTouchShowUI, "InGameTouchUI.ShowUI");
        HookFn(il2cpp::FindMethodPtr(cls, "Update", 0), HookTouchUpdate, &origTouchUpdate, "InGameTouchUI.Update");
        HookFn(il2cpp::FindMethodPtr(cls, "OnControllerChanged", 2), HookTouchOnCtrlChanged, &origTouchOnCtrlChanged, "InGameTouchUI.OnControllerChanged");
        HookFn(il2cpp::FindMethodPtr(cls, "ApplyUIConfig", 2), HookTouchApplyUIConfig, &origTouchApplyUIConfig, "InGameTouchUI.ApplyUIConfig");
        HookFn(il2cpp::FindMethodPtr(cls, "SetupUI", 1), HookTouchSetupUI, &origTouchSetupUI, "InGameTouchUI.SetupUI");
    }

    // 9. Resolve URP pipeline & camera AA methods for native RenderScale / UpscaleMethod / MSAA / FXAA / SMAA
    if (auto* clsGs = il2cpp::FindClass("UnityEngine.Rendering", "GraphicsSettings")) {
        fnGraphicsGetCurrentRP = reinterpret_cast<decltype(fnGraphicsGetCurrentRP)>(
            il2cpp::FindMethodPtr(clsGs, "get_currentRenderPipeline", 0));
    }
    g_clsUrpAsset = il2cpp::FindClass("UnityEngine.Rendering.Universal", "UniversalRenderPipelineAsset");
    if (g_clsUrpAsset) {
        fnUrpSetRenderScale = reinterpret_cast<decltype(fnUrpSetRenderScale)>(
            il2cpp::FindMethodPtr(g_clsUrpAsset, "set_renderScale", 1));
        fnUrpSetUpscalingFilter = reinterpret_cast<decltype(fnUrpSetUpscalingFilter)>(
            il2cpp::FindMethodPtr(g_clsUrpAsset, "set_upscalingFilter", 1));
        fnUrpSetUpscaleMethod = reinterpret_cast<decltype(fnUrpSetUpscaleMethod)>(
            il2cpp::FindMethodPtr(g_clsUrpAsset, "set_upscaleMethod", 1));
        fnUrpSetMsaa = reinterpret_cast<decltype(fnUrpSetMsaa)>(
            il2cpp::FindMethodPtr(g_clsUrpAsset, "set_msaaSampleCount", 1));
        HookFn(il2cpp::FindMethodPtr(g_clsUrpAsset, "get_upscaleMethod", 0), HookUrpGetUpscaleMethod, &origUrpGetUpscaleMethod, "UniversalRenderPipelineAsset.get_upscaleMethod");
        LOGI("Resolved URP asset methods: rp=%p scale=%p upscalingFilter=%p legacyUpscale=%p msaa=%p",
             reinterpret_cast<void*>(fnGraphicsGetCurrentRP),
             reinterpret_cast<void*>(fnUrpSetRenderScale),
             reinterpret_cast<void*>(fnUrpSetUpscalingFilter),
             reinterpret_cast<void*>(fnUrpSetUpscaleMethod),
             reinterpret_cast<void*>(fnUrpSetMsaa));
    }

    // 9b. Filtro de escalado final real de Sea of Stars: EclipseDeferredRenderer + EclipseFinalBlitPass + RenderTargetBufferSystem
    if (auto* clsRtbs = il2cpp::FindClass("UnityEngine.Rendering.Universal.Internal", "RenderTargetBufferSystem")) {
        g_hasRtbsFilterMode = il2cpp::FindFieldOffset(clsRtbs, "m_FilterMode", g_offRtbsFilterMode);
        fnRtbsClear = reinterpret_cast<decltype(fnRtbsClear)>(il2cpp::FindMethodPtr(clsRtbs, "Clear", 1));
        HookFn(il2cpp::FindMethodPtr(clsRtbs, "Initialize", 1), HookRtbsInit, &origRtbsInit, "RenderTargetBufferSystem.Initialize");
        HookFn(il2cpp::FindMethodPtr(clsRtbs, "SetCameraSettings", 3), HookRtbsSetCameraSettings, &origRtbsSetCameraSettings, "RenderTargetBufferSystem.SetCameraSettings");
    }
    if (auto* clsRd = il2cpp::FindClass("UnityEngine.Rendering.Universal", "RenderingData")) {
        g_hasRdCameraData = il2cpp::FindFieldOffset(clsRd, "cameraData", g_offRdCameraData);
    }
    if (auto* clsCd = il2cpp::FindClass("UnityEngine.Rendering.Universal", "CameraData")) {
        g_hasCdUpscaleMethod = il2cpp::FindFieldOffset(clsCd, "upscaleMethod", g_offCdUpscaleMethod);
    }
    if (auto* clsEdr = il2cpp::FindClass("UnityEngine.Rendering.Universal", "EclipseDeferredRenderer")) {
        g_hasEclipseColorBufSys = il2cpp::FindFieldOffset(clsEdr, "m_ColorBufferSystem", g_offEclipseColorBufSys);
        HookFn(il2cpp::FindMethodPtr(clsEdr, "Setup", 2), HookEclipseSetup, &origEclipseSetup, "EclipseDeferredRenderer.Setup");
        HookFn(il2cpp::FindMethodPtr(clsEdr, "FinishRendering", 1), HookEclipseFinish, &origEclipseFinish, "EclipseDeferredRenderer.FinishRendering");
    }
    if (auto* clsEfb = il2cpp::FindClass("UnityEngine.Rendering.Universal.Internal", "EclipseFinalBlitPass")) {
        HookFn(il2cpp::FindMethodPtr(clsEfb, "Execute", 2), HookEclipseFinalBlitExecute, &origEclipseFinalBlitExecute, "EclipseFinalBlitPass.Execute");
        HookFn(il2cpp::FindMethodPtr(clsEfb, "ExecuteNewCode", 2), HookEclipseFinalBlitExecNew, &origEclipseFinalBlitExecNew, "EclipseFinalBlitPass.ExecuteNewCode");
        HookFn(il2cpp::FindMethodPtr(clsEfb, "ExecutePass", 4), HookEclipseFinalBlitExecutePass, &origEclipseFinalBlitExecutePass, "EclipseFinalBlitPass.ExecutePass");
    }
    LOGI("Eclipse upscale resolved: urpGetUpscale=%d ppcFinalFilter=%d rtbsInit=%d rtbsSetCam=%d rtbsFilter=%d rtbsClear=%d eclipseSetup=%d eclipseFinish=%d eclipseCbs=%d eclipseFinalBlit=%d eclipseExecNew=%d eclipseExecPass=%d rdCamData=%d(%zu) cdUpscale=%d(%zu)",
         origUrpGetUpscaleMethod ? 1 : 0, origPpcGetFinalBlitFilter ? 1 : 0,
         origRtbsInit ? 1 : 0, origRtbsSetCameraSettings ? 1 : 0,
         g_hasRtbsFilterMode ? 1 : 0, fnRtbsClear ? 1 : 0,
         origEclipseSetup ? 1 : 0, origEclipseFinish ? 1 : 0, g_hasEclipseColorBufSys ? 1 : 0,
         origEclipseFinalBlitExecute ? 1 : 0, origEclipseFinalBlitExecNew ? 1 : 0,
         origEclipseFinalBlitExecutePass ? 1 : 0,
         g_hasRdCameraData ? 1 : 0, g_offRdCameraData,
         g_hasCdUpscaleMethod ? 1 : 0, g_offCdUpscaleMethod);
    if (auto* clsExt = il2cpp::FindClass("UnityEngine.Rendering.Universal", "CameraExtensions")) {
        fnGetCamData = reinterpret_cast<decltype(fnGetCamData)>(
            il2cpp::FindMethodPtr(clsExt, "GetUniversalAdditionalCameraData", 1));
    }
    if (auto* clsUacd = il2cpp::FindClass("UnityEngine.Rendering.Universal", "UniversalAdditionalCameraData")) {
        fnCamSetAA = reinterpret_cast<decltype(fnCamSetAA)>(
            il2cpp::FindMethodPtr(clsUacd, "set_antialiasing", 1));
        fnCamSetAAQuality = reinterpret_cast<decltype(fnCamSetAAQuality)>(
            il2cpp::FindMethodPtr(clsUacd, "set_antialiasingQuality", 1));
        fnCamSetPostProc = reinterpret_cast<decltype(fnCamSetPostProc)>(
            il2cpp::FindMethodPtr(clsUacd, "set_renderPostProcessing", 1));
        LOGI("Resolved URP camera AA: ext=%p aa=%p qual=%p pp=%p",
             reinterpret_cast<void*>(fnGetCamData),
             reinterpret_cast<void*>(fnCamSetAA),
             reinterpret_cast<void*>(fnCamSetAAQuality),
             reinterpret_cast<void*>(fnCamSetPostProc));
    }

    // 10. In-game rumble bridge (InputManager & HapticManager -> JuegoActivity via JNI)
    if (auto* cls = il2cpp::FindClass("", "InputManager")) {
        HookFn(il2cpp::FindMethodPtr(cls, "RumbleAllControllers", 2), HookRumbleAll, &origRumbleAll, "InputManager.RumbleAllControllers(2)");
        HookFn(il2cpp::FindMethodPtr(cls, "RumbleController", 3), HookRumbleCtrl, &origRumbleCtrl, "InputManager.RumbleController(3)");
        HookFn(il2cpp::FindMethodPtr(cls, "StopRumbleAllControllers", 0), HookStopRumbleAll, &origStopRumbleAll, "InputManager.StopRumbleAllControllers");
        HookFn(il2cpp::FindMethodPtr(cls, "StopRumbleController", 1), HookStopRumbleCtrl, &origStopRumbleCtrl, "InputManager.StopRumbleController");
    }
    if (auto* cls = il2cpp::FindClass("", "HapticManager")) {
        HookFn(il2cpp::FindMethodPtr(cls, "Vibrate", 1), HookHapticVibrate, &origHapticVibrate, "HapticManager.Vibrate");
    }

    // 11. Save / Load / Quick-Load bridge (SaveManager, TitleSequenceManager, TitleScreen)
    if (auto* cls = il2cpp::FindClass("", "SaveManager")) {
        fnSaveMgrCanSave = reinterpret_cast<decltype(fnSaveMgrCanSave)>(il2cpp::FindMethodPtr(cls, "CanSave", 0));
        fnSaveMgrAutoSave = reinterpret_cast<decltype(fnSaveMgrAutoSave)>(il2cpp::FindMethodPtr(cls, "AutoSave", 0));
        fnSaveMgrSaveLoaded = reinterpret_cast<decltype(fnSaveMgrSaveLoaded)>(il2cpp::FindMethodPtr(cls, "SaveLoadedSaveSlot", 0));
        fnSaveMgrSaveToSlot = reinterpret_cast<decltype(fnSaveMgrSaveToSlot)>(il2cpp::FindMethodPtr(cls, "SaveLoadedSaveToSlotIndex", 1));
        fnSaveMgrGetSlot = reinterpret_cast<decltype(fnSaveMgrGetSlot)>(il2cpp::FindMethodPtr(cls, "GetSaveSlot", 1));
        fnSaveMgrGetMostRecent = reinterpret_cast<decltype(fnSaveMgrGetMostRecent)>(il2cpp::FindMethodPtr(cls, "GetMostRecentSaveSlot", 1));
        fnSaveMgrLoadSlotSetLast = reinterpret_cast<decltype(fnSaveMgrLoadSlotSetLast)>(il2cpp::FindMethodPtr(cls, "LoadSaveSlotAndSetLastIndex", 1));
        fnSaveMgrCanContinue = reinterpret_cast<decltype(fnSaveMgrCanContinue)>(il2cpp::FindMethodPtr(cls, "CanUseContinue", 0));

        HookFn(il2cpp::FindMethodPtr(cls, "OnInitialSaveDataLoadingDone", 0), HookSaveMgrOnInitDone, &origSaveMgrOnInitDone, "SaveManager.OnInitialSaveDataLoadingDone");
        HookFn(il2cpp::FindMethodPtr(cls, "LoadSaveData", 0), HookSaveMgrLoadData, &origSaveMgrLoadData, "SaveManager.LoadSaveData");
        HookFn(reinterpret_cast<void*>(fnSaveMgrCanSave), HookSaveMgrCanSave, &origSaveMgrCanSave, "SaveManager.CanSave");
        HookFn(reinterpret_cast<void*>(fnSaveMgrCanContinue), HookSaveMgrCanContinue, &origSaveMgrCanContinue, "SaveManager.CanUseContinue");
    }
    if (auto* cls = il2cpp::FindClass("", "TitleSequenceManager")) {
        fnTitleSeqContinueSaveFile = reinterpret_cast<decltype(fnTitleSeqContinueSaveFile)>(il2cpp::FindMethodPtr(cls, "ContinueSaveFile", 1));
        fnTitleSeqOnContinue = reinterpret_cast<decltype(fnTitleSeqOnContinue)>(il2cpp::FindMethodPtr(cls, "OnContinueSelected", 0));

        HookFn(il2cpp::FindMethodPtr(cls, "OnTitleScreenLoadingDone", 0), HookTitleSeqOnTitleLoaded, &origTitleSeqOnTitleLoaded, "TitleSequenceManager.OnTitleScreenLoadingDone");
        HookFn(il2cpp::FindMethodPtr(cls, "SaveManager_OnSaveDataLoaded", 0), HookTitleSeqOnSaveLoaded, &origTitleSeqOnSaveLoaded, "TitleSequenceManager.SaveManager_OnSaveDataLoaded");
        HookFn(il2cpp::FindMethodPtr(cls, "OnDestroy", 0), HookTitleSeqOnDestroy, &origTitleSeqOnDestroy, "TitleSequenceManager.OnDestroy");
    }
    if (auto* cls = il2cpp::FindClass("", "TitleScreen")) {
        g_hasTitleOptionsBtn = il2cpp::FindFieldOffset(cls, "optionsButton", g_offTitleOptionsBtn);
        fnTitleAssignCtrl = reinterpret_cast<decltype(fnTitleAssignCtrl)>(il2cpp::FindMethodPtr(cls, "AssignFirstPlayerController", 0));
        fnTitleOnContinue = reinterpret_cast<decltype(fnTitleOnContinue)>(il2cpp::FindMethodPtr(cls, "OnContinue", 0));
        HookFn(il2cpp::FindMethodPtr(cls, "Update", 0), HookTitleScreenUpdate, &origTitleScreenUpdate, "TitleScreen.Update");
    }

    // 12. v1.0.10: Turbo, Cheats, Heal, Difficulty/Relics, Save Slot Metadata & Stats
    g_clsSaveMgr = il2cpp::FindClass("", "SaveManager");
    g_clsPartyMgr = il2cpp::FindClass("", "PlayerPartyManager");
    g_clsRelicMgr = il2cpp::FindClass("", "RelicManager");
    g_clsLevelMgr = il2cpp::FindClass("", "LevelManager");
    g_clsAchMgr = il2cpp::FindClass("", "AchievementManager");

    if (auto* cls = il2cpp::FindClass("UnityEngine", "Time")) {
        fnTimeGetTimeScale = reinterpret_cast<decltype(fnTimeGetTimeScale)>(il2cpp::FindMethodPtr(cls, "get_timeScale", 0));
        HookFn(il2cpp::FindMethodPtr(cls, "set_timeScale", 1), HookTimeSetTimeScale, &origTimeSetTimeScale, "Time.set_timeScale");
    }
    if (auto* cls = il2cpp::FindClass("", "CombatDamage")) {
        g_hasDmgFinal = il2cpp::FindFieldOffset(cls, "finalDamage", g_offDmgFinal);
        g_hasDmgOverriden = il2cpp::FindFieldOffset(cls, "damageOverriden", g_offDmgOverriden);
        g_hasDmgOverride = il2cpp::FindFieldOffset(cls, "damageOverride", g_offDmgOverride);
        HookFn(il2cpp::FindMethodPtr(cls, "ApplyPlayerToEnemyModifiers", 2), HookDmgP2E, &origDmgP2E, "CombatDamage.ApplyPlayerToEnemyModifiers");
        HookFn(il2cpp::FindMethodPtr(cls, "ApplyEnemyToPlayerModifiers", 2), HookDmgE2P, &origDmgE2P, "CombatDamage.ApplyEnemyToPlayerModifiers");
        HookFn(il2cpp::FindMethodPtr(cls, "ApplyPlayerIncomingDamageModifiers", 1), HookDmgIncoming, &origDmgIncoming, "CombatDamage.ApplyPlayerIncomingDamageModifiers");
    }
    if (auto* cls = il2cpp::FindClass("", "CharacterStatsManager")) {
        fnCharStatsGetLevel = reinterpret_cast<decltype(fnCharStatsGetLevel)>(il2cpp::FindMethodPtr(cls, "GetLevel", 2));
        HookFn(il2cpp::FindMethodPtr(cls, "AwardXP", 1), HookCharStatsAwardXP, &origCharStatsAwardXP, "CharacterStatsManager.AwardXP");
        HookFn(il2cpp::FindMethodPtr(cls, "ConsumeComboPoints", 1), HookCharStatsConsumeCombo, &origCharStatsConsumeCombo, "CharacterStatsManager.ConsumeComboPoints");
        HookFn(il2cpp::FindMethodPtr(cls, "ConsumeUltPoints", 0), HookCharStatsConsumeUlt, &origCharStatsConsumeUlt, "CharacterStatsManager.ConsumeUltPoints");
    }
    if (auto* cls = il2cpp::FindClass("", "CurrencyManager")) {
        HookFn(il2cpp::FindMethodPtr(cls, "AwardCurrency", 3), HookCurrencyAward3, &origCurrencyAward3, "CurrencyManager.AwardCurrency(3)");
        HookFn(il2cpp::FindMethodPtr(cls, "AwardCurrency", 4), HookCurrencyAward4, &origCurrencyAward4, "CurrencyManager.AwardCurrency(4)");
    }
    if (auto* cls = il2cpp::FindClass("", "PlayableCharacterData")) {
        g_hasCharCurSP = il2cpp::FindFieldOffset(cls, "currentSP", g_offCharCurSP);
        HookFn(il2cpp::FindMethodPtr(cls, "SetCurrentSP", 1), HookCharSetSP, &origCharSetSP, "PlayableCharacterData.SetCurrentSP");
    }
    if (g_clsPartyMgr) {
        fnPartyFullHeal = reinterpret_cast<decltype(fnPartyFullHeal)>(il2cpp::FindMethodPtr(g_clsPartyMgr, "FullHealParty", 0));
        HookFn(il2cpp::FindMethodPtr(g_clsPartyMgr, "SetPartyState", 0), HookPartySetState, &origPartySetState, "PlayerPartyManager.SetPartyState");
    }
    if (g_clsRelicMgr) {
        fnRelicSetDiff = reinterpret_cast<decltype(fnRelicSetDiff)>(il2cpp::FindMethodPtr(g_clsRelicMgr, "SetGameDifficulty", 2));
        fnRelicDisableAll = reinterpret_cast<decltype(fnRelicDisableAll)>(il2cpp::FindMethodPtr(g_clsRelicMgr, "DisableAllRelics", 0));
    }
    if (auto* cls = il2cpp::FindClass("", "SaveGameSlot")) {
        g_hasSlotEmpty = il2cpp::FindFieldOffset(cls, "empty", g_offSlotEmpty);
        g_hasSlotParty = il2cpp::FindFieldOffset(cls, "partyProgressData", g_offSlotParty);
        g_hasSlotProg = il2cpp::FindFieldOffset(cls, "progressionSaveData", g_offSlotProg);
        g_hasSlotCp = il2cpp::FindFieldOffset(cls, "checkpointData", g_offSlotCp);
    }
    if (auto* cls = il2cpp::FindClass("", "PartyData")) {
        g_hasPartyLevel = il2cpp::FindFieldOffset(cls, "currentLevel", g_offPartyLevel);
        g_hasPartyXP = il2cpp::FindFieldOffset(cls, "totalXP", g_offPartyXP);
    }
    if (auto* cls = il2cpp::FindClass("", "ProgressionSaveData")) {
        g_hasProgPlayTime = il2cpp::FindFieldOffset(cls, "playTime", g_offProgPlayTime);
        g_hasProgSaveCount = il2cpp::FindFieldOffset(cls, "saveCount", g_offProgSaveCount);
        g_hasProgDeathCount = il2cpp::FindFieldOffset(cls, "deathCount", g_offProgDeathCount);
    }
    if (auto* cls = il2cpp::FindClass("", "CheckpointData")) {
        g_hasCpLevel = il2cpp::FindFieldOffset(cls, "level", g_offCpLevel);
    }
    if (auto* cls = il2cpp::FindClass("", "LevelReference")) {
        g_hasLevelRefGuid = il2cpp::FindFieldOffset(cls, "levelDefinitionGuid", g_offLevelRefGuid);
    }

    // 13. v1.0.12: Live Achievements reader (AchievementManager, AchievementData, AchievementState, Localization)
    if (g_clsAchMgr) {
        fnAchMgrGetAll = reinterpret_cast<decltype(fnAchMgrGetAll)>(il2cpp::FindMethodPtr(g_clsAchMgr, "GetAllAchievements", 0));
        fnAchMgrGetState = reinterpret_cast<decltype(fnAchMgrGetState)>(il2cpp::FindMethodPtr(g_clsAchMgr, "GetAchievementStateByAchRef", 1));
        HookFn(il2cpp::FindMethodPtr(g_clsAchMgr, "RestoreSaveData", 1), HookAchRestoreSaveData, &origAchRestoreSaveData, "AchievementManager.RestoreSaveData");
    }
    if (auto* cls = il2cpp::FindClass("", "AchievementData")) {
        fnAchDataGetRef = reinterpret_cast<decltype(fnAchDataGetRef)>(il2cpp::FindMethodPtr(cls, "get_Reference", 0));
        g_hasAchName = il2cpp::FindFieldOffset(cls, "achievementName", g_offAchName);
        g_hasAchDesc = il2cpp::FindFieldOffset(cls, "achievementDescription", g_offAchDesc);
        g_hasAchHidden = il2cpp::FindFieldOffset(cls, "hidden", g_offAchHidden);
        g_hasAchValue = il2cpp::FindFieldOffset(cls, "valueToUnlock", g_offAchValue);
        g_hasAchSort = il2cpp::FindFieldOffset(cls, "sortOrder", g_offAchSort);
        g_hasAchSteamId = il2cpp::FindFieldOffset(cls, "steamAchievementId", g_offAchSteamId);
        g_hasAchDisableMobile = il2cpp::FindFieldOffset(cls, "disableOnMobile", g_offAchDisableMobile);
    }
    if (auto* cls = il2cpp::FindClass("", "AchievementState")) {
        g_hasAchStateUnlocked = il2cpp::FindFieldOffset(cls, "unlocked", g_offAchStateUnlocked);
        g_hasAchStateProgress = il2cpp::FindFieldOffset(cls, "progress", g_offAchStateProgress);
    }
    if (auto* cls = il2cpp::FindClass("Sabotage.Localization", "LocalizationId")) {
        g_hasLocCatStr = il2cpp::FindFieldOffset(cls, "categoryName", g_offLocCatStr);
        g_hasLocIdStr = il2cpp::FindFieldOffset(cls, "locId", g_offLocIdStr);
    }
    g_clsLocMgr = il2cpp::FindClass("Sabotage.Localization", "LocalizationManager");
    if (g_clsLocMgr) {
        fnLocGetText1 = reinterpret_cast<decltype(fnLocGetText1)>(il2cpp::FindMethodPtr(g_clsLocMgr, "GetText", 1));
        fnLocGetText4 = reinterpret_cast<decltype(fnLocGetText4)>(il2cpp::FindMethodPtr(g_clsLocMgr, "GetText", 4));
        fnLocIsCatLoaded = reinterpret_cast<decltype(fnLocIsCatLoaded)>(il2cpp::FindMethodPtr(g_clsLocMgr, "IsCategoryLoaded", 1));
        fnLocIsCatLoading = reinterpret_cast<decltype(fnLocIsCatLoading)>(il2cpp::FindMethodPtr(g_clsLocMgr, "IsCategoryLoading", 1));
        fnLocLoadCategory = reinterpret_cast<decltype(fnLocLoadCategory)>(il2cpp::FindMethodPtr(g_clsLocMgr, "LoadCategory", 1));
        fnLocGetLang = reinterpret_cast<decltype(fnLocGetLang)>(il2cpp::FindMethodPtr(g_clsLocMgr, "get_CurrentLanguage", 0));
        fnLocSetLang = reinterpret_cast<decltype(fnLocSetLang)>(il2cpp::FindMethodPtr(g_clsLocMgr, "SetCurrentLanguage", 1));
    }
    if (!fnQualityGetVsync || !fnQualitySetVsync) {
        if (auto* clsQ = il2cpp::FindClass("UnityEngine", "QualitySettings")) {
            if (!fnQualityGetVsync) {
                fnQualityGetVsyncIl2 = reinterpret_cast<decltype(fnQualityGetVsyncIl2)>(il2cpp::FindMethodPtr(clsQ, "get_vSyncCount", 0));
            }
            if (!fnQualitySetVsync) {
                fnQualitySetVsyncIl2 = reinterpret_cast<decltype(fnQualitySetVsyncIl2)>(il2cpp::FindMethodPtr(clsQ, "set_vSyncCount", 1));
            }
        }
    }

    // 14. v1.0.12: Hide TitleScreenMobile extra buttons + synced AudioManager / PostProcessManager options
    g_clsGameObject = il2cpp::FindClass("UnityEngine", "GameObject");
    if (g_clsGameObject) {
        fnGameObjectFind = reinterpret_cast<decltype(fnGameObjectFind)>(
            il2cpp::FindMethodPtr(g_clsGameObject, "Find", 1));
    }
    if (auto* clsRt = il2cpp::FindClass("", "RuntimeInitializer")) {
        g_hasRuntimeSplashImage = il2cpp::FindFieldOffset(clsRt, "splashImage", g_offRuntimeSplashImage);
        HookFn(il2cpp::FindMethodPtr(clsRt, "Awake", 0), HookRuntimeAwake, &origRuntimeAwake, "RuntimeInitializer.Awake");
        HookFn(il2cpp::FindMethodPtr(clsRt, "OnGameInitializationDone", 0), HookRuntimeOnInitDone, &origRuntimeOnInitDone, "RuntimeInitializer.OnGameInitializationDone");
        HookFn(il2cpp::FindMethodPtr(clsRt, "StartStartupSequence", 0), HookRuntimeStartSeq, &origRuntimeStartSeq, "RuntimeInitializer.StartStartupSequence");
        HookFn(il2cpp::FindMethodPtr(clsRt, "LoadLogoScreen", 0), HookRuntimeLoadLogo, &origRuntimeLoadLogo, "RuntimeInitializer.LoadLogoScreen");
    }
    g_clsTitleMobile = il2cpp::FindClass("", "TitleScreenMobile");
    if (g_clsTitleMobile) {
        g_hasTitleMoreGamesBtn = il2cpp::FindFieldOffset(g_clsTitleMobile, "moreGamesButton", g_offTitleMoreGamesBtn);
        g_hasTitleSupportBtn = il2cpp::FindFieldOffset(g_clsTitleMobile, "supportButton", g_offTitleSupportBtn);
        HookFn(il2cpp::FindMethodPtr(g_clsTitleMobile, "RefreshButtons", 0), HookTitleMobileRefresh, &origTitleMobileRefresh, "TitleScreenMobile.RefreshButtons");
        HookFn(il2cpp::FindMethodPtr(g_clsTitleMobile, "ShowChoices", 0), HookTitleMobileShowChoices, &origTitleMobileShowChoices, "TitleScreenMobile.ShowChoices");
    }
    g_clsAudioMgr = il2cpp::FindClass("", "AudioManager");
    if (g_clsAudioMgr) {
        fnAudioGetVol = reinterpret_cast<decltype(fnAudioGetVol)>(il2cpp::FindMethodPtr(g_clsAudioMgr, "GetCurrentVolume", 1));
        fnAudioSetVol = reinterpret_cast<decltype(fnAudioSetVol)>(il2cpp::FindMethodPtr(g_clsAudioMgr, "SetCurrentVolume", 2));
    }
    g_clsPostProcMgr = il2cpp::FindClass("", "PostProcessManager");
    if (g_clsPostProcMgr) {
        fnPpGetBright = reinterpret_cast<decltype(fnPpGetBright)>(il2cpp::FindMethodPtr(g_clsPostProcMgr, "GetGameBrightness", 0));
        fnPpSetBright = reinterpret_cast<decltype(fnPpSetBright)>(il2cpp::FindMethodPtr(g_clsPostProcMgr, "SetGameBrightness", 1));
    }

    // 15. v1.0.15: Quick Menu pause suppression, splash/video aspect fitting, Coachmark sprite fix, and LevelDefinition zone lookup
    if (auto* cls = il2cpp::FindClass("", "PauseManager")) {
        HookFn(il2cpp::FindMethodPtr(cls, "OnApplicationPause", 1), HookPauseOnAppPause, &origPauseOnAppPause, "PauseManager.OnApplicationPause");
        HookFn(il2cpp::FindMethodPtr(cls, "OnApplicationFocus", 1), HookPauseOnAppFocus, &origPauseOnAppFocus, "PauseManager.OnApplicationFocus");
    }
    if (auto* clsImg = il2cpp::FindClass("UnityEngine.UI", "Image")) {
        fnImageSetPreserveAspect = reinterpret_cast<decltype(fnImageSetPreserveAspect)>(
            il2cpp::FindMethodPtr(clsImg, "set_preserveAspect", 1));
    }
    if (auto* cls = il2cpp::FindClass("", "LogoTransitionScreen")) {
        g_hasLogoImage = il2cpp::FindFieldOffset(cls, "logoImage", g_offLogoImage);
        HookFn(il2cpp::FindMethodPtr(cls, "Init", 1), HookLogoInit, &origLogoInit, "LogoTransitionScreen.Init");
        HookFn(il2cpp::FindMethodPtr(cls, "ShowNextImage", 0), HookLogoShowNext, &origLogoShowNext, "LogoTransitionScreen.ShowNextImage");
    }
    if (auto* clsVp = il2cpp::FindClass("UnityEngine.Video", "VideoPlayer")) {
        fnVideoSetAspectRatio = reinterpret_cast<decltype(fnVideoSetAspectRatio)>(
            il2cpp::FindMethodPtr(clsVp, "set_aspectRatio", 1));
    }
    if (auto* cls = il2cpp::FindClass("", "DefaultSoSVideoPlayer")) {
        g_hasVideoPlayer = il2cpp::FindFieldOffset(cls, "videoPlayer", g_offVideoPlayer);
        g_hasVideoRawImage = il2cpp::FindFieldOffset(cls, "rawImage", g_offVideoRawImage);
        HookFn(il2cpp::FindMethodPtr(cls, "PlayVideo", 3), HookVideoPlayVideo, &origVideoPlayVideo, "DefaultSoSVideoPlayer.PlayVideo");
        HookFn(il2cpp::FindMethodPtr(cls, "OnVideoPrepared", 1), HookVideoOnPrepared, &origVideoOnPrepared, "DefaultSoSVideoPlayer.OnVideoPrepared");
    }
    if (auto* cls = il2cpp::FindClass("", "TitleScreen")) {
        HookFn(il2cpp::FindMethodPtr(cls, "OnEnable", 0), HookTitleScreenOnEnable, &origTitleScreenOnEnable, "TitleScreen.OnEnable");
    }
    if (auto* clsTmp = il2cpp::FindClass("TMPro", "TMP_Text")) {
        fnTmpGetText = reinterpret_cast<decltype(fnTmpGetText)>(il2cpp::FindMethodPtr(clsTmp, "get_text", 0));
        fnTmpSetText = reinterpret_cast<decltype(fnTmpSetText)>(il2cpp::FindMethodPtr(clsTmp, "set_text", 1));
        HookFn(il2cpp::FindMethodPtr(clsTmp, "set_text", 1), HookTmpTextAssign, &origTmpTextAssign, "TMP_Text.set_text");
        HookFn(il2cpp::FindMethodPtr(clsTmp, "SetTextInternal", 1), HookTmpSetTextInternal, &origTmpSetTextInternal, "TMP_Text.SetTextInternal");
    }
    if (auto* clsLoc = il2cpp::FindClass("Sabotage.Localization", "TextLocalizer")) {
        g_hasTextLocTmp = il2cpp::FindFieldOffset(clsLoc, "textMeshProText", g_offTextLocTmp);
        HookFn(il2cpp::FindMethodPtr(clsLoc, "SetTextInternal", 1), HookTextLocSetInternal, &origTextLocSetInternal, "TextLocalizer.SetTextInternal");
    }
    if (auto* clsInp = il2cpp::FindClass("", "InputManager")) {
        HookFn(il2cpp::FindMethodPtr(clsInp, "GetTextButtonImageTag", 3), HookInputGetBtnTag, &origInputGetBtnTag, "InputManager.GetTextButtonImageTag");
    }
    if (auto* clsText = il2cpp::FindClass("UnityEngine.UI", "Text")) {
        HookFn(il2cpp::FindMethodPtr(clsText, "set_text", 1), HookUiTextAssign, &origUiTextAssign, "UI.Text.set_text");
    }
    if (auto* cls = il2cpp::FindClass("", "CoachmarkAction")) {
        g_hasCoachmarkText = il2cpp::FindFieldOffset(cls, "text", g_offCoachmarkText);
        HookFn(il2cpp::FindMethodPtr(cls, "Init", 3), HookCoachmarkInit, &origCoachmarkInit, "CoachmarkAction.Init");
        HookFn(il2cpp::FindMethodPtr(cls, "OnControllerChanged", 1), HookCoachmarkOnCtrl, &origCoachmarkOnCtrl, "CoachmarkAction.OnControllerChanged");
        HookFn(il2cpp::FindMethodPtr(cls, "OnEnable", 0), HookCoachmarkOnEnable, &origCoachmarkOnEnable, "CoachmarkAction.OnEnable");
    }
    if (g_clsLevelMgr) {
        fnLevelMgrGetDef = reinterpret_cast<decltype(fnLevelMgrGetDef)>(
            il2cpp::FindMethodPtr(g_clsLevelMgr, "GetLevelDefinition", 1));
        fnLevelMgrGetCurrentLevel = reinterpret_cast<decltype(fnLevelMgrGetCurrentLevel)>(
            il2cpp::FindMethodPtr(g_clsLevelMgr, "get_CurrentLevel", 0));
    }
    if (auto* cls = il2cpp::FindClass("", "LevelDefinition")) {
        g_hasLevelDefId = il2cpp::FindFieldOffset(cls, "levelId", g_offLevelDefId);
        g_hasLevelDefNameLocId = il2cpp::FindFieldOffset(cls, "levelNameLocId", g_offLevelDefNameLocId);
    }

    // 16. v1.0.16: Real GPU Color Grading & Bloom, InputManager deadzone, Timed Hits Assist
    if (g_clsPostProcMgr) {
        g_hasPpLevelVol = il2cpp::FindFieldOffset(g_clsPostProcMgr, "levelVolume", g_offPpLevelVol);
    }
    if (auto* clsVol = il2cpp::FindClass("UnityEngine.Rendering", "Volume")) {
        fnVolGetProfile = reinterpret_cast<decltype(fnVolGetProfile)>(il2cpp::FindMethodPtr(clsVol, "get_profile", 0));
    }
    if (auto* clsProf = il2cpp::FindClass("UnityEngine.Rendering", "VolumeProfile")) {
        g_hasProfileComponents = il2cpp::FindFieldOffset(clsProf, "components", g_offProfileComponents);
    }
    g_clsColorAdj = il2cpp::FindClass("UnityEngine.Rendering.Universal", "ColorAdjustments");
    if (g_clsColorAdj) {
        g_hasColorAdjSat = il2cpp::FindFieldOffset(g_clsColorAdj, "saturation", g_offColorAdjSat);
        g_hasColorAdjCon = il2cpp::FindFieldOffset(g_clsColorAdj, "contrast", g_offColorAdjCon);
    }
    g_clsBloom = il2cpp::FindClass("UnityEngine.Rendering.Universal", "Bloom");
    if (g_clsBloom) {
        g_hasBloomIntensity = il2cpp::FindFieldOffset(g_clsBloom, "intensity", g_offBloomIntensity);
    }
    g_clsInputMgr = il2cpp::FindClass("", "InputManager");
    if (g_clsInputMgr) {
        g_hasInputDeadZone = il2cpp::FindFieldOffset(g_clsInputMgr, "joystickDeadZone", g_offInputDeadZone);
    }
    if (auto* cls = il2cpp::FindClass("", "TimedInputHandler")) {
        g_hasTimedWinMult = il2cpp::FindFieldOffset(cls, "windowDurationMultiplier", g_offTimedWinMult);
        HookFn(il2cpp::FindMethodPtr(cls, "SetWindowDurationMultiplier", 1), HookTimedSetWinMult, &origTimedSetWinMult, "TimedInputHandler.SetWindowDurationMultiplier");
        HookFn(il2cpp::FindMethodPtr(cls, "BeginInputPhase", 0), HookTimedBeginInput, &origTimedBeginInput, "TimedInputHandler.BeginInputPhase");
    }
    if (auto* cls = il2cpp::FindClass("", "AbstractTimedAttackHandler")) {
        HookFn(il2cpp::FindMethodPtr(cls, "DoTimedHitIndicatorFlash", 0), HookAbstractAttackFlash, &origAbstractAttackFlash, "AbstractTimedAttackHandler.DoTimedHitIndicatorFlash");
        HookFn(il2cpp::FindMethodPtr(cls, "CanAutoTimeHit", 1), HookCanAutoTimeHit, &origCanAutoTimeHit, "AbstractTimedAttackHandler.CanAutoTimeHit");
    }
    if (auto* cls = il2cpp::FindClass("", "TimedAttackHandler")) {
        HookFn(il2cpp::FindMethodPtr(cls, "DoTimedHitIndicatorFlash", 0), HookTimedAttackFlash, &origTimedAttackFlash, "TimedAttackHandler.DoTimedHitIndicatorFlash");
    }
    if (auto* cls = il2cpp::FindClass("", "TimedBlockHandler")) {
        HookFn(il2cpp::FindMethodPtr(cls, "DoTimedHitIndicatorFlash", 0), HookTimedBlockFlash, &origTimedBlockFlash, "TimedBlockHandler.DoTimedHitIndicatorFlash");
        HookFn(il2cpp::FindMethodPtr(cls, "CanAutoTimeBlock", 0), HookCanAutoTimeBlock, &origCanAutoTimeBlock, "TimedBlockHandler.CanAutoTimeBlock");
    }

    LOGI("Mardestrella hooks installed: %d total", g_hookCount.load());
    AppendNativeTrace("native: main hooks installed");
}

void InstallBootstrapHook() {
    if (g_hooksInstalled.exchange(true)) return;
    if (auto* cls = il2cpp::FindClass("", "MobileResolutionManager")) {
        g_hasMobilePrevRes = il2cpp::FindFieldOffset(cls, "prevScreenResolution", g_offMobilePrevRes);
        g_hasMobileMinAR = il2cpp::FindFieldOffset(cls, "minReferenceAspectRatio", g_offMobileMinAR);
        g_hasMobileMaxAR = il2cpp::FindFieldOffset(cls, "maxReferenceAspectRatio", g_offMobileMaxAR);
        AppendNativeTrace("native: installing LateUpdate hook");
        if (!HookFn(il2cpp::FindMethodPtr(cls, "LateUpdate", 0), HookMobileLateUpdate, &origMobileLateUpdate, "MobileResolutionManager.LateUpdate")) {
            g_hooksInstalled.store(false);
            AppendNativeTrace("native: LateUpdate hook FAILED");
        } else {
            AppendNativeTrace("native: LateUpdate hooked");
        }
    }
}

void* InitThread(void*) {
    LOGI("Mardestrella init thread started");
    AppendNativeTrace("native: InitThread started");

    void* handle = nullptr;
    for (int i = 0; i < 600 && !handle; ++i) {
        handle = dlopen("libil2cpp.so", RTLD_NOLOAD);
        if (!handle) usleep(50000); // 50 ms
    }
    if (!handle) {
        LOGE("Timed out waiting for libil2cpp.so");
        AppendNativeTrace("native: libil2cpp.so timeout");
        return nullptr;
    }
    AppendNativeTrace("native: libil2cpp.so loaded");
    // Re-install signal handlers after libunity.so/libcrashlytics-handler.so load
    InstallCrashHandlerSignals();

    if (!il2cpp::Load(handle)) {
        LOGE("Failed to resolve il2cpp_* exports");
        AppendNativeTrace("native: il2cpp exports FAILED");
        return nullptr;
    }
    AppendNativeTrace("native: il2cpp exports loaded");

    il2cpp::Domain* domain = nullptr;
    for (int i = 0; i < 600; ++i) {
        domain = il2cpp::g.domain_get();
        if (domain != nullptr) break;
        usleep(50000);
    }
    if (!domain) {
        LOGE("IL2CPP domain not initialized");
        AppendNativeTrace("native: domain timeout");
        return nullptr;
    }

    // Critical fix for libil2cpp.so+0x2121430 (fault=0x135, il2cpp_defaults.thread_class == NULL):
    // Wait until il2cpp_init() has loaded assemblies AND Unity has registered internal calls
    // before calling il2cpp_thread_attach(domain).
    bool runtimeReady = false;
    for (int i = 0; i < 600; ++i) {
        std::size_t asmCount = 0;
        const il2cpp::Assembly** asms = il2cpp::g.domain_get_assemblies(domain, &asmCount);
        void* screenW = il2cpp::g.resolve_icall("UnityEngine.Screen::get_width");
        if (asms && asmCount > 0 && screenW != nullptr) {
            runtimeReady = true;
            break;
        }
        usleep(50000);
    }
    if (!runtimeReady) {
        LOGE("Timed out waiting for IL2CPP assemblies / Unity icalls");
        AppendNativeTrace("native: runtime ready timeout");
        return nullptr;
    }

    usleep(1000000);
    InstallCrashHandlerSignals();
    AppendNativeTrace("native: il2cpp ready, attaching thread");

    void* il2cppThread = il2cpp::g.thread_attach(domain);
    // Resolve icalls (retry briefly while Unity finishes registering internal calls)
    for (int i = 0; i < 200; ++i) {
        ResolveUnityIcalls();
        if (fnScreenGetWidth && fnScreenGetHeight && fnAppSetTargetFps) break;
        usleep(50000);
    }

    bool found = false;
    for (int i = 0; i < 600; ++i) {
        if (il2cpp::FindClass("", "MobileResolutionManager") != nullptr) {
            found = true;
            break;
        }
        usleep(100000); // 100 ms (up to 60s)
    }

    if (found) {
        InstallBootstrapHook();
    } else {
        LOGE("Timed out waiting for MobileResolutionManager class");
        AppendNativeTrace("native: MobileResolutionManager timeout");
    }

    if (il2cppThread && il2cpp::g.thread_detach) {
        il2cpp::g.thread_detach(il2cppThread);
    }
    LOGI("Mardestrella init thread finished (found=%d)", found ? 1 : 0);
    return nullptr;
}

} // namespace

namespace hooks {

void InstallCrashHandler(const std::string& logPath, const std::string& tracePath) {
    if (!logPath.empty()) {
        const std::size_t n = std::min(logPath.size(), sizeof(g_crashLogPath) - 1);
        std::memcpy(g_crashLogPath, logPath.data(), n);
        g_crashLogPath[n] = '\0';
    }
    if (!tracePath.empty()) {
        const std::size_t m = std::min(tracePath.size(), sizeof(g_traceLogPath) - 1);
        std::memcpy(g_traceLogPath, tracePath.data(), m);
        g_traceLogPath[m] = '\0';
    }
    InstallCrashHandlerSignals();
    LOGI("Native crash handler installed -> %s (trace -> %s)", g_crashLogPath, g_traceLogPath);
}

void Start() {
    if (g_threadStarted.exchange(true)) return;
    pthread_t th;
    if (pthread_create(&th, nullptr, InitThread, nullptr) == 0) {
        pthread_detach(th);
    } else {
        LOGE("Failed to spawn init thread");
        g_threadStarted.store(false);
    }
}

std::string Status() {
    std::ostringstream oss;
    oss << "hooks=" << g_hookCount.load(std::memory_order_relaxed)
        << " main=" << (g_mainHooksInstalled.load(std::memory_order_relaxed) ? 1 : 0)
        << " screen=" << g_lastScreenW.load(std::memory_order_relaxed) << "x" << g_lastScreenH.load(std::memory_order_relaxed)
        << " ref=" << g_lastFittedW.load(std::memory_order_relaxed) << "x" << g_lastFittedH.load(std::memory_order_relaxed)
        << " aspect=" << config::g.aspectMode.load(std::memory_order_relaxed)
        << " fov=" << config::g.fovX100.load(std::memory_order_relaxed)
        << " fps=" << config::g.targetFps.load(std::memory_order_relaxed)
        << " touch=" << config::g.touchMode.load(std::memory_order_relaxed)
        << " scale=" << config::ResScaleValue()
        << " up=" << config::g.upscalerMode.load(std::memory_order_relaxed)
        << " ff=" << PfFinalFilterMode()
        << " ffHook=" << (origEclipseFinalBlitExecute ? 1 : 0)
        << " ffPass=" << (origEclipseFinalBlitExecutePass ? 1 : 0)
        << " turbo=" << config::g.turboMode.load(std::memory_order_relaxed);
    return oss.str();
}

std::string GameStats() {
    std::lock_guard<std::mutex> lk(g_stateMutex);
    return g_cachedStats;
}

std::string Achievements() {
    std::lock_guard<std::mutex> lk(g_stateMutex);
    return g_cachedAchievements;
}

} // namespace hooks
