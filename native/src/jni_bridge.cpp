#include "config.hpp"

#include <android/log.h>
#include <jni.h>
#include <string>
#include <time.h>

#define LOG_TAG "Mardestrella"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace hooks {
void InstallCrashHandler(const std::string& logPath, const std::string& tracePath);
void Start();
std::string Status();
std::string GameStats();
std::string Achievements();
}

namespace {

JavaVM* g_jvm = nullptr;
jclass g_juegoClass = nullptr;
jmethodID g_midVibrar = nullptr;
jmethodID g_midDetenerVibra = nullptr;
jmethodID g_midMostrarAviso = nullptr;
jmethodID g_midOcultarCortina = nullptr;

void ClearExceptionIfAny(JNIEnv* env) {
    if (env && env->ExceptionCheck()) {
        env->ExceptionClear();
    }
}

void CacheJuegoMethods(JNIEnv* env) {
    if (!env || g_juegoClass) return;
    jclass local = env->FindClass("es/kbretro/mardestrella/JuegoActivity");
    ClearExceptionIfAny(env);
    if (!local) return;
    g_juegoClass = reinterpret_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    if (!g_juegoClass) return;

    g_midVibrar = env->GetStaticMethodID(g_juegoClass, "vibrar", "(FFI)V");
    ClearExceptionIfAny(env);
    g_midDetenerVibra = env->GetStaticMethodID(g_juegoClass, "detenerVibracion", "()V");
    ClearExceptionIfAny(env);
    g_midMostrarAviso = env->GetStaticMethodID(g_juegoClass, "mostrarAvisoJuego", "(Ljava/lang/String;)V");
    ClearExceptionIfAny(env);
    g_midOcultarCortina = env->GetStaticMethodID(g_juegoClass, "ocultarCortinaInicio", "()V");
    ClearExceptionIfAny(env);
    LOGI("Cached JuegoActivity JNI methods: vibrar=%p detener=%p aviso=%p cortina=%p",
         reinterpret_cast<void*>(g_midVibrar),
         reinterpret_cast<void*>(g_midDetenerVibra),
         reinterpret_cast<void*>(g_midMostrarAviso),
         reinterpret_cast<void*>(g_midOcultarCortina));
}

JNIEnv* GetJniEnv(bool& attachedOut) {
    attachedOut = false;
    if (!g_jvm) return nullptr;
    JNIEnv* env = nullptr;
    jint rc = g_jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (rc == JNI_OK && env) return env;
    if (rc == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThread(&env, nullptr) == JNI_OK && env) {
            attachedOut = true;
            return env;
        }
    }
    return nullptr;
}

} // namespace

