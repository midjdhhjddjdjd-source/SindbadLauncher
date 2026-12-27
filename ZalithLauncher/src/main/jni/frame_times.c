/*
 * frame_times.c - one monotonic timestamp per swapped frame, for measurement only.
 *
 * The harness needs a frame series, not a single average: a change can leave the
 * average alone and still make the slow frames slower. Recording costs one
 * clock_gettime and one buffered fprintf per swap, and only when
 * SINDBAD_FRAME_TIMES names a file, so a shipped build pays nothing.
 */
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <pthread.h>
#include <android/log.h>

#include "frame_times.h"

#define TAG "SindbadFrames"

static FILE *g_file = NULL;
static int g_state = -1; /* -1 unknown, 0 off, 1 recording */
static unsigned long g_lines = 0;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;

static void frame_times_open(void) {
    const char *path = getenv("SINDBAD_FRAME_TIMES");
    if (path == NULL || path[0] == '\0') {
        g_state = 0;
        return;
    }
    g_file = fopen(path, "a");
    if (g_file == NULL) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "cannot open %s for writing", path);
        g_state = 0;
        return;
    }
    g_state = 1;
    __android_log_print(ANDROID_LOG_INFO, TAG, "recording frame times to %s", path);
}

void frame_times_on_swap(void) {
    if (g_state < 0) frame_times_open();
    if (g_state != 1) return;

    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    long long ns = (long long) ts.tv_sec * 1000000000LL + (long long) ts.tv_nsec;

    pthread_mutex_lock(&g_lock);
    if (g_file != NULL) {
        fprintf(g_file, "%lld\n", ns);
        /* 每两秒左右落一次盘：崩溃最多丢这么多，写盘也不是每帧一次 */
        if ((++g_lines % 120UL) == 0UL) fflush(g_file);
    }
    pthread_mutex_unlock(&g_lock);
}
