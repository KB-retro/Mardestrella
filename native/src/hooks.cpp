#include "And64InlineHook.hpp"
#include "config.hpp"
#include "il2cpp_api.hpp"

#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <signal.h>
#include <ucontext.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <pthread.h>
#include <sstream>
#include <string>
#include <unordered_map>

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
}

namespace {

constexpr float kGameW = 640.0f;
constexpr float kGameH = 360.0f;
constexpr float kGameAspect = kGameW / kGameH;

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
struct sigaction g_prevSigSegv{};
struct sigaction g_prevSigBus{};
struct sigaction g_prevSigIll{};
struct sigaction g_prevSigAbrt{};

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
        SafeAppendStr(buf, sizeof(buf), pos, "[native] Mardestrella v1.0.9 signal=");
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

    auto installOne = [&](int sig, struct sigaction* saved) {
        struct sigaction prev{};
        if (sigaction(sig, &sa, &prev) == 0 && prev.sa_sigaction != CrashSignalHandler && saved) {
            *saved = prev;
        }
    };
    installOne(SIGSEGV, &g_prevSigSegv);
    installOne(SIGBUS, &g_prevSigBus);
    installOne(SIGILL, &g_prevSigIll);
    installOne(SIGABRT, &g_prevSigAbrt);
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

// Resolved URP methods (no extra hooks needed — invoked on UnityMain)
void* (*fnGraphicsGetCurrentRP)(const void* method) = nullptr;
il2cpp::Class* g_clsUrpAsset = nullptr;
void (*fnUrpSetRenderScale)(void* self, float scale, const void* method) = nullptr;
void (*fnUrpSetUpscaleMethod)(void* self, int upscaleMethod, const void* method) = nullptr;
void (*fnUrpSetMsaa)(void* self, int count, const void* method) = nullptr;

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

std::size_t g_offCamResStretch = 0;
bool g_hasCamResStretch = false;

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
void (*fnTouchHideUI)(void* self, const void* method) = nullptr;
void (*fnTouchShowUI)(void* self, const void* method) = nullptr;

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
    if (gen == g_appliedGenFps && (!fnAppGetTargetFps || fnAppGetTargetFps() == fps)) return;
    g_appliedGenFps = gen;
    fnAppSetTargetFps(fps);
    LOGI("Applied targetFrameRate=%d", fps);
}

void ApplyUrpSettingsIfNeeded() {
    if (!fnGraphicsGetCurrentRP || !g_clsUrpAsset) return;
    const uint32_t gen = config::g.generation.load(std::memory_order_acquire);
    if (gen == g_appliedGenUrp) return;

    void* rp = fnGraphicsGetCurrentRP(nullptr);
    if (!IsUnityObjectAlive(rp) || !il2cpp::IsInstanceOf(rp, g_clsUrpAsset)) return;

    g_appliedGenUrp = gen;
    if (fnUrpSetRenderScale) {
        fnUrpSetRenderScale(rp, 1.0f, nullptr);
    }

    const int upMode = config::g.upscalerMode.load(std::memory_order_relaxed);
    int upscaleMethod = 2; // PixelAA (default)
    switch (upMode) {
        case 1: upscaleMethod = 0; break; // Point
        case 2: upscaleMethod = 1; break; // Bilinear
        default: upscaleMethod = 2; break; // PixelAA
    }
    if (fnUrpSetUpscaleMethod) {
        fnUrpSetUpscaleMethod(rp, upscaleMethod, nullptr);
    }
    if (fnUrpSetMsaa) {
        fnUrpSetMsaa(rp, 1, nullptr);
    }
    LOGI("Applied URP settings: scale=1.00 upscale=%d msaa=1 (mode=%d)", upscaleMethod, upMode);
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
    if (IsUnityObjectAlive(cam) && fnCameraIsOrtho && fnCameraSetOrthoSize && fnCameraIsOrtho(cam)) {
        const float targetOrtho = (kGameH / config::ZoomFactor()) / 48.0f;
        fnCameraSetOrthoSize(cam, targetOrtho);
    }
}

void InstallRemainingHooksOnMainThread();

// SaveManager / TitleSequenceManager / TitleScreen bridge (Save, Load, Quick-Load)
std::atomic<void*> g_saveManager{nullptr};
std::atomic<void*> g_titleSeqMgr{nullptr};
std::atomic<bool> g_saveDataReady{false};
std::atomic<int> g_titleReadyFrames{0};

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

