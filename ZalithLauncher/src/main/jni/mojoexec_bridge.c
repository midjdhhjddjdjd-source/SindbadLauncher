/*
 * mojoexec_bridge.c - our glue between the vendored mojoexec and the launcher.
 *
 * Their version script exports only mojoexec_* and Java_*, so the only way to
 * set native_egl_path (and with it the EGL handle the renderer publishes) is
 * their public prepareEgl entry point. It takes a jstring, so we call it through
 * JNI from the game process, before any renderer creates a context.
 *
 * The EGL we hand it is the one the renderer says it wraps (LIBGL_EGL), the
 * system libEGL when nothing says otherwise. A renderer that needs a forced
 * GLES context - LTW does, it converts desktop GL to ES3 - asks for one here and
 * gl_bridge.c honours it.
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <android/log.h>

#include <mojoexec.h>
#include "utils.h"
#include <environ/environ.h>

/* Exported by libmojoexec.so (Java_* is in their version script). */
extern jboolean Java_git_artdeell_mojoexec_MojoExec_prepareEgl(JNIEnv *env, jclass clazz,
                                                              jstring egl_path,
                                                              jboolean use_bypass,
                                                              jboolean use_gles,
                                                              jint gles_version);

static int g_prepared = 0;
static int g_wrapping = 0;

void mojoexec_bridge_prepare(void) {
    if (g_prepared) return;

    const char *renderer = getenv("POJAV_RENDERER");
    int is_ltw = (renderer != NULL && strstr(renderer, "ltw") != NULL);
    g_wrapping = is_ltw;

    const char *egl = getenv("LIBGL_EGL");
    if (egl == NULL || egl[0] == '\0') egl = "libEGL.so";

    JNIEnv *env = get_attached_env(pojav_environ->dalvikJavaVMPtr);
    if (env == NULL) {
        __android_log_print(ANDROID_LOG_ERROR, "SindbadExec", "no JNIEnv, mojoexec left unconfigured");
        return;
    }

    jstring path = (*env)->NewStringUTF(env, egl);
    if (path == NULL) return;

    jboolean ok = Java_git_artdeell_mojoexec_MojoExec_prepareEgl(
            env, NULL, path, JNI_FALSE,
            is_ltw ? JNI_TRUE : JNI_FALSE,
            is_ltw ? 3 : 0);
    (*env)->DeleteLocalRef(env, path);

    g_prepared = ok ? 1 : 0;
    __android_log_print(ANDROID_LOG_INFO, "SindbadExec",
                        "prepare(%s) renderer=%s force_gles=%d ok=%d",
                        egl, renderer ? renderer : "(none)", is_ltw, ok);
}

/* True when the renderer wraps another EGL (LTW does), which changes how the
 * display has to be obtained: a wrapper wants the platform display. */
int mojoexec_bridge_is_wrapping(void) {
    return g_wrapping;
}
