/*
 * frame_marker.c - decides whether the game actually drew something, in the
 * process that owns the frames, and leaves the answer where the launcher can
 * read it.
 *
 * The standard is the same one the CI harness applies to screenshots, so a
 * launch that the harness would call "drawn" is a launch that stops the
 * launcher's no-frame dialog: two samples must differ, and the better of them
 * must have at least 2% of its pixels above the black threshold and at least
 * 40 distinct colours. Sampling the centre of the drawable with glReadPixels is
 * cheap enough to do twice at the start of a launch and never again.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>

#include "frame_marker.h"
#include "ctxbridges/egl_loader.h"

#define TAG "SindbadFrame"

#define PROBE_W 64
#define PROBE_H 36
#define PROBE_BYTES (PROBE_W * PROBE_H * 4)
#define SAMPLE_AT_SWAP_A 5
#define SAMPLE_AT_SWAP_B 35
/* 帧真的在换的证据：交换链推进到这个数，就写下 frames-presented。
 * 像素探针只取窗口正中一块样本，某些渲染路径上两次读到同一张图，first-frame 就永远不写，
 * 启动器会据此说"没画面"——而画面明明在。这个路标只数帧，和启动器显示的帧率同源。 */
#define FRAMES_PRESENTED_AT 30
#define MIN_NONBLACK 0.02f
#define MIN_COLOURS 40

typedef void (*gl_read_pixels_fn)(int, int, int, int, unsigned int, unsigned int, void *);

static unsigned long g_swaps = 0;
static int g_decided = 0;
static unsigned char g_sample_a[PROBE_BYTES];
static int g_have_a = 0;

static const char *marker_dir(void) {
    const char *dir = getenv("SINDBAD_LAUNCH_MARKERS");
    return (dir != NULL && dir[0] != '\0') ? dir : NULL;
}

void frame_marker_touch(const char *name) {
    const char *dir = marker_dir();
    if (dir == NULL || name == NULL) return;
    char path[512];
    snprintf(path, sizeof(path), "%s/%s", dir, name);
    FILE *f = fopen(path, "w");
    if (f != NULL) fclose(f);
    __android_log_print(ANDROID_LOG_INFO, TAG, "marker %s", name);
}

static unsigned long hash_bytes(const unsigned char *p, size_t n) {
    unsigned long h = 1469598103934665603UL;
    for (size_t i = 0; i < n; i++) {
        h ^= p[i];
        h *= 1099511628211UL;
    }
    return h;
}

static void sample_stats(const unsigned char *p, size_t pixels, float *nonblack, int *colours) {
    unsigned char seen[4096];
    memset(seen, 0, sizeof(seen));
    int count = 0;
    size_t bright = 0;
    for (size_t i = 0; i < pixels; i++) {
        const unsigned char *px = p + i * 4;
        if (px[0] > 16 || px[1] > 16 || px[2] > 16) bright++;
        int key = ((px[0] >> 3) << 10) | ((px[1] >> 3) << 5) | (px[2] >> 3);
        int idx = key >> 3;
        unsigned char bit = (unsigned char)(1u << (key & 7));
        if ((seen[idx] & bit) == 0) {
            seen[idx] |= bit;
            count++;
        }
    }
    *nonblack = pixels > 0 ? (float)bright / (float)pixels : 0.0f;
    *colours = count;
}

void frame_marker_on_swap(int width, int height) {
    if (marker_dir() == NULL || g_decided) return;

    g_swaps++;
    if (g_swaps == FRAMES_PRESENTED_AT) frame_marker_touch("frames-presented");
    if (g_swaps != SAMPLE_AT_SWAP_A && g_swaps != SAMPLE_AT_SWAP_B) return;
    if (width <= 0 || height <= 0) return;

    gl_read_pixels_fn read_pixels =
            (gl_read_pixels_fn) eglGetProcAddress_p("glReadPixels");
    if (read_pixels == NULL) return;

    int x = (width - PROBE_W) / 2;
    int y = (height - PROBE_H) / 2;
    if (x < 0) x = 0;
    if (y < 0) y = 0;

    unsigned char buf[PROBE_BYTES];
    memset(buf, 0, sizeof(buf));
    read_pixels(x, y, PROBE_W, PROBE_H, 0x1908 /* GL_RGBA */, 0x1401 /* GL_UNSIGNED_BYTE */, buf);

    float nonblack = 0.0f;
    int colours = 0;
    sample_stats(buf, PROBE_W * PROBE_H, &nonblack, &colours);
    unsigned long hash = hash_bytes(buf, sizeof(buf));
    __android_log_print(ANDROID_LOG_INFO, TAG,
                        "sample swap=%lu nonblack=%.3f colours=%d hash=%lx",
                        g_swaps, nonblack, colours, hash);

    if (!g_have_a) {
        memcpy(g_sample_a, buf, sizeof(g_sample_a));
        g_have_a = 1;
        return;
    }

    int distinct = hash != hash_bytes(g_sample_a, sizeof(g_sample_a));
    if (distinct && (nonblack >= MIN_NONBLACK) && (colours >= MIN_COLOURS)) {
        g_decided = 1;
        frame_marker_touch("first-frame");
        __android_log_print(ANDROID_LOG_INFO, TAG,
                            "RENDERER-FIRST-FRAME nonblack=%.3f colours=%d distinct=yes",
                            nonblack, colours);
    }
}