namespace jni_bridge {

void TriggerVibration(float intensity, float durationSec, int motorIndex) {
    if (!g_juegoClass || !g_midVibrar) return;
    bool attached = false;
    JNIEnv* env = GetJniEnv(attached);
    if (!env) return;
    env->CallStaticVoidMethod(g_juegoClass, g_midVibrar,
                              static_cast<jfloat>(intensity),
                              static_cast<jfloat>(durationSec),
                              static_cast<jint>(motorIndex));
    ClearExceptionIfAny(env);
    if (attached && g_jvm) {
        g_jvm->DetachCurrentThread();
    }
}

void StopVibration() {
    if (!g_juegoClass || !g_midDetenerVibra) return;
    bool attached = false;
    JNIEnv* env = GetJniEnv(attached);
    if (!env) return;
    env->CallStaticVoidMethod(g_juegoClass, g_midDetenerVibra);
    ClearExceptionIfAny(env);
    if (attached && g_jvm) {
        g_jvm->DetachCurrentThread();
    }
}

void ShowGameToast(const char* msg) {
    if (!g_juegoClass || !g_midMostrarAviso || !msg) return;
    bool attached = false;
    JNIEnv* env = GetJniEnv(attached);
    if (!env) return;
    jstring jmsg = env->NewStringUTF(msg);
    if (jmsg) {
        env->CallStaticVoidMethod(g_juegoClass, g_midMostrarAviso, jmsg);
        env->DeleteLocalRef(jmsg);
    }
    ClearExceptionIfAny(env);
    if (attached && g_jvm) {
        g_jvm->DetachCurrentThread();
    }
}

void NotifyGameReady() {
    if (!g_juegoClass || !g_midOcultarCortina) return;
    bool attached = false;
    JNIEnv* env = GetJniEnv(attached);
    if (!env) return;
    env->CallStaticVoidMethod(g_juegoClass, g_midOcultarCortina);
    ClearExceptionIfAny(env);
    if (attached && g_jvm) {
        g_jvm->DetachCurrentThread();
    }
}

} // namespace jni_bridge

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_jvm = vm;
    LOGI("libmardestrella.so loaded");
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeInit(JNIEnv* env, jclass, jstring jConfigPath) {
    CacheJuegoMethods(env);
    if (jConfigPath) {
        const char* utf = env->GetStringUTFChars(jConfigPath, nullptr);
        if (utf) {
            config::LoadIni(utf);
            LOGI("Config loaded from %s", utf);
            env->ReleaseStringUTFChars(jConfigPath, utf);
        }
    }
    hooks::InstallCrashHandler(config::ErrorLogPath(), config::TraceLogPath());
    hooks::Start();
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeApplyConfig(
    JNIEnv*, jclass,
    jint aspectMode,
    jint fovX100,
    jboolean hideCutsceneBars,
    jboolean ignoreSafeArea,
    jboolean pixelStretch,
    jint targetFps,
    jint touchMode,
    jint visualFilter,
    jboolean crtEnabled,
    jboolean ditherEnabled,
    jint upscalerMode,
    jint sharpness,
    jint resScaleIdx) {
    config::ApplyValues(
        aspectMode,
        fovX100,
        hideCutsceneBars == JNI_TRUE,
        ignoreSafeArea == JNI_TRUE,
        pixelStretch == JNI_TRUE,
        targetFps,
        touchMode,
        visualFilter,
        crtEnabled == JNI_TRUE,
        ditherEnabled == JNI_TRUE,
        upscalerMode,
        sharpness,
        resScaleIdx
    );
    LOGI("Config updated live: aspect=%d fov=%d bars=%d safe=%d stretch=%d fps=%d touch=%d filter=%d crt=%d dither=%d up=%d sharp=%d scale=%d",
         aspectMode, fovX100, hideCutsceneBars ? 1 : 0, ignoreSafeArea ? 1 : 0,
         pixelStretch ? 1 : 0, targetFps, touchMode,
         visualFilter, crtEnabled ? 1 : 0, ditherEnabled ? 1 : 0,
         upscalerMode, sharpness, resScaleIdx);
}

JNIEXPORT jstring JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeGetStatus(JNIEnv* env, jclass) {
    const std::string st = hooks::Status();
    return env->NewStringUTF(st.c_str());
}

JNIEXPORT jint JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeGetFrameCount(JNIEnv*, jclass) {
    return config::g.gameFrames.load(std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeSetQuickLoad(JNIEnv*, jclass, jint slot) {
    config::g.pendingQuickLoad.store(slot, std::memory_order_release);
    LOGI("Queued startup quick-load slot=%d", slot);
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeQuickSave(JNIEnv*, jclass, jint slot) {
    config::g.pendingSaveSlot.store(slot, std::memory_order_release);
    LOGI("Queued in-game save slot=%d", slot);
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeQuickLoadInGame(JNIEnv*, jclass, jint slot) {
    config::g.pendingInGameLoadSlot.store(slot, std::memory_order_release);
    LOGI("Queued in-game load slot=%d", slot);
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeApplyExtras(
    JNIEnv*, jclass,
    jint turboMode,
    jint damageMult,
    jint xpMult,
    jint goldMult,
    jboolean godMode,
    jboolean infiniteMp,
    jboolean infiniteComboUlt) {
    config::ApplyExtras(
        turboMode,
        damageMult,
        xpMult,
        goldMult,
        godMode == JNI_TRUE,
        infiniteMp == JNI_TRUE,
        infiniteComboUlt == JNI_TRUE
    );
    LOGI("Extras updated live: turbo=%d dmg=%d xp=%d gold=%d god=%d infMP=%d infCombo=%d",
         turboMode, damageMult, xpMult, goldMult,
         godMode ? 1 : 0, infiniteMp ? 1 : 0, infiniteComboUlt ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeHealParty(JNIEnv*, jclass) {
    config::g.pendingHealParty.store(true, std::memory_order_release);
    LOGI("Queued party full heal");
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeSetDifficulty(JNIEnv*, jclass, jint mode) {
    config::g.pendingDifficulty.store(mode, std::memory_order_release);
    LOGI("Queued difficulty/relic mode=%d", mode);
}

JNIEXPORT jstring JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeGetGameStats(JNIEnv* env, jclass) {
    const std::string stats = hooks::GameStats();
    return env->NewStringUTF(stats.c_str());
}

JNIEXPORT jstring JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeGetAchievements(JNIEnv* env, jclass) {
    const std::string ach = hooks::Achievements();
    return env->NewStringUTF(ach.c_str());
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeApplyGameOptions(
    JNIEnv*, jclass,
    jint volMaster,
    jint volMusic,
    jint volSfx,
    jint volAmbience,
    jint brightness,
    jint gameLang) {
    config::ApplyGameOptions(volMaster, volMusic, volSfx, volAmbience, brightness, gameLang);
    LOGI("GameOptions updated live: master=%d music=%d sfx=%d amb=%d bright=%d lang=%d",
         volMaster, volMusic, volSfx, volAmbience, brightness, gameLang);
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeSetQuickMenuOpen(JNIEnv*, jclass, jboolean open) {
    const bool isOpen = (open == JNI_TRUE);
    config::g.quickMenuOpen.store(isOpen, std::memory_order_release);
    if (!isOpen) {
        struct timespec ts{};
        clock_gettime(CLOCK_MONOTONIC, &ts);
        const int64_t nowMs = static_cast<int64_t>(ts.tv_sec) * 1000LL + (ts.tv_nsec / 1000000LL);
        config::g.quickMenuCloseTimeMs.store(nowMs, std::memory_order_release);
    }
    LOGI("QuickMenu open=%d", isOpen ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeApplyDisplayTuning(
    JNIEnv*, jclass, jint sat, jint contrast, jint bloomPct, jint timedHitAssist, jint stickDeadzonePct) {
    config::ApplyDisplayTuning(sat, contrast, bloomPct, timedHitAssist, stickDeadzonePct);
    LOGI("DisplayTuning updated: sat=%d con=%d bloom=%d timedHit=%d dz=%d",
         sat, contrast, bloomPct, timedHitAssist, stickDeadzonePct);
}

} // extern "C"
