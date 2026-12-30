#include "config.hpp"

#include <android/log.h>
#include <jni.h>
#include <string>

#define LOG_TAG "Mardestrella"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace hooks {
void Start();
std::string Status();
}

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM*, void*) {
    LOGI("libmardestrella.so loaded");
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeInit(JNIEnv* env, jclass, jstring jConfigPath) {
    if (jConfigPath) {
        const char* utf = env->GetStringUTFChars(jConfigPath, nullptr);
        if (utf) {
            config::LoadIni(utf);
            LOGI("Config loaded from %s", utf);
            env->ReleaseStringUTFChars(jConfigPath, utf);
        }
    }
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
    jint touchMode) {
    config::ApplyValues(
        aspectMode,
        fovX100,
        hideCutsceneBars == JNI_TRUE,
        ignoreSafeArea == JNI_TRUE,
        pixelStretch == JNI_TRUE,
        targetFps,
        touchMode
    );
    LOGI("Config updated live: aspect=%d fov=%d bars=%d safe=%d stretch=%d fps=%d touch=%d",
         aspectMode, fovX100, hideCutsceneBars ? 1 : 0, ignoreSafeArea ? 1 : 0,
         pixelStretch ? 1 : 0, targetFps, touchMode);
}

JNIEXPORT jstring JNICALL
Java_es_kbretro_mardestrella_MardestrellaBridge_nativeGetStatus(JNIEnv* env, jclass) {
    const std::string st = hooks::Status();
    return env->NewStringUTF(st.c_str());
}

} // extern "C"
