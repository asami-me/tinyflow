// SPDX-License-Identifier: GPL-3.0-or-later
#define _GNU_SOURCE
#include <jni.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "tinyasr.h"
#include "tinylid.h"

#define METHOD(name) JNICALL Java_org_tinyflow_TinyAsr_##name
#define MODEL ((tinyasr_models *)(intptr_t)handle)
#define SESSION ((tinyasr_session *)(intptr_t)handle)
#define LID ((TinylidModel *)(intptr_t)handle)
#define LID_MODEL ((TinylidModel *)(intptr_t)handle)

// Shared worker pool for cached TinyASR decoders and TinyLID so keeping two packs warm
// plus TinyLID never spawns redundant worker threads.
typedef struct {
    pthread_mutex_t mu;
    pthread_cond_t wake;
    pthread_cond_t done;
    pthread_t workers[3]; // up to 4 total threads (caller + 3 workers)
    uint32_t n_workers;
    uint32_t refs;
    int started;
    tinyasr_task task;
    void *ctx;
    size_t count;
    atomic_size_t next;
    atomic_uint_fast64_t epoch;
    atomic_uint active;
    atomic_uint sleeping;
    atomic_int done_waiting;
    atomic_int busy;
    atomic_int quit;
} SharedPool;

static pthread_mutex_t g_pool_life_mu = PTHREAD_MUTEX_INITIALIZER;
static SharedPool g_pool = {
    .mu = PTHREAD_MUTEX_INITIALIZER,
    .wake = PTHREAD_COND_INITIALIZER,
    .done = PTHREAD_COND_INITIALIZER,
};

static inline void cpu_spin_hint(void) {
#if defined(__aarch64__)
    __asm__ volatile("yield" ::: "memory");
#elif defined(__x86_64__)
    __asm__ volatile("pause" ::: "memory");
#endif
}

static inline uint64_t mono_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}

static void *pool_worker(void *arg) {
    (void)arg;
    uint64_t seen = 0;
    for (;;) {
        uint64_t deadline = mono_ns() + 25000ULL; // ~25 us spin before sleeping
        while (atomic_load_explicit(&g_pool.epoch, memory_order_acquire) == seen &&
               !atomic_load_explicit(&g_pool.quit, memory_order_acquire)) {
            for (int k = 0; k < 32; k++) cpu_spin_hint();
            if (mono_ns() >= deadline) break;
        }
        pthread_mutex_lock(&g_pool.mu);
        for (;;) {
            if (atomic_load_explicit(&g_pool.quit, memory_order_acquire)) {
                pthread_mutex_unlock(&g_pool.mu);
                return NULL;
            }
            uint64_t ep = atomic_load_explicit(&g_pool.epoch, memory_order_acquire);
            if (g_pool.task != NULL && ep != seen) {
                seen = ep;
                break;
            }
            atomic_fetch_add_explicit(&g_pool.sleeping, 1, memory_order_release);
            pthread_cond_wait(&g_pool.wake, &g_pool.mu);
            atomic_fetch_sub_explicit(&g_pool.sleeping, 1, memory_order_release);
        }
        tinyasr_task task = g_pool.task;
        void *ctx = g_pool.ctx;
        size_t count = g_pool.count;
        atomic_fetch_add_explicit(&g_pool.active, 1, memory_order_release);
        pthread_mutex_unlock(&g_pool.mu);

        for (;;) {
            size_t i = atomic_fetch_add_explicit(&g_pool.next, 1, memory_order_relaxed);
            if (i >= count) break;
            task(ctx, i);
        }

        pthread_mutex_lock(&g_pool.mu);
        unsigned int rem = atomic_fetch_sub_explicit(&g_pool.active, 1, memory_order_acq_rel) - 1;
        if (rem == 0 && atomic_load_explicit(&g_pool.done_waiting, memory_order_acquire)) {
            pthread_cond_broadcast(&g_pool.done);
        }
        pthread_mutex_unlock(&g_pool.mu);
    }
}

static void pool_ensure_started(void) {
    if (g_pool.started || g_pool.n_workers == 0) return;
    uint32_t spawned = 0;
    for (uint32_t i = 0; i < g_pool.n_workers; i++) {
        if (pthread_create(&g_pool.workers[spawned], NULL, pool_worker, NULL) == 0) {
            pthread_setname_np(g_pool.workers[spawned], "tinyflow-asr");
            spawned++;
        }
    }
    g_pool.n_workers = spawned;
    g_pool.started = 1;
}

