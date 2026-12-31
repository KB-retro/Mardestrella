#include "config.hpp"

#include <android/log.h>
#include <jni.h>
#include <string>

#define LOG_TAG "Mardestrella"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace hooks {
void InstallCrashHandler(const std::string& logPath, const std::string& tracePath);
void Start();
std::string Status();
}

namespace {

JavaVM* g_jvm = nullptr;
jclass g_juegoClass = nullptr;
jmethodID g_midVibrar = nullptr;
jmethodID g_midDetenerVibra = nullptr;

void ClearExceptionIfAny(JNIEnv* env) {
    if (env && env->ExceptionCheck()) {
        env->ExceptionClear();
    }
}

void CacheVibrationMethods(JNIEnv* env) {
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
    LOGI("Cached vibration JNI methods: vibrar=%p detener=%p",
         reinterpret_cast<void*>(g_midVibrar),
         reinterpret_cast<void*>(g_midDetenerVibra));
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

} // namespace jni_bridge

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_jvm = vm;
    LOGI("libmardestrella.so loaded");
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeInit(JNIEnv* env, jclass, jstring jConfigPath) {
    CacheVibrationMethods(env);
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

} // extern "C"
