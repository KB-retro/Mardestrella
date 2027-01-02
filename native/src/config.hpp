#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdlib>
#include <fstream>
#include <string>

namespace config {

struct ModConfig {
    // 0=Auto (screen), 1=4:3, 2=16:9, 3=16:10, 4=3:2, 5=1:1
    std::atomic<int> aspectMode{0};
    // Camera zoom percentage (75..125 => 0.75x..1.25x, 100 = native 360p height)
    std::atomic<int> fovX100{100};
    std::atomic<bool> hideCutsceneBars{true};
    std::atomic<bool> ignoreSafeArea{true};
    std::atomic<bool> pixelStretch{true};
    std::atomic<int> targetFps{60};
    std::atomic<int> gameFrames{0};   // fotogramas reales del juego (contador de FPS)
    // 0=Auto, 1=Siempre, 2=Desactivados
    std::atomic<int> touchMode{0};
    // Pixel-art visual filters & pixel-perfect final scaling mode
    std::atomic<int> visualFilter{0};   // 0..14
    std::atomic<bool> crtEnabled{false};
    std::atomic<bool> ditherEnabled{false};
    std::atomic<int> upscalerMode{0};   // 0=Pixel-AA (Retro AA), 1=Píxel Puro (Point), 2=Suave (Bilineal)
    std::atomic<int> sharpness{1};      // 0=Suave, 1=Media, 2=Alta (filter intensity)
    std::atomic<int> resScaleIdx{2};    // kept for JNI signature stability (URP renderScale forced to 1.0)
    std::atomic<int> pendingQuickLoad{-1};       // -1=none, 0=latest/auto, 1..9=slot 0..8
    std::atomic<int> pendingSaveSlot{-2};        // -2=none, -1=autosave/current, 0..8=target slot
    std::atomic<int> pendingInGameLoadSlot{-1};  // -1=none, 0=latest/auto, 1..9=slot 0..8
    // v1.0.10 extras: turbo & optional cheats
    std::atomic<int> turboMode{0};               // 0=1.0x, 1=1.5x, 2=2.0x, 3=3.0x
    std::atomic<int> damageMult{0};              // 0=1x, 1=2x, 2=4x, 3=9999
    std::atomic<int> xpMult{0};                  // 0=1x, 1=2x, 2=4x
    std::atomic<int> goldMult{0};                // 0=1x, 1=2x, 2=4x
    std::atomic<bool> godMode{false};
    std::atomic<bool> infiniteMp{false};
    std::atomic<bool> infiniteComboUlt{false};
    std::atomic<bool> pendingHealParty{false};
    std::atomic<int> pendingDifficulty{-1};      // -1=none, 0=Easy/Story, 1=Normal, 2=Hard, 3=DisableAllRelics
    // v1.0.12: native game options synced with Launcher & Quick Menu
    std::atomic<int> volMaster{100};             // 0..100
    std::atomic<int> volMusic{100};              // 0..100
    std::atomic<int> volSfx{100};                // 0..100
    std::atomic<int> volAmbience{100};           // 0..100
    std::atomic<int> brightness{100};            // 50..150 (100 = default)
    std::atomic<int> gameLang{0};                // 0=Auto/Keep, 1=ES(7), 2=EN(0)
    // v1.0.15: suppress native PauseManager when Quick Menu pauses/resumes UnityPlayer
    std::atomic<bool> quickMenuOpen{false};
    std::atomic<int64_t> quickMenuCloseTimeMs{0};
    // v1.0.16: GPU post-process tuning (ColorAdjustments/Bloom), Timed Hits assist, stick deadzone
    std::atomic<int> ppSaturation{0};        // -30..+45 (0 = original)
    std::atomic<int> ppContrast{0};          // -20..+30 (0 = original)
    std::atomic<int> ppBloomPct{100};        // 0..200 (100 = original)
    std::atomic<int> timedHitAssist{0};      // 0=Off, 1=Haptic cue, 2=Wide+50%+Haptic, 3=Auto 100%
    std::atomic<int> stickDeadzonePct{15};   // 5..30 (15 = default)
    std::atomic<uint32_t> tuningGen{1};
    std::atomic<uint32_t> gameOptsGen{1};
    std::atomic<uint32_t> generation{1};
};

inline ModConfig g{};
inline std::string g_iniPath;

inline float ZoomFactor() {
    return std::clamp(g.fovX100.load(std::memory_order_relaxed), 75, 125) / 100.0f;
}

inline float ResScaleValue() {
    return 1.0f;
}

inline float TurboScale() {
    switch (g.turboMode.load(std::memory_order_relaxed)) {
        case 1: return 1.5f;
        case 2: return 2.0f;
        case 3: return 3.0f;
        default: return 1.0f;
    }
}

inline std::string ErrorLogPath() {
    if (g_iniPath.empty()) return {};
    const auto slash = g_iniPath.find_last_of('/');
    if (slash == std::string::npos) return "mardestrella_last_error.txt";
    return g_iniPath.substr(0, slash + 1) + "mardestrella_last_error.txt";
}

inline std::string TraceLogPath() {
    if (g_iniPath.empty()) return {};
    const auto slash = g_iniPath.find_last_of('/');
    if (slash == std::string::npos) return "mardestrella_trace.txt";
    return g_iniPath.substr(0, slash + 1) + "mardestrella_trace.txt";
}

inline std::string SlotsCachePath() {
    if (g_iniPath.empty()) return {};
    const auto slash = g_iniPath.find_last_of('/');
    if (slash == std::string::npos) return "mardestrella_slots.txt";
    return g_iniPath.substr(0, slash + 1) + "mardestrella_slots.txt";
}

inline std::string AchievementsCachePath() {
    if (g_iniPath.empty()) return {};
    const auto slash = g_iniPath.find_last_of('/');
    if (slash == std::string::npos) return "mardestrella_achievements.txt";
    return g_iniPath.substr(0, slash + 1) + "mardestrella_achievements.txt";
}

inline void ApplyValues(int aspectMode, int fovX100, bool hideCutsceneBars,
                        bool ignoreSafeArea, bool pixelStretch, int targetFps, int touchMode,
                        int visualFilter, bool crtEnabled, bool ditherEnabled,
                        int upscalerMode, int sharpness, int resScaleIdx) {
    g.aspectMode.store(std::clamp(aspectMode, 0, 5), std::memory_order_relaxed);
    g.fovX100.store(std::clamp(fovX100, 75, 125), std::memory_order_relaxed);
    g.hideCutsceneBars.store(hideCutsceneBars, std::memory_order_relaxed);
    g.ignoreSafeArea.store(ignoreSafeArea, std::memory_order_relaxed);
    g.pixelStretch.store(pixelStretch, std::memory_order_relaxed);
    if (targetFps != 30 && targetFps != 60 && targetFps != 120) targetFps = 60;
    g.targetFps.store(targetFps, std::memory_order_relaxed);
    g.touchMode.store(std::clamp(touchMode, 0, 2), std::memory_order_relaxed);
    g.visualFilter.store(std::clamp(visualFilter, 0, 14), std::memory_order_relaxed);
    g.crtEnabled.store(crtEnabled, std::memory_order_relaxed);
    g.ditherEnabled.store(ditherEnabled, std::memory_order_relaxed);
    g.upscalerMode.store(std::clamp(upscalerMode, 0, 2), std::memory_order_relaxed);
    g.sharpness.store(std::clamp(sharpness, 0, 2), std::memory_order_relaxed);
    g.resScaleIdx.store(std::clamp(resScaleIdx, 0, 4), std::memory_order_relaxed);
    g.generation.fetch_add(1, std::memory_order_release);
}

inline void ApplyExtras(int turboMode, int damageMult, int xpMult, int goldMult,
                        bool godMode, bool infiniteMp, bool infiniteComboUlt) {
    g.turboMode.store(std::clamp(turboMode, 0, 3), std::memory_order_relaxed);
    g.damageMult.store(std::clamp(damageMult, 0, 3), std::memory_order_relaxed);
    g.xpMult.store(std::clamp(xpMult, 0, 2), std::memory_order_relaxed);
    g.goldMult.store(std::clamp(goldMult, 0, 2), std::memory_order_relaxed);
    g.godMode.store(godMode, std::memory_order_relaxed);
    g.infiniteMp.store(infiniteMp, std::memory_order_relaxed);
    g.infiniteComboUlt.store(infiniteComboUlt, std::memory_order_relaxed);
}

inline void ApplyGameOptions(int volMaster, int volMusic, int volSfx,
                             int volAmbience, int brightness, int gameLang) {
    g.volMaster.store(std::clamp(volMaster, 0, 100), std::memory_order_relaxed);
    g.volMusic.store(std::clamp(volMusic, 0, 100), std::memory_order_relaxed);
    g.volSfx.store(std::clamp(volSfx, 0, 100), std::memory_order_relaxed);
    g.volAmbience.store(std::clamp(volAmbience, 0, 100), std::memory_order_relaxed);
    g.brightness.store(std::clamp(brightness, 50, 150), std::memory_order_relaxed);
    g.gameLang.store(std::clamp(gameLang, 0, 2), std::memory_order_relaxed);
    g.gameOptsGen.fetch_add(1, std::memory_order_release);
}

inline void ApplyDisplayTuning(int sat, int contrast, int bloomPct,
                               int timedHitAssist, int stickDeadzonePct) {
    g.ppSaturation.store(std::clamp(sat, -30, 45), std::memory_order_relaxed);
    g.ppContrast.store(std::clamp(contrast, -20, 30), std::memory_order_relaxed);
    g.ppBloomPct.store(std::clamp(bloomPct, 0, 200), std::memory_order_relaxed);
    g.timedHitAssist.store(std::clamp(timedHitAssist, 0, 3), std::memory_order_relaxed);
    g.stickDeadzonePct.store(std::clamp(stickDeadzonePct, 5, 30), std::memory_order_relaxed);
    g.tuningGen.fetch_add(1, std::memory_order_release);
}

inline std::string Trim(std::string s) {
    const auto isSpace = [](unsigned char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n'; };
    while (!s.empty() && isSpace(static_cast<unsigned char>(s.front()))) s.erase(s.begin());
    while (!s.empty() && isSpace(static_cast<unsigned char>(s.back()))) s.pop_back();
    return s;
}

inline void LoadIni(const std::string& path) {
    g_iniPath = path;
    std::ifstream in(path);
    if (!in.is_open()) return;

    int aspectMode = g.aspectMode.load();
    int fovX100 = g.fovX100.load();
    bool hideBars = g.hideCutsceneBars.load();
    bool ignoreSafe = g.ignoreSafeArea.load();
    bool stretch = g.pixelStretch.load();
    int fps = g.targetFps.load();
    int touch = g.touchMode.load();
    int visualFilter = g.visualFilter.load();
    bool crtEnabled = g.crtEnabled.load();
    bool ditherEnabled = g.ditherEnabled.load();
    int upscalerMode = g.upscalerMode.load();
    int sharpness = g.sharpness.load();
    int resScaleIdx = g.resScaleIdx.load();

    int turboMode = g.turboMode.load();
    int damageMult = g.damageMult.load();
    int xpMult = g.xpMult.load();
    int goldMult = g.goldMult.load();
    bool godMode = g.godMode.load();
    bool infiniteMp = g.infiniteMp.load();
    bool infiniteComboUlt = g.infiniteComboUlt.load();

    int volMaster = g.volMaster.load();
    int volMusic = g.volMusic.load();
    int volSfx = g.volSfx.load();
    int volAmbience = g.volAmbience.load();
    int brightness = g.brightness.load();
    int gameLang = g.gameLang.load();

    int ppSat = g.ppSaturation.load();
    int ppCon = g.ppContrast.load();
    int ppBloom = g.ppBloomPct.load();
    int timedHit = g.timedHitAssist.load();
    int stickDz = g.stickDeadzonePct.load();

    std::string line;
    while (std::getline(in, line)) {
        line = Trim(line);
        if (line.empty() || line[0] == '#' || line[0] == ';' || line[0] == '[') continue;
        const auto eq = line.find('=');
        if (eq == std::string::npos) continue;
        const std::string k = Trim(line.substr(0, eq));
        const std::string v = Trim(line.substr(eq + 1));
        const int iv = std::atoi(v.c_str());
        const bool bv = (v == "1" || v == "true" || v == "True" || v == "TRUE");
        if (k == "aspectMode") aspectMode = iv;
        else if (k == "fovX100") fovX100 = iv;
        else if (k == "hideCutsceneBars") hideBars = bv;
        else if (k == "ignoreSafeArea") ignoreSafe = bv;
        else if (k == "pixelStretch") stretch = bv;
        else if (k == "targetFps") fps = iv;
        else if (k == "touchMode") touch = iv;
        else if (k == "visualFilter") visualFilter = iv;
        else if (k == "crtEnabled") crtEnabled = bv;
        else if (k == "ditherEnabled") ditherEnabled = bv;
        else if (k == "upscalerMode") upscalerMode = iv;
        else if (k == "sharpness") sharpness = iv;
        else if (k == "resScaleIdx") resScaleIdx = iv;
        else if (k == "turboMode") turboMode = iv;
        else if (k == "damageMult") damageMult = iv;
        else if (k == "xpMult") xpMult = iv;
        else if (k == "goldMult") goldMult = iv;
        else if (k == "godMode") godMode = bv;
        else if (k == "infiniteMp") infiniteMp = bv;
        else if (k == "infiniteComboUlt") infiniteComboUlt = bv;
        else if (k == "volMaster") volMaster = iv;
        else if (k == "volMusic") volMusic = iv;
        else if (k == "volSfx") volSfx = iv;
        else if (k == "volAmbience") volAmbience = iv;
        else if (k == "brightness") brightness = iv;
        else if (k == "gameLang") gameLang = iv;
        else if (k == "ppSaturation") ppSat = iv;
        else if (k == "ppContrast") ppCon = iv;
        else if (k == "ppBloomPct") ppBloom = iv;
        else if (k == "timedHitAssist") timedHit = iv;
        else if (k == "stickDeadzonePct") stickDz = iv;
        else if (k == "quickLoadSlot" && iv >= 0) {
            g.pendingQuickLoad.store(std::clamp(iv, 0, 9), std::memory_order_release);
        }
    }
    ApplyValues(aspectMode, fovX100, hideBars, ignoreSafe, stretch, fps, touch,
                visualFilter, crtEnabled, ditherEnabled, upscalerMode, sharpness, resScaleIdx);
    ApplyExtras(turboMode, damageMult, xpMult, goldMult, godMode, infiniteMp, infiniteComboUlt);
    ApplyGameOptions(volMaster, volMusic, volSfx, volAmbience, brightness, gameLang);
    ApplyDisplayTuning(ppSat, ppCon, ppBloom, timedHit, stickDz);
}

} // namespace config