static void shared_parallel_for(void *user, size_t n, tinyasr_task task, void *ctx) {
    (void)user;
    if (n <= 1 || g_pool.n_workers == 0) {
        for (size_t i = 0; i < n; i++) task(ctx, i);
        return;
    }
    if (atomic_exchange_explicit(&g_pool.busy, 1, memory_order_acquire) != 0) {
        for (size_t i = 0; i < n; i++) task(ctx, i);
        return;
    }
    pool_ensure_started();
    if (g_pool.n_workers == 0) {
        atomic_store_explicit(&g_pool.busy, 0, memory_order_release);
        for (size_t i = 0; i < n; i++) task(ctx, i);
        return;
    }

    atomic_store_explicit(&g_pool.next, 0, memory_order_relaxed);
    pthread_mutex_lock(&g_pool.mu);
    g_pool.task = task;
    g_pool.ctx = ctx;
    g_pool.count = n;
    uint64_t ep = atomic_load_explicit(&g_pool.epoch, memory_order_relaxed) + 1;
    atomic_store_explicit(&g_pool.epoch, ep, memory_order_release);
    int need_wake = atomic_load_explicit(&g_pool.sleeping, memory_order_acquire) > 0;
    pthread_mutex_unlock(&g_pool.mu);
    if (need_wake) pthread_cond_broadcast(&g_pool.wake);

    for (;;) {
        size_t i = atomic_fetch_add_explicit(&g_pool.next, 1, memory_order_relaxed);
        if (i >= n) break;
        task(ctx, i);
    }

    pthread_mutex_lock(&g_pool.mu);
    g_pool.task = NULL;
    if (atomic_load_explicit(&g_pool.active, memory_order_acquire) > 0) {
        pthread_mutex_unlock(&g_pool.mu);
        uint64_t deadline = mono_ns() + 25000ULL;
        while (atomic_load_explicit(&g_pool.active, memory_order_acquire) > 0) {
            for (int k = 0; k < 32; k++) cpu_spin_hint();
            if (mono_ns() >= deadline) break;
        }
        pthread_mutex_lock(&g_pool.mu);
    }
    while (atomic_load_explicit(&g_pool.active, memory_order_acquire) > 0) {
        atomic_store_explicit(&g_pool.done_waiting, 1, memory_order_release);
        pthread_cond_wait(&g_pool.done, &g_pool.mu);
    }
    atomic_store_explicit(&g_pool.done_waiting, 0, memory_order_release);
    pthread_mutex_unlock(&g_pool.mu);
    atomic_store_explicit(&g_pool.busy, 0, memory_order_release);
}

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

static uint32_t pool_acquire(void) {
    int big = pin_to_big_cores();
    uint32_t threads = (uint32_t)(big > 0 ? (big > 4 ? 4 : big) : 2);
    pthread_mutex_lock(&g_pool_life_mu);
    if (g_pool.refs == 0) {
        g_pool.n_workers = threads > 1 ? threads - 1 : 0;
        g_pool.started = 0;
        g_pool.task = NULL;
        g_pool.ctx = NULL;
        g_pool.count = 0;
        atomic_store_explicit(&g_pool.epoch, 0, memory_order_relaxed);
        atomic_store_explicit(&g_pool.active, 0, memory_order_relaxed);
        atomic_store_explicit(&g_pool.sleeping, 0, memory_order_relaxed);
        atomic_store_explicit(&g_pool.done_waiting, 0, memory_order_relaxed);
        atomic_store_explicit(&g_pool.busy, 0, memory_order_relaxed);
        atomic_store_explicit(&g_pool.quit, 0, memory_order_relaxed);
    }
    g_pool.refs++;
    uint32_t total = g_pool.n_workers + 1;
    pthread_mutex_unlock(&g_pool_life_mu);
    return total;
}

static void pool_release(void) {
    pthread_mutex_lock(&g_pool_life_mu);
    if (g_pool.refs > 0 && --g_pool.refs == 0 && g_pool.started) {
        pthread_mutex_lock(&g_pool.mu);
        atomic_store_explicit(&g_pool.quit, 1, memory_order_release);
        pthread_cond_broadcast(&g_pool.wake);
        pthread_mutex_unlock(&g_pool.mu);
        for (uint32_t i = 0; i < g_pool.n_workers; i++) {
            pthread_join(g_pool.workers[i], NULL);
        }
        g_pool.started = 0;
    }
    pthread_mutex_unlock(&g_pool_life_mu);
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
        uint32_t threads = pool_acquire();
        if (threads > 1) {
            tinyasr_set_parallel_for(model, shared_parallel_for, NULL, threads);
        } else {
            tinyasr_set_threads(model, 1);
        }
    }
    return (jlong)(intptr_t)model;
}

JNIEXPORT jlong METHOD(start)(JNIEnv *env, jobject obj, jlong handle, jstring lang, jboolean lowCpu) {
    char error[512] = {0};
    const char *language = (*env)->GetStringUTFChars(env, lang, NULL);
    if (!language) return 0;
    tinyasr_session *s = tinyasr_session_new(MODEL, language, NULL, 4, lowCpu ? 1 : 0, error, sizeof error);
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
    if (!handle) return;
    tinyasr_free(MODEL);
    pool_release();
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
        uint32_t threads = pool_acquire();
        if (threads > 1) {
            tinylid_set_parallel_for(lid, shared_parallel_for, NULL, threads);
        } else {
            tinylid_set_threads(lid, 1);
        }
    }
    return (jlong)(intptr_t)lid;
}

JNIEXPORT void METHOD(lidUnload)(JNIEnv *env, jobject obj, jlong handle) {
    if (!handle) return;
    tinylid_free(LID_MODEL);
    pool_release();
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