void HookSaveMgrOnInitDone(void* self, const void* method) {
    if (self) g_saveManager.store(self, std::memory_order_relaxed);
    origSaveMgrOnInitDone(self, method);
    g_saveDataReady.store(true, std::memory_order_release);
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

void HookTitleSeqOnTitleLoaded(void* self, const void* method) {
    if (self) {
        g_titleSeqMgr.store(self, std::memory_order_relaxed);
        g_titleReadyFrames.store(1, std::memory_order_release);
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
        g_titleReadyFrames.store(0, std::memory_order_release);
    }
    origTitleSeqOnDestroy(self, method);
}

void TriggerLoadSlot(int req) {
    void* sm = g_saveManager.load(std::memory_order_relaxed);
    void* tsm = g_titleSeqMgr.load(std::memory_order_relaxed);
    if (IsUnityObjectAlive(sm) && fnTitleSeqContinueSaveFile) {
        void* slot = nullptr;
        if (req >= 1 && fnSaveMgrGetSlot) {
            slot = fnSaveMgrGetSlot(sm, req - 1, nullptr);
        }
        if (!slot && fnSaveMgrGetMostRecent) {
            slot = fnSaveMgrGetMostRecent(sm, 1, nullptr);
        }
        if (slot) {
            LOGI("Triggering ContinueSaveFile for req=%d", req);
            fnTitleSeqContinueSaveFile(slot, nullptr);
            jni_bridge::ShowGameToast("Cargando partida…");
            return;
        }
    }
    if (req == 0 && IsUnityObjectAlive(tsm) && fnTitleSeqOnContinue) {
        LOGI("Fallback to TitleSequenceManager.OnContinueSelected");
        fnTitleSeqOnContinue(tsm, nullptr);
        jni_bridge::ShowGameToast("Cargando partida…");
        return;
    }
    jni_bridge::ShowGameToast("No se encontraron partidas guardadas.");
}

void HookTitleScreenUpdate(void* self, const void* method) {
    origTitleScreenUpdate(self, method);
    const int pending = config::g.pendingQuickLoad.load(std::memory_order_acquire);
    if (pending < 0 || !g_saveDataReady.load(std::memory_order_acquire)) return;
    const int frames = g_titleReadyFrames.fetch_add(1, std::memory_order_relaxed);
    if (frames < 15) return;
    const int req = config::g.pendingQuickLoad.exchange(-1, std::memory_order_acq_rel);
    if (req >= 0) {
        TriggerLoadSlot(req);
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
            if (saveReq < 0) {
                if (fnSaveMgrAutoSave) ok = fnSaveMgrAutoSave(sm, nullptr) != 0;
                if (!ok && fnSaveMgrSaveLoaded) ok = fnSaveMgrSaveLoaded(sm, nullptr) != 0;
            } else if (fnSaveMgrSaveToSlot) {
                void* res = fnSaveMgrSaveToSlot(sm, saveReq, nullptr);
                ok = (res != nullptr);
            }
            jni_bridge::ShowGameToast(ok ? "Partida guardada correctamente." : "No se pudo guardar en este momento.");
            LOGI("QuickSave req=%d ok=%d", saveReq, ok ? 1 : 0);
        }
    }

    const int loadReq = config::g.pendingInGameLoadSlot.exchange(-1, std::memory_order_acq_rel);
    if (loadReq >= 0) {
        void* sm = g_saveManager.load(std::memory_order_relaxed);
        if (!IsUnityObjectAlive(sm) || !fnTitleSeqContinueSaveFile) {
            jni_bridge::ShowGameToast("No se pudo acceder a las partidas guardadas.");
        } else {
            void* slot = nullptr;
            if (loadReq == 0) {
                if (fnSaveMgrGetMostRecent) slot = fnSaveMgrGetMostRecent(sm, 1, nullptr);
            } else if (fnSaveMgrGetSlot) {
                slot = fnSaveMgrGetSlot(sm, loadReq - 1, nullptr);
            }
            if (slot != nullptr) {
                fnTitleSeqContinueSaveFile(slot, nullptr);
                jni_bridge::ShowGameToast("Cargando partida…");
                LOGI("InGameLoad req=%d triggered", loadReq);
            } else {
                jni_bridge::ShowGameToast("Esta ranura está vacía.");
            }
        }
    }
}

