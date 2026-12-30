#include "And64InlineHook.hpp"
#include "config.hpp"
#include "il2cpp_api.hpp"

#include <android/log.h>
#include <dlfcn.h>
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

namespace {

constexpr float kGameW = 640.0f;
constexpr float kGameH = 360.0f;
constexpr float kGameAspect = kGameW / kGameH;
constexpr const char* kPlainColorSprite = "ui-white-square";

std::atomic<bool> g_threadStarted{false};
std::atomic<bool> g_hooksInstalled{false};
std::atomic<int> g_hookCount{0};
std::atomic<int> g_lastScreenW{0};
std::atomic<int> g_lastScreenH{0};
std::atomic<int> g_lastFittedW{640};
std::atomic<int> g_lastFittedH{360};
std::mutex g_stateMutex;

// Resolved Unity icalls
int (*fnScreenGetWidth)() = nullptr;
int (*fnScreenGetHeight)() = nullptr;
void (*fnScreenGetSafeAreaInjected)(Rect* out) = nullptr;
bool (*fnCameraIsOrtho)(void* cam) = nullptr;
float (*fnCameraGetOrthoSize)(void* cam) = nullptr;
void (*fnCameraSetOrthoSize)(void* cam, float value) = nullptr;
void (*fnAppSetTargetFps)(int fps) = nullptr;
il2cpp::String* (*fnObjectGetName)(void* obj) = nullptr;
void* (*fnComponentGetTransform)(void* comp) = nullptr;
void (*fnTransformSetLocalScaleInjected)(void* tf, const Vec3* scale) = nullptr;
void (*fnRectTransformGetRectInjected)(void* rt, Rect* out) = nullptr;
void (*fnRectTransformGetSizeDeltaInjected)(void* rt, Vec2* out) = nullptr;
void (*fnRectTransformSetSizeDeltaInjected)(void* rt, const Vec2* size) = nullptr;

// Resolved IL2CPP classes & field offsets
il2cpp::Class* g_clsImage = nullptr;
std::size_t g_offImageSprite = 0;

il2cpp::Class* g_clsCutsceneBars = nullptr;

std::size_t g_offPpcRefX = 0;
std::size_t g_offPpcRefY = 0;
std::size_t g_offPpcCam = 0;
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
int (*origScreenGetWidth)() = nullptr;
void (*origScreenGetSafeAreaInjected)(Rect* out) = nullptr;
void (*origCameraSetOrthoSize)(void* cam, float val) = nullptr;
void (*origAppSetTargetFps)(int fps) = nullptr;

float (*origMobileMinAspect)(void* self, const void* method) = nullptr;
float (*origMobileMaxAspect)(void* self, const void* method) = nullptr;
Vec2Int (*origCalcFittedRes)(Vec2Int refRes, Vec2 maxAR, Vec2 minAR, const void* method) = nullptr;
void (*origMobileLateUpdate)(void* self, const void* method) = nullptr;

float (*origResCtrlMinAspect)(void* self, const void* method) = nullptr;
float (*origResCtrlMaxAspect)(void* self, const void* method) = nullptr;
void (*origResCtrlProcess)(void* self, const void* method) = nullptr;

Vec2Int (*origPpcOffscreenRTSize)(void* self, const void* method) = nullptr;
void (*origPpcUpdateCamera)(void* self, const void* method) = nullptr;
void (*origSosDoThing)(void* self, const void* method) = nullptr;
void (*origCamResDoThing)(void* self, const void* method) = nullptr;

void (*origUiApplyLetterbox)(void* self, Vec2Int res, const void* method) = nullptr;
Rect (*origGraphicGetPixelAdjustedRect)(void* self, const void* method) = nullptr;
void (*origViewPlayIn)(void* self, const void* method) = nullptr;
void (*origSafeAreaApply)(void* self, Rect safeArea, const void* method) = nullptr;

void (*origTouchShowUI)(void* self, const void* method) = nullptr;
void (*origTouchUpdate)(void* self, const void* method) = nullptr;
void (*origTouchOnCtrlChanged)(void* self, void* player, void* controller, const void* method) = nullptr;

template <typename T>
inline T& FieldAt(void* obj, std::size_t off) {
    return *reinterpret_cast<T*>(static_cast<uint8_t*>(obj) + off);
}

inline int RoundToEven(float v) {
    return std::max(2, static_cast<int>(std::lround(v / 2.0f)) * 2);
}

inline Vec2Int CurrentScreen() {
    int w = fnScreenGetWidth ? (origScreenGetWidth ? origScreenGetWidth() : fnScreenGetWidth()) : 0;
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
        default:
            return (screen.y > 0) ? (static_cast<float>(screen.x) / static_cast<float>(screen.y)) : kGameAspect;
    }
}

