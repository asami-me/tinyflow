// SPDX-License-Identifier: GPL-3.0-or-later
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"
#include "tinylid.h"

#define METHOD(name) JNICALL Java_org_tinyflow_TinyAsr_##name
#define MODEL ((tinyasr_models *)(intptr_t)handle)
#define SESSION ((tinyasr_session *)(intptr_t)handle)
#define LID ((TinylidModel *)(intptr_t)handle)
#define LID_MODEL ((TinylidModel *)(intptr_t)handle)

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

JNIEXPORT void METHOD(setContext)(JNIEnv *env, jobject obj, jlong handle, jbyteArray context) {
    if (!handle) return;
    if (!context) {
        tinyasr_session_set_context(SESSION, NULL, NULL, NULL, 0);
        return;
    }
    jsize n = (*env)->GetArrayLength(env, context);
    if (n <= 0) {
        tinyasr_session_set_context(SESSION, NULL, NULL, NULL, 0);
        return;
    }
    // Take UTF-8 bytes directly from Java so supplementary characters (emoji) survive JNI MUTF-8.
    char *text = malloc((size_t)n + 1);
    if (!text) return;
    (*env)->GetByteArrayRegion(env, context, 0, n, (jbyte *)text);
    if ((*env)->ExceptionCheck(env)) {
        free(text);
        return;
    }
    text[n] = '\0';
    tinyasr_session_set_context(SESSION, text, NULL, NULL, 0);
    free(text);
}

static unsigned char *read_all(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    if (fseek(f, 0, SEEK_END) != 0) { fclose(f); return NULL; }
    long size = ftell(f);
    if (size <= 0 || fseek(f, 0, SEEK_SET) != 0) { fclose(f); return NULL; }
    unsigned char *buf = malloc((size_t)size);
    if (!buf) { fclose(f); return NULL; }
    size_t n = fread(buf, 1, (size_t)size, f);
    fclose(f);
    if (n != (size_t)size) { free(buf); return NULL; }
    *len = n;
    return buf;
}

JNIEXPORT jlong METHOD(lidLoad)(JNIEnv *env, jobject obj, jstring model, jstring vad) {
    const char *mp = (*env)->GetStringUTFChars(env, model, NULL);
    const char *vp = mp ? (*env)->GetStringUTFChars(env, vad, NULL) : NULL;
    size_t mlen = 0, vlen = 0;
    unsigned char *mb = mp ? read_all(mp, &mlen) : NULL;
    unsigned char *vb = vp ? read_all(vp, &vlen) : NULL;
    TinylidModel *lid = NULL;
    if (mb && vb) {
        lid = tinylid_load(mb, mlen);
        if (lid && tinylid_set_vad(lid, vb, vlen) != 0) {
            tinylid_free(lid);
            lid = NULL;
        }
    }
    free(mb);
    free(vb);
    if (mp) (*env)->ReleaseStringUTFChars(env, model, mp);
    if (vp) (*env)->ReleaseStringUTFChars(env, vad, vp);
    if (!lid) {
        fail(env, "Could not load language detector");
    } else {
        int big = pin_to_big_cores();
        tinylid_set_threads(lid, (uint32_t)(big > 0 ? (big > 4 ? 4 : big) : 2));
    }
    return (jlong)(intptr_t)lid;
}

JNIEXPORT void METHOD(lidUnload)(JNIEnv *env, jobject obj, jlong handle) {
    tinylid_free(LID_MODEL);
}

JNIEXPORT jstring METHOD(lidDetect)(JNIEnv *env, jobject obj, jlong handle, jshortArray pcm, jint n, jstring candidates) {
    if (!handle || n <= 0 || !(*env)->GetArrayLength(env, pcm)) return (*env)->NewStringUTF(env, "");
    jsize available = (*env)->GetArrayLength(env, pcm);
    jint count = n < available ? n : available;
    if (count > 480000) count = 480000; // TinyLID accepts at most 30 s at 16 kHz.
    float *samples = malloc((size_t)count * sizeof(float));
    if (!samples) {
        fail(env, "Out of memory");
        return NULL;
    }
    const char *cand = (*env)->GetStringUTFChars(env, candidates, NULL);
    if (!cand) {
        free(samples);
        return NULL;
    }
    jshort chunk[1600];
    for (jint done = 0; done < count; ) {
        jint take = count - done;
        if (take > 1600) take = 1600;
        (*env)->GetShortArrayRegion(env, pcm, done, take, chunk);
        if ((*env)->ExceptionCheck(env)) {
            free(samples);
            (*env)->ReleaseStringUTFChars(env, candidates, cand);
            return NULL;
        }
        for (jint i = 0; i < take; i++) samples[done + i] = chunk[i] / 32768.0f;
        done += take;
    }
    char lang[64];
    float p = 0;
    int r = tinylid_detect(LID, samples, (size_t)count, cand, lang, sizeof lang, &p);
    free(samples);
    (*env)->ReleaseStringUTFChars(env, candidates, cand);
    char out[128];
    if (r == 1) snprintf(out, sizeof out, "%s|%.4f", lang, p); else out[0] = 0;
    return (*env)->NewStringUTF(env, out);
}