void HookMobileLateUpdate(void* self, const void* method) {
    if (!g_mainHooksInstalled.exchange(true)) {
        InstallRemainingHooksOnMainThread();
    }
    ApplyFpsIfNeeded();
    ApplyUrpSettingsIfNeeded();
    ProcessSaveLoadRequests();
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
    if (gamePpc != nullptr && ppc != gamePpc) return;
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

Vec2Int HookPpcOffscreenRTSize(void* self, const void* method) {
    FitPixelPerfectCamera(self);
    return origPpcOffscreenRTSize(self, method);
}

void HookPpcUpdateCamera(void* self, const void* method) {
    FitPixelPerfectCamera(self);
    origPpcUpdateCamera(self, method);
}

void HookSosDoThing(void* self, const void* method) {
    if (self && g_hasSosStretch) {
        FieldAt<uint8_t>(self, g_offSosStretch) = config::g.pixelStretch.load(std::memory_order_relaxed) ? 1 : 0;
    }
    origSosDoThing(self, method);
}

void HookCamResDoThing(void* self, const void* method) {
    if (self && g_hasCamResStretch) {
        FieldAt<uint8_t>(self, g_offCamResStretch) = config::g.pixelStretch.load(std::memory_order_relaxed) ? 1 : 0;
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

void ApplyTouchMode(void* self, bool forceApply) {
    if (!self) return;
    const int mode = config::g.touchMode.load(std::memory_order_relaxed);
    if (mode == 2) {
        if (g_hasTouchLockedHidden) FieldAt<uint8_t>(self, g_offTouchLockedHidden) = 1;
        if (fnTouchHideUI && forceApply) fnTouchHideUI(self, nullptr);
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
        if (self && g_hasTouchLockedHidden) FieldAt<uint8_t>(self, g_offTouchLockedHidden) = 1;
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

    // 3. PixelPerfectCamera
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "PixelPerfectCamera")) {
        bool okX = il2cpp::FindFieldOffset(cls, "m_RefResolutionX", g_offPpcRefX);
        bool okY = il2cpp::FindFieldOffset(cls, "m_RefResolutionY", g_offPpcRefY);
        g_hasPpcStretch = il2cpp::FindFieldOffset(cls, "m_StretchFill", g_offPpcStretch);
        g_hasPpcFields = okX && okY;
        HookFn(il2cpp::FindMethodPtr(cls, "get_offscreenRTSize", 0), HookPpcOffscreenRTSize, &origPpcOffscreenRTSize, "PixelPerfectCamera.get_offscreenRTSize");
        HookFn(il2cpp::FindMethodPtr(cls, "UpdateCameraProperties", 0), HookPpcUpdateCamera, &origPpcUpdateCamera, "PixelPerfectCamera.UpdateCameraProperties");
    }

    // 4. SosPixelPerfectCamera & CameraResolutionController (optional)
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "SosPixelPerfectCamera")) {
        g_hasSosStretch = il2cpp::FindFieldOffset(cls, "stretchFill", g_offSosStretch);
        HookFn(il2cpp::FindMethodPtr(cls, "DoThing", 0), HookSosDoThing, &origSosDoThing, "SosPixelPerfectCamera.DoThing");
    }
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "CameraResolutionController")) {
        g_hasCamResStretch = il2cpp::FindFieldOffset(cls, "stretchFill", g_offCamResStretch);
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

    // 8. InGameTouchUI (handheld control toggle)
    if (auto* cls = il2cpp::FindClass("", "InGameTouchUI")) {
        g_hasTouchLockedHidden = il2cpp::FindFieldOffset(cls, "<isLockedHidden>k__BackingField", g_offTouchLockedHidden);
        fnTouchHideUI = reinterpret_cast<decltype(fnTouchHideUI)>(il2cpp::FindMethodPtr(cls, "HideUI", 0));
        fnTouchShowUI = reinterpret_cast<decltype(fnTouchShowUI)>(il2cpp::FindMethodPtr(cls, "ShowUI", 0));
        HookFn(reinterpret_cast<void*>(fnTouchShowUI), HookTouchShowUI, &origTouchShowUI, "InGameTouchUI.ShowUI");
        HookFn(il2cpp::FindMethodPtr(cls, "Update", 0), HookTouchUpdate, &origTouchUpdate, "InGameTouchUI.Update");
        HookFn(il2cpp::FindMethodPtr(cls, "OnControllerChanged", 2), HookTouchOnCtrlChanged, &origTouchOnCtrlChanged, "InGameTouchUI.OnControllerChanged");
    }

    // 9. Resolve URP pipeline methods for native RenderScale / UpscaleMethod / MSAA
    if (auto* clsGs = il2cpp::FindClass("UnityEngine.Rendering", "GraphicsSettings")) {
        fnGraphicsGetCurrentRP = reinterpret_cast<decltype(fnGraphicsGetCurrentRP)>(
            il2cpp::FindMethodPtr(clsGs, "get_currentRenderPipeline", 0));
    }
    g_clsUrpAsset = il2cpp::FindClass("UnityEngine.Rendering.Universal", "UniversalRenderPipelineAsset");
    if (g_clsUrpAsset) {
        fnUrpSetRenderScale = reinterpret_cast<decltype(fnUrpSetRenderScale)>(
            il2cpp::FindMethodPtr(g_clsUrpAsset, "set_renderScale", 1));
        fnUrpSetUpscaleMethod = reinterpret_cast<decltype(fnUrpSetUpscaleMethod)>(
            il2cpp::FindMethodPtr(g_clsUrpAsset, "set_upscaleMethod", 1));
        fnUrpSetMsaa = reinterpret_cast<decltype(fnUrpSetMsaa)>(
            il2cpp::FindMethodPtr(g_clsUrpAsset, "set_msaaSampleCount", 1));
        LOGI("Resolved URP asset methods: rp=%p scale=%p upscale=%p msaa=%p",
             reinterpret_cast<void*>(fnGraphicsGetCurrentRP),
             reinterpret_cast<void*>(fnUrpSetRenderScale),
             reinterpret_cast<void*>(fnUrpSetUpscaleMethod),
             reinterpret_cast<void*>(fnUrpSetMsaa));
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
        HookFn(il2cpp::FindMethodPtr(cls, "Update", 0), HookTitleScreenUpdate, &origTitleScreenUpdate, "TitleScreen.Update");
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
        << " up=" << config::g.upscalerMode.load(std::memory_order_relaxed);
    return oss.str();
}

} // namespace hooks
