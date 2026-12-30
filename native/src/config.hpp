#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdlib>
#include <fstream>
#include <string>

namespace config {

struct ModConfig {
    // 0=Auto (screen), 1=4:3, 2=16:9, 3=16:10, 4=3:2
    std::atomic<int> aspectMode{0};
    // Multiplier stored as integer hundredths (100..200 => 1.00..2.00)
    std::atomic<int> fovX100{100};
    std::atomic<bool> hideCutsceneBars{true};
    std::atomic<bool> ignoreSafeArea{true};
    std::atomic<bool> pixelStretch{false};
    std::atomic<int> targetFps{60};
    // 0=Auto, 1=Siempre, 2=Desactivados
    std::atomic<int> touchMode{0};
    std::atomic<uint32_t> generation{1};
};

inline ModConfig g{};
inline std::string g_iniPath;

inline float FovMultiplier() {
    return std::clamp(g.fovX100.load(std::memory_order_relaxed), 100, 200) / 100.0f;
}

inline void ApplyValues(int aspectMode, int fovX100, bool hideCutsceneBars,
                        bool ignoreSafeArea, bool pixelStretch, int targetFps, int touchMode) {
    g.aspectMode.store(std::clamp(aspectMode, 0, 4), std::memory_order_relaxed);
    g.fovX100.store(std::clamp(fovX100, 100, 200), std::memory_order_relaxed);
    g.hideCutsceneBars.store(hideCutsceneBars, std::memory_order_relaxed);
    g.ignoreSafeArea.store(ignoreSafeArea, std::memory_order_relaxed);
    g.pixelStretch.store(pixelStretch, std::memory_order_relaxed);
    if (targetFps != 30 && targetFps != 60 && targetFps != 120) targetFps = 60;
    g.targetFps.store(targetFps, std::memory_order_relaxed);
    g.touchMode.store(std::clamp(touchMode, 0, 2), std::memory_order_relaxed);
    g.generation.fetch_add(1, std::memory_order_release);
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
    }
    ApplyValues(aspectMode, fovX100, hideBars, ignoreSafe, stretch, fps, touch);
}

} // namespace config