inline Vec2Int ComputeFittedSize(Vec2Int screen) {
    const float aspect = TargetAspect(screen);
    const float mult = config::FovMultiplier();
    Vec2Int out;
    if (aspect >= kGameAspect) {
        const int h = RoundToEven(kGameH * mult);
        out = {RoundToEven(static_cast<float>(h) * aspect), h};
    } else {
        const int w = RoundToEven(kGameW * mult);
        out = {w, RoundToEven(static_cast<float>(w) / aspect)};
    }
    g_lastFittedW.store(out.x, std::memory_order_relaxed);
    g_lastFittedH.store(out.y, std::memory_order_relaxed);
    return out;
}

inline Vec2 VisibleLayouts(Vec2Int screen) {
    if (!screen.IsValid()) return {1.0f, 1.0f};
    const float aspect = TargetAspect(screen);
    if (aspect >= kGameAspect) {
        return {(kGameH * aspect) / kGameW, 1.0f};
    }
    return {1.0f, (kGameW / aspect) / kGameH};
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

// Tracked per-camera ortho size
struct OrthoState {
    float base = 0.0f;
    float scale = 1.0f;
    float applied = 0.0f;
};
struct PpcState {
    Vec2Int base{0, 0};
    Vec2Int applied{0, 0};
};
std::unordered_map<void*, OrthoState> g_orthoStates;
std::unordered_map<void*, PpcState> g_ppcStates;
uint32_t g_appliedGenMobile = 0;
uint32_t g_appliedGenRes = 0;
uint32_t g_appliedGenFps = 0xFFFFFFFFu;
uint32_t g_appliedGenTouch = 0;

void ApplyFpsIfNeeded() {
    const uint32_t gen = config::g.generation.load(std::memory_order_acquire);
    if (gen == g_appliedGenFps) return;
    g_appliedGenFps = gen;
    const int fps = config::g.targetFps.load(std::memory_order_relaxed);
    if (origAppSetTargetFps) {
        origAppSetTargetFps(fps);
    } else if (fnAppSetTargetFps) {
        fnAppSetTargetFps(fps);
    }
    LOGI("Applied targetFrameRate=%d", fps);
}

void ScaleCameraOrtho(void* cam, float scale) {
    if (!cam || !fnCameraIsOrtho || !fnCameraGetOrthoSize || !origCameraSetOrthoSize) return;
    if (!fnCameraIsOrtho(cam)) return;
    std::lock_guard<std::mutex> lock(g_stateMutex);
    OrthoState& st = g_orthoStates[cam];
    const float current = fnCameraGetOrthoSize(cam);
    if (st.base == 0.0f || std::fabs(current - st.applied) > 0.0005f) {
        st.base = current;
    }
    st.scale = scale;
    st.applied = st.base * scale;
    if (std::fabs(st.applied - current) > 0.0005f) {
        origCameraSetOrthoSize(cam, st.applied);
    }
}

void HookCameraSetOrthoSize(void* cam, float value) {
    if (cam) {
        std::lock_guard<std::mutex> lock(g_stateMutex);
        auto it = g_orthoStates.find(cam);
        if (it != g_orthoStates.end()) {
            it->second.base = value;
            it->second.applied = value * it->second.scale;
            value = it->second.applied;
        }
    }
    origCameraSetOrthoSize(cam, value);
}

void HookAppSetTargetFps(int /*fps*/) {
    origAppSetTargetFps(config::g.targetFps.load(std::memory_order_relaxed));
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

float HookMobileMinAspect(void*, const void*) { return 0.5f; }
float HookMobileMaxAspect(void*, const void*) { return 4.0f; }
float HookResCtrlMinAspect(void*, const void*) { return 0.5f; }
float HookResCtrlMaxAspect(void*, const void*) { return 4.0f; }

Vec2Int HookCalcFittedRes(Vec2Int refRes, Vec2 maxAR, Vec2 minAR, const void* method) {
    const Vec2Int sc = CurrentScreen();
    if (sc.IsValid()) {
        return ComputeFittedSize(sc);
    }
    return origCalcFittedRes(refRes, maxAR, minAR, method);
}

void HookMobileLateUpdate(void* self, const void* method) {
    ApplyFpsIfNeeded();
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
    const Vec2Int sc = CurrentScreen();
    if (!sc.IsValid()) return;
    const Vec2Int fitted = ComputeFittedSize(sc);
    int32_t& refX = FieldAt<int32_t>(ppc, g_offPpcRefX);
    int32_t& refY = FieldAt<int32_t>(ppc, g_offPpcRefY);
    Vec2Int cur{refX, refY};

    {
        std::lock_guard<std::mutex> lock(g_stateMutex);
        PpcState& st = g_ppcStates[ppc];
        if (!(cur == st.applied)) {
            st.base = cur;
        }
        if (st.base.IsValid()) {
            st.applied = fitted;
        }
    }

    if (refX != fitted.x || refY != fitted.y) {
        refX = fitted.x;
        refY = fitted.y;
    }

    if (g_offPpcCam) {
        void* cam = FieldAt<void*>(ppc, g_offPpcCam);
        if (cam) {
            ScaleCameraOrtho(cam, static_cast<float>(fitted.y) / kGameH);
        }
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
        // Auto mode or matching aspect: pass screen-fitted size to avoid black bars
        if (sc.IsValid()) {
            const Vec2Int fitted = ComputeFittedSize(sc);
            origUiApplyLetterbox(self, fitted, method);
            return;
        }
    }
    origUiApplyLetterbox(self, res, method);
}

Rect HookGraphicGetPixelAdjustedRect(void* self, const void* method) {
    Rect r = origGraphicGetPixelAdjustedRect(self, method);
    if (!self || !g_clsImage || !fnObjectGetName) return r;
    constexpr float kTol = 1.0f;
    if (r.width <= kGameW - kTol || r.height <= kGameH - kTol) return r;
    if (!il2cpp::IsInstanceOf(self, g_clsImage)) return r;

    void* sprite = FieldAt<void*>(self, g_offImageSprite);
    if (sprite) {
        const std::string name = il2cpp::StringToUtf8(fnObjectGetName(sprite));
        if (name != kPlainColorSprite) return r;
    }

    const Vec2Int sc = CurrentScreen();
    if (!sc.IsValid()) return r;
    const Vec2 layouts = VisibleLayouts(sc);
    const float side = kGameW * (layouts.x - 1.0f) * 0.5f;
    const float top = kGameH * (layouts.y - 1.0f) * 0.5f;
    return {r.x - side, r.y - top, r.width + 2.0f * side, r.height + 2.0f * top};
}

void HookViewPlayIn(void* self, const void* method) {
    origViewPlayIn(self, method);
    if (!self || !g_clsCutsceneBars || !fnComponentGetTransform || !fnTransformSetLocalScaleInjected) return;
    if (!il2cpp::IsInstanceOf(self, g_clsCutsceneBars)) return;

    void* tf = fnComponentGetTransform(self);
    if (!tf) return;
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

void ResolveUnityIcalls() {
    auto icall = [](const char* n) -> void* { return il2cpp::g.resolve_icall(n); };
    fnScreenGetWidth = reinterpret_cast<decltype(fnScreenGetWidth)>(icall("UnityEngine.Screen::get_width"));
    fnScreenGetHeight = reinterpret_cast<decltype(fnScreenGetHeight)>(icall("UnityEngine.Screen::get_height"));
    fnScreenGetSafeAreaInjected = reinterpret_cast<decltype(fnScreenGetSafeAreaInjected)>(icall("UnityEngine.Screen::get_safeArea_Injected"));
    fnCameraIsOrtho = reinterpret_cast<decltype(fnCameraIsOrtho)>(icall("UnityEngine.Camera::get_orthographic"));
    fnCameraGetOrthoSize = reinterpret_cast<decltype(fnCameraGetOrthoSize)>(icall("UnityEngine.Camera::get_orthographicSize"));
    fnCameraSetOrthoSize = reinterpret_cast<decltype(fnCameraSetOrthoSize)>(icall("UnityEngine.Camera::set_orthographicSize"));
    fnAppSetTargetFps = reinterpret_cast<decltype(fnAppSetTargetFps)>(icall("UnityEngine.Application::set_targetFrameRate"));
    fnObjectGetName = reinterpret_cast<decltype(fnObjectGetName)>(icall("UnityEngine.Object::GetName"));
    fnComponentGetTransform = reinterpret_cast<decltype(fnComponentGetTransform)>(icall("UnityEngine.Component::get_transform"));
    fnTransformSetLocalScaleInjected = reinterpret_cast<decltype(fnTransformSetLocalScaleInjected)>(icall("UnityEngine.Transform::set_localScale_Injected"));
    fnRectTransformGetRectInjected = reinterpret_cast<decltype(fnRectTransformGetRectInjected)>(icall("UnityEngine.RectTransform::get_rect_Injected"));
    fnRectTransformGetSizeDeltaInjected = reinterpret_cast<decltype(fnRectTransformGetSizeDeltaInjected)>(icall("UnityEngine.RectTransform::get_sizeDelta_Injected"));
    fnRectTransformSetSizeDeltaInjected = reinterpret_cast<decltype(fnRectTransformSetSizeDeltaInjected)>(icall("UnityEngine.RectTransform::set_sizeDelta_Injected"));
}

void InstallAllGameHooks() {
    if (g_hooksInstalled.exchange(true)) return;
    LOGI("Installing Mardestrella IL2CPP hooks...");

    // Unity icall hooks
    HookFn(reinterpret_cast<void*>(fnCameraSetOrthoSize), HookCameraSetOrthoSize, &origCameraSetOrthoSize, "Camera.set_orthographicSize");
    HookFn(reinterpret_cast<void*>(fnAppSetTargetFps), HookAppSetTargetFps, &origAppSetTargetFps, "Application.set_targetFrameRate");
    HookFn(reinterpret_cast<void*>(fnScreenGetSafeAreaInjected), HookScreenGetSafeAreaInjected, &origScreenGetSafeAreaInjected, "Screen.get_safeArea_Injected");

    // 1. MobileResolutionManager (Playdigious)
    if (auto* cls = il2cpp::FindClass("", "MobileResolutionManager")) {
        g_hasMobilePrevRes = il2cpp::FindFieldOffset(cls, "prevScreenResolution", g_offMobilePrevRes);
        g_hasMobileMinAR = il2cpp::FindFieldOffset(cls, "minReferenceAspectRatio", g_offMobileMinAR);
        g_hasMobileMaxAR = il2cpp::FindFieldOffset(cls, "maxReferenceAspectRatio", g_offMobileMaxAR);
        HookFn(il2cpp::FindMethodPtr(cls, "get_minAspect", 0), HookMobileMinAspect, &origMobileMinAspect, "MobileResolutionManager.get_minAspect");
        HookFn(il2cpp::FindMethodPtr(cls, "get_maxAspect", 0), HookMobileMaxAspect, &origMobileMaxAspect, "MobileResolutionManager.get_maxAspect");
        HookFn(il2cpp::FindMethodPtr(cls, "CalculateAspectFittedResolution", 3), HookCalcFittedRes, &origCalcFittedRes, "MobileResolutionManager.CalculateAspectFittedResolution");
        HookFn(il2cpp::FindMethodPtr(cls, "LateUpdate", 0), HookMobileLateUpdate, &origMobileLateUpdate, "MobileResolutionManager.LateUpdate");
    }

    // 2. ResolutionController
    if (auto* cls = il2cpp::FindClass("", "ResolutionController")) {
        g_hasResCtrlDirty = il2cpp::FindFieldOffset(cls, "dirty", g_offResCtrlDirty);
        g_hasResCtrlMinAR = il2cpp::FindFieldOffset(cls, "minReferenceAspectRatio", g_offResCtrlMinAR);
        g_hasResCtrlMaxAR = il2cpp::FindFieldOffset(cls, "maxReferenceAspectRatio", g_offResCtrlMaxAR);
        HookFn(il2cpp::FindMethodPtr(cls, "get_minAspect", 0), HookResCtrlMinAspect, &origResCtrlMinAspect, "ResolutionController.get_minAspect");
        HookFn(il2cpp::FindMethodPtr(cls, "get_maxAspect", 0), HookResCtrlMaxAspect, &origResCtrlMaxAspect, "ResolutionController.get_maxAspect");
        HookFn(il2cpp::FindMethodPtr(cls, "Process", 0), HookResCtrlProcess, &origResCtrlProcess, "ResolutionController.Process");
    }

    // 3. PixelPerfectCamera
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "PixelPerfectCamera")) {
        bool okX = il2cpp::FindFieldOffset(cls, "m_RefResolutionX", g_offPpcRefX);
        bool okY = il2cpp::FindFieldOffset(cls, "m_RefResolutionY", g_offPpcRefY);
        bool okC = il2cpp::FindFieldOffset(cls, "m_Camera", g_offPpcCam);
        g_hasPpcFields = okX && okY && okC;
        HookFn(il2cpp::FindMethodPtr(cls, "get_offscreenRTSize", 0), HookPpcOffscreenRTSize, &origPpcOffscreenRTSize, "PixelPerfectCamera.get_offscreenRTSize");
        HookFn(il2cpp::FindMethodPtr(cls, "UpdateCameraProperties", 0), HookPpcUpdateCamera, &origPpcUpdateCamera, "PixelPerfectCamera.UpdateCameraProperties");
    }

    // 4. SosPixelPerfectCamera & CameraResolutionController
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "SosPixelPerfectCamera")) {
        g_hasSosStretch = il2cpp::FindFieldOffset(cls, "stretchFill", g_offSosStretch);
        HookFn(il2cpp::FindMethodPtr(cls, "DoThing", 0), HookSosDoThing, &origSosDoThing, "SosPixelPerfectCamera.DoThing");
    }
    if (auto* cls = il2cpp::FindClass("UnityEngine.Experimental.Rendering.Universal", "CameraResolutionController")) {
        g_hasCamResStretch = il2cpp::FindFieldOffset(cls, "stretchFill", g_offCamResStretch);
        HookFn(il2cpp::FindMethodPtr(cls, "DoThing", 0), HookCamResDoThing, &origCamResDoThing, "CameraResolutionController.DoThing");
    }

    // 5. UIResolutionController & Graphic fullscreen fade expansion
    if (auto* cls = il2cpp::FindClass("", "UIResolutionController")) {
        HookFn(il2cpp::FindMethodPtr(cls, "ApplyLetterboxing", 1), HookUiApplyLetterbox, &origUiApplyLetterbox, "UIResolutionController.ApplyLetterboxing");
    }
    g_clsImage = il2cpp::FindClass("UnityEngine.UI", "Image");
    if (g_clsImage && il2cpp::FindFieldOffset(g_clsImage, "m_Sprite", g_offImageSprite)) {
        if (auto* cls = il2cpp::FindClass("UnityEngine.UI", "Graphic")) {
            HookFn(il2cpp::FindMethodPtr(cls, "GetPixelAdjustedRect", 0), HookGraphicGetPixelAdjustedRect, &origGraphicGetPixelAdjustedRect, "Graphic.GetPixelAdjustedRect");
        }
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

    // Target FPS is applied on the Unity main thread during the first LateUpdate/TouchUpdate frame
    // via g_appliedGenFps = 0xFFFFFFFFu.
    LOGI("Mardestrella hooks installed: %d total", g_hookCount.load());
}

