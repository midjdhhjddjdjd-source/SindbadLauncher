/*
 * frame_times.c - the frame clock: one call per swapped frame.
 *
 * Two users, one clock. The ADPF hint session needs to know how long frames actually took,
 * so the counters here are always live and cost a clock_gettime plus two atomics per swap.
 * The CI harness needs a series rather than a total, so when SINDBAD_FRAME_TIMES names a
 * file each swap also appends a timestamp, buffered and flushed about every two seconds.
 */
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>
#include <stdatomic.h>
#include <pthread.h>
#include <jni.h>
#include <android/log.h>

#include "frame_times.h"

#define TAG "SindbadFrames"

static atomic_ullong g_frames = 0;
static atomic_llong g_total_ns = 0;
static atomic_llong g_last_ns = 0;
static atomic_int g_render_tid = 0;

static FILE *g_file = NULL;
static int g_file_state = -1; /* -1 unknown, 0 off, 1 recording */
static unsigned long g_lines = 0;
static pthread_mutex_t g_file_lock = PTHREAD_MUTEX_INITIALIZER;

static long long monotonic_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long) ts.tv_sec * 1000000000LL + (long long) ts.tv_nsec;
}

static void frame_times_open_file(void) {
    const char *path = getenv("SINDBAD_FRAME_TIMES");
    if (path == NULL || path[0] == '\0') {
        g_file_state = 0;
        return;
    }
    g_file = fopen(path, "a");
    if (g_file == NULL) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "cannot open %s for writing", path);
        g_file_state = 0;
        return;
    }
    g_file_state = 1;
    __android_log_print(ANDROID_LOG_INFO, TAG, "recording frame times to %s", path);
}

void frame_times_on_swap(void) {
    long long now = monotonic_ns();
    long long previous = atomic_exchange(&g_last_ns, now);
    if (previous > 0 && now > previous) {
        atomic_fetch_add(&g_total_ns, now - previous);
        atomic_fetch_add(&g_frames, 1);
    }
    if (atomic_load(&g_render_tid) == 0) {
        atomic_store(&g_render_tid, (int) gettid());
    }

    if (g_file_state < 0) frame_times_open_file();
    if (g_file_state != 1) return;

    pthread_mutex_lock(&g_file_lock);
    if (g_file != NULL) {
        fprintf(g_file, "%lld\n", now);
        if ((++g_lines % 120UL) == 0UL) fflush(g_file);
    }
    pthread_mutex_unlock(&g_file_lock);
}

/*
 * 给 ADPF 用的两个只读接口：自上次调用以来画了多少帧、一共花了多少纳秒，
 * 以及第一个交换帧的线程 id（也就是渲染线程）。
 */
JNIEXPORT jlongArray JNICALL
Java_com_movtery_zalithlauncher_game_performance_AdpfHints_nativeFrameStats(JNIEnv *env, jclass clazz) {
    (void) clazz;
    jlong values[2];
    values[0] = (jlong) atomic_exchange(&g_frames, 0ULL);
    values[1] = (jlong) atomic_exchange(&g_total_ns, 0LL);
    jlongArray result = (*env)->NewLongArray(env, 2);
    if (result != NULL) {
        (*env)->SetLongArrayRegion(env, result, 0, 2, values);
    }
    return result;
}

JNIEXPORT jint JNICALL
Java_com_movtery_zalithlauncher_game_performance_AdpfHints_nativeRenderTid(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jint) atomic_load(&g_render_tid);
}
