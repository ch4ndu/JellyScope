#include <jni.h>
#include <cstdlib>
#include <cstdio>
#include <ctime>
#include <clocale>
#include <atomic>
#include <mutex>

#include <mpv/client.h>

#include <pthread.h>

extern "C" {
    #include <libavcodec/jni.h>
}

#include "log.h"
#include "jni_utils.h"
#include "event.h"
#include "globals.h"

#define ARRAYLEN(a) (sizeof(a)/sizeof(a[0]))

// JNI entry points carry the native instance as a jlong handle.
extern "C" {
    jni_func(jlong, nativeCreate, jobject thiz, jobject appctx);
    jni_func(void, nativeInit, jlong instance);
    jni_func(jint, nativeRequestLogMessages, jlong instance, jstring jlevel);
    jni_func(void, nativeDestroy, jlong instance);
    jni_func(jint, nativeStopPlayback, jlong instance);
    jni_func(jint, nativeCommand, jlong instance, jobjectArray jarray);
};

static jobject g_app_ctx = nullptr;
static std::mutex environment_mutex;

static bool prepare_environment(JNIEnv *env, MPVInstance* instance, jobject appctx) {
    std::lock_guard<std::mutex> lock(environment_mutex);
    setlocale(LC_NUMERIC, "C");

    if (env->GetJavaVM(&instance->vm) == JNI_OK && instance->vm)
        av_jni_set_java_vm(instance->vm, nullptr);

    if (!g_app_ctx) {
        jobject ref = env->NewGlobalRef(appctx);
        if (!ref) return false;
        if (av_jni_set_android_app_ctx(ref, nullptr) != 0) {
            env->DeleteGlobalRef(ref);
            return false;
        }
        g_app_ctx = ref;
    }

    init_methods_cache(env);
    return true;
}

jni_func(jlong, nativeCreate, jobject thiz, jobject appctx) {
    auto instance = new MPVInstance();
    instance->event_thread_id = 0;
    instance->event_thread_request_exit = false;
    if (!prepare_environment(env, instance, appctx)) {
        delete instance;
        return 0;
    }
    instance->javaObject = env->NewGlobalRef(thiz);
    if (!instance->javaObject) {
        delete instance;
        return 0;
    }

    instance->mpv = mpv_create();
    if (!instance->mpv) {
        env->DeleteGlobalRef(instance->javaObject);
        instance->javaObject = nullptr;
        delete instance;
        return 0;
    }

    return reinterpret_cast<jlong>(instance);
}

jni_func(void, nativeInit, jlong instance) {
    auto mpv_instance = reinterpret_cast<MPVInstance*>(instance);
    if (!mpv_instance->mpv) {
        die(env, "mpv is not created");
        return;
    }

    if (mpv_initialize(mpv_instance->mpv) < 0) {
        die(env, "mpv init failed");
        return;
    }

    mpv_instance->event_thread_request_exit = false;
    if (pthread_create(&mpv_instance->event_thread_id, nullptr, event_thread, mpv_instance) != 0) {
        die(env, "thread create failed");
        return;
    }
    pthread_setname_np(mpv_instance->event_thread_id, "event_thread");
}

jni_func(jint, nativeRequestLogMessages, jlong instance, jstring jlevel) {
    auto mpv_instance = reinterpret_cast<MPVInstance*>(instance);
    if (!mpv_instance->mpv) {
        die(env, "mpv is not created");
        return MPV_ERROR_UNINITIALIZED;
    }

    const char *level = env->GetStringUTFChars(jlevel, nullptr);
    int result = mpv_request_log_messages(mpv_instance->mpv, level);
    env->ReleaseStringUTFChars(jlevel, level);
    return result;
}

jni_func(void, nativeDestroy, jlong instance) {
    auto mpv_instance = reinterpret_cast<MPVInstance*>(instance);
    if (!mpv_instance->mpv) {
        ALOGV("Cannot destroy mpv: mpv is not initialized");
        return;
    }

    mpv_instance->event_thread_request_exit = true;
    mpv_wakeup(mpv_instance->mpv);

    if (mpv_instance->event_thread_id != 0) {
        pthread_join(mpv_instance->event_thread_id, nullptr);
        mpv_instance->event_thread_id = 0;
    }

    mpv_terminate_destroy(mpv_instance->mpv);
    if (mpv_instance->surface) {
        env->DeleteGlobalRef(mpv_instance->surface);
        mpv_instance->surface = nullptr;
    }
    env->DeleteGlobalRef(mpv_instance->javaObject);
    delete mpv_instance;
}

jni_func(jint, nativeStopPlayback, jlong instance) {
    auto mpv_instance = reinterpret_cast<MPVInstance*>(instance);
    if (!mpv_instance || !mpv_instance->mpv) return MPV_ERROR_UNINITIALIZED;
    const char *args[] = { "stop", nullptr };
    return mpv_command(mpv_instance->mpv, args);
}

jni_func(jint, nativeCommand, jlong instance, jobjectArray jarray) {
    auto mpv_instance = reinterpret_cast<MPVInstance*>(instance);
    if (!mpv_instance || !mpv_instance->mpv) return MPV_ERROR_UNINITIALIZED;
    if (!jarray) return MPV_ERROR_GENERIC;

    const char *arguments[128] = { nullptr };
    jstring stringRefs[128] = { nullptr };

    const jsize len = env->GetArrayLength(jarray);
    if (len == 0 || len >= ARRAYLEN(arguments)) return MPV_ERROR_GENERIC;
    if (env->EnsureLocalCapacity(len) < 0) return MPV_ERROR_NOMEM;

    jint result = MPV_ERROR_GENERIC;
    jsize i = 0;
    for (; i < len; ++i) {
        stringRefs[i] = (jstring)env->GetObjectArrayElement(jarray, i);
        if (!stringRefs[i]) break;
        arguments[i] = env->GetStringUTFChars(stringRefs[i], nullptr);
        if (!arguments[i]) {
            result = MPV_ERROR_NOMEM;
            break;
        }
    }

    if (i == len) result = mpv_command(mpv_instance->mpv, arguments);

    for (jsize index = 0; index < len && stringRefs[index]; ++index) {
        if (arguments[index]) env->ReleaseStringUTFChars(stringRefs[index], arguments[index]);
        env->DeleteLocalRef(stringRefs[index]);
    }
    return result;
}