void* InitThread(void*) {
    LOGI("Mardestrella init thread started");

    void* handle = nullptr;
    for (int i = 0; i < 600 && !handle; ++i) {
        handle = dlopen("libil2cpp.so", RTLD_NOLOAD);
        if (!handle) usleep(50000); // 50 ms
    }
    if (!handle) {
        LOGE("Timed out waiting for libil2cpp.so");
        return nullptr;
    }

    if (!il2cpp::Load(handle)) {
        LOGE("Failed to resolve il2cpp_* exports");
        return nullptr;
    }

    il2cpp::Domain* domain = nullptr;
    for (int i = 0; i < 600; ++i) {
        domain = il2cpp::g.domain_get();
        if (domain != nullptr) break;
        usleep(50000);
    }
    if (!domain) {
        LOGE("IL2CPP domain not initialized");
        return nullptr;
    }

    void* il2cppThread = il2cpp::g.thread_attach(domain);
    // Resolve icalls (retry briefly while Unity finishes registering internal calls)
    for (int i = 0; i < 200; ++i) {
        ResolveUnityIcalls();
        if (fnScreenGetWidth && fnScreenGetHeight && fnCameraSetOrthoSize && fnAppSetTargetFps) break;
        usleep(50000);
    }

    // Poll cleanly for Assembly-CSharp instead of hooking UnityEngine.Screen::get_width
    bool found = false;
    for (int i = 0; i < 600; ++i) {
        if (il2cpp::FindClass("", "MobileResolutionManager") != nullptr) {
            found = true;
            break;
        }
        usleep(100000); // 100 ms (up to 60s)
    }

    if (found) {
        InstallAllGameHooks();
    } else {
        LOGE("Timed out waiting for MobileResolutionManager class");
    }

    if (il2cppThread && il2cpp::g.thread_detach) {
        il2cpp::g.thread_detach(il2cppThread);
    }
    LOGI("Mardestrella init thread finished (found=%d)", found ? 1 : 0);
    return nullptr;
}

} // namespace

namespace hooks {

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
        << " installed=" << (g_hooksInstalled.load(std::memory_order_relaxed) ? 1 : 0)
        << " screen=" << g_lastScreenW.load(std::memory_order_relaxed) << "x" << g_lastScreenH.load(std::memory_order_relaxed)
        << " ref=" << g_lastFittedW.load(std::memory_order_relaxed) << "x" << g_lastFittedH.load(std::memory_order_relaxed)
        << " aspect=" << config::g.aspectMode.load(std::memory_order_relaxed)
        << " fov=" << config::g.fovX100.load(std::memory_order_relaxed)
        << " fps=" << config::g.targetFps.load(std::memory_order_relaxed)
        << " touch=" << config::g.touchMode.load(std::memory_order_relaxed);
    return oss.str();
}

} // namespace hooks
