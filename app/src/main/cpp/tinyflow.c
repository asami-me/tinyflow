// SPDX-License-Identifier: GPL-3.0-or-later
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <string.h>
#include "tinyasr.h"

#define METHOD(name) JNICALL Java_org_tinyflow_TinyAsr_##name
#define MODEL ((tinyasr_models *)(intptr_t)handle)
#define SESSION ((tinyasr_session *)(intptr_t)handle)

// Pin the calling inference thread (and the engine's helper threads, which inherit its affinity)
// to the phone's fastest cores; the engine gets one worker per big core, at most four.
static int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) {
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (big > 0 && sched_setaffinity(0, sizeof set, &set) != 0) return 0;
    return big;
}

static void fail(JNIEnv *env, const char *reason) {
    if (!(*env)->ExceptionCheck(env)) {
        jclass error = (*env)->FindClass(env, "java/lang/IllegalStateException");
        if (error) (*env)->ThrowNew(env, error, reason);
    }
}

JNIEXPORT jlong METHOD(load)(JNIEnv *env, jobject obj, jstring asr, jstring vad, jstring para) {
    char error[512] = {0};
    const char *a = (*env)->GetStringUTFChars(env, asr, NULL);
    const char *v = a ? (*env)->GetStringUTFChars(env, vad, NULL) : NULL;
    const char *p = v ? (*env)->GetStringUTFChars(env, para, NULL) : NULL;
    tinyasr_models *model = p ? tinyasr_load_file(a, v, error, sizeof error) : NULL;
    if (model && !tinyasr_set_para_file(model, p, error, sizeof error)) {
        tinyasr_free(model);
        model = NULL;
    }
    if (a) (*env)->ReleaseStringUTFChars(env, asr, a);
    if (v) (*env)->ReleaseStringUTFChars(env, vad, v);
    if (p) (*env)->ReleaseStringUTFChars(env, para, p);
    if (!model) {
        fail(env, error);
    } else {
        int big = pin_to_big_cores();
        tinyasr_set_threads(model, (uint32_t)(big > 0 ? (big > 4 ? 4 : big) : 2));
    }
    return (jlong)(intptr_t)model;
}

JNIEXPORT jlong METHOD(start)(JNIEnv *env, jobject obj, jlong handle, jstring lang) {
    char error[512] = {0};
    const char *language = (*env)->GetStringUTFChars(env, lang, NULL);
    if (!language) return 0;
    tinyasr_session *s = tinyasr_session_new(MODEL, language, NULL, 4, 0, error, sizeof error);
    (*env)->ReleaseStringUTFChars(env, lang, language);
    if (!s) fail(env, error);
    return (jlong)(intptr_t)s;
}

// Copy the library-owned UTF-8 before another push invalidates it. JNI strings use modified UTF-8.
static jbyteArray events(JNIEnv *env, const char *json) {
    if (!json) {
        fail(env, "No TinyASR result");
        return NULL;
    }
    jsize n = (jsize)strlen(json);
    jbyteArray bytes = (*env)->NewByteArray(env, n);
    if (bytes) (*env)->SetByteArrayRegion(env, bytes, 0, n, (const jbyte *)json);
    return bytes;
}

JNIEXPORT jbyteArray METHOD(push)(JNIEnv *env, jobject obj, jlong handle, jshortArray pcm, jint n) {
    jshort input[1600];
    float samples[1600];
    if (n <= 0 || n > 1600 || n > (*env)->GetArrayLength(env, pcm)) {
        fail(env, "Invalid PCM chunk");
        return NULL;
    }
    (*env)->GetShortArrayRegion(env, pcm, 0, n, input);
    if ((*env)->ExceptionCheck(env)) return NULL;
    for (int i = 0; i < n; i++) samples[i] = input[i] / 32768.0f;
    return events(env, tinyasr_session_push(SESSION, samples, (size_t)n));
}

JNIEXPORT jbyteArray METHOD(finish)(JNIEnv *env, jobject obj, jlong handle) {
    return events(env, tinyasr_session_finish(SESSION));
}

JNIEXPORT void METHOD(end)(JNIEnv *env, jobject obj, jlong handle) {
    tinyasr_session_free(SESSION);
}

JNIEXPORT void METHOD(unload)(JNIEnv *env, jobject obj, jlong handle) {
    tinyasr_free(MODEL);
}
