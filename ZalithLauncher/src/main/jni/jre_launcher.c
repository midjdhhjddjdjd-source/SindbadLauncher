/*
 * Copyright (c) 2013, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <pthread.h>
#include <unistd.h>
// Boardwalk: missing include
#include <string.h>

#include "logger/logger.h"
#include "utils.h"
#include "environ/environ.h"

// SDL harness instrumentation: every step goes to logcat and to stdout/stderr,
// flushed immediately, so a dying process cannot swallow the last lines.
#define HLOG(...) do { \
    __android_log_print(ANDROID_LOG_INFO, "SDLHARNESS", "[NATIVE] " __VA_ARGS__); \
    fprintf(stdout, "[NATIVE] " __VA_ARGS__); \
    fprintf(stdout, "\n"); \
    fflush(stdout); \
    fflush(stderr); \
} while (0)

// Uncomment to try redirect signal handling to JVM
// #define TRY_SIG2JVM

// PojavLancher: fixme: are these wrong?
#define FULL_VERSION "1.8.0-internal"
#define DOT_VERSION "1.8"

static const char* const_progname = "java";
static const char* const_launcher = "openjdk";
static const char** const_jargs = NULL;
static const char** const_appclasspath = NULL;
static const jboolean const_javaw = JNI_FALSE;
static const jboolean const_cpwildcard = JNI_TRUE;
static const jint const_ergo_class = 0; // DEFAULT_POLICY

typedef jint JLI_Launch_func(int argc, char ** argv, /* main argc, argc */
        int jargc, const char** jargv,          /* java args */
        int appclassc, const char** appclassv,  /* app classpath */
        const char* fullversion,                /* full version defined */
        const char* dotversion,                 /* dot version defined */
        const char* pname,                      /* program name */
        const char* lname,                      /* launcher name */
        jboolean javaargs,                      /* JAVA_ARGS */
        jboolean cpwildcard,                    /* classpath wildcard*/
        jboolean javaw,                         /* windows-only javaw */
        jint ergo                               /* ergonomics class policy */
);

struct {
    sigset_t tracked_sigset;
    int pipe[2];
} abort_waiter_data;

_Noreturn extern void nominal_exit(int code, bool is_signal);

_Noreturn static void* abort_waiter_thread(void* extraArg) {
    pthread_sigmask(SIG_BLOCK, &abort_waiter_data.tracked_sigset, NULL);
    int signal;
    read(abort_waiter_data.pipe[0], &signal, sizeof(int));
    nominal_exit(signal, true);
}

_Noreturn static void abort_waiter_handler(int signal) {
    write(abort_waiter_data.pipe[1], &signal, sizeof(int));
    while(1) {}
}

static void abort_waiter_setup() {
    const static int tracked_signals[] = {SIGABRT};
    const static int ntracked = (sizeof(tracked_signals) / sizeof(tracked_signals[0]));
    struct sigaction sigactions[ntracked];
    sigemptyset(&abort_waiter_data.tracked_sigset);

    for (size_t i = 0; i < ntracked; i++)
    {
        sigaddset(&abort_waiter_data.tracked_sigset, tracked_signals[i]);
        sigactions[i].sa_handler = abort_waiter_handler;
    }

    if (pipe(abort_waiter_data.pipe) != 0)
    {
        printf("Failed to set up aborter pipe: %s\n", strerror(errno));
        return;
    }

    pthread_t waiter_thread; int result;

    if ((result = pthread_create(&waiter_thread, NULL, abort_waiter_thread, NULL)) != 0)
    {
        printf("Failed to start up waiter thread: %s", strerror(result));
        for(int i = 0; i < 2; i++) close(abort_waiter_data.pipe[i]);
        return;
    }

    for (size_t i = 0; i < ntracked; i++)
    {
        if (sigaction(tracked_signals[i], &sigactions[i], NULL) != 0)
        {
            printf("Failed to set signal hander for signal %i: %s", i, strerror(errno));
        }
    }
}

static jint launchJVM(int margc, char** margv) {
   HLOG("launchJVM enter argc=%d", margc);
   for (int i = 0; i < margc; i++) HLOG("argv[%d]=%s", i, margv[i] ? margv[i] : "(null)");
   void* libjli = dlopen("libjli.so", RTLD_LAZY | RTLD_GLOBAL);
   HLOG("dlopen libjli.so = %p err=[%s]", libjli, libjli ? "none" : dlerror());
   struct sigaction clean_sa;
   memset(&clean_sa, 0, sizeof (struct sigaction));

   for (int sigid = SIGHUP; sigid < NSIG; sigid++)
   {
       if (sigid == SIGSEGV)
           clean_sa.sa_handler = SIG_IGN;
       else clean_sa.sa_handler = SIG_DFL;

       sigaction(sigid, &clean_sa, NULL);
   }

   abort_waiter_setup();
   // Boardwalk: silence
   // LOGD("JLI lib = %x", (int)libjli);
   if (NULL == libjli)
   {
       LOG_TO_E("JLI lib = NULL: %s", dlerror());
       return -1;
   }
   LOG_TO_D("Found JLI lib");

   JLI_Launch_func *pJLI_Launch = (JLI_Launch_func *)dlsym(libjli, "JLI_Launch");
   HLOG("dlsym JLI_Launch = %p err=[%s]", (void *) pJLI_Launch, pJLI_Launch ? "none" : dlerror());
    // Boardwalk: silence
    // LOGD("JLI_Launch = 0x%x", *(int*)&pJLI_Launch);

   if (NULL == pJLI_Launch)
   {
       LOG_TO_E("JLI_Launch = NULL");
       return -1;
   }

   LOG_TO_D("Calling JLI_Launch");

   // JLI 的报错只写 stderr，进程一退就没了；转到应用缓存目录里的文件，跑完由应用读出来
   const char *tmpdir = getenv("TMPDIR");
   if (tmpdir != NULL) {
       char jli_log[512];
       snprintf(jli_log, sizeof(jli_log), "%s/jli.log", tmpdir);
       HLOG("redirecting JLI stdout/stderr to %s", jli_log);
       freopen(jli_log, "a", stdout);
       freopen(jli_log, "a", stderr);
   }
   HLOG("calling JLI_Launch");
   jint jli_result = pJLI_Launch(margc, margv,
                   0, NULL, // sizeof(const_jargs) / sizeof(char *), const_jargs,
                   0, NULL, // sizeof(const_appclasspath) / sizeof(char *), const_appclasspath,
                   FULL_VERSION,
                   DOT_VERSION,
                   *margv, // (const_progname != NULL) ? const_progname : *margv,
                   *margv, // (const_launcher != NULL) ? const_launcher : *margv,
                   (const_jargs != NULL) ? JNI_TRUE : JNI_FALSE,
                   const_cpwildcard, const_javaw, const_ergo_class);
   HLOG("JLI_Launch returned %d", (int) jli_result);
   return jli_result;
}

/* Sindbad: hand the Android runtime's JavaVM, a global ref, and the ANativeWindow of
 * a Surface to the in-process game JVM, which injects them into its own copy of
 * libSDL3 (see patches/mojosdl-inject-jni-window.patch). Each function captures the
 * JavaVM lazily from the calling env, so no JNI_OnLoad is needed. */
static JavaVM *sindbad_android_vm = NULL;

JNIEXPORT jlong JNICALL Java_git_mojo_sdl_HarnessBridge_nativeJavaVM(JNIEnv *env, jclass clazz) {
    if (sindbad_android_vm == NULL && env != NULL) {
        if ((*env)->GetJavaVM(env, &sindbad_android_vm) != JNI_OK) {
            return 0;
        }
    }
    return (jlong)(intptr_t)sindbad_android_vm;
}

JNIEXPORT jlong JNICALL Java_git_mojo_sdl_HarnessBridge_nativeGlobalRef(JNIEnv *env, jclass clazz, jobject object) {
    if (env == NULL || object == NULL) {
        return 0;
    }
    return (jlong)(intptr_t)(*env)->NewGlobalRef(env, object);
}

/* libandroid 没有链进 pojavexec，所以按符号取 ANativeWindow_fromSurface：
 * 不新增链接依赖，也就不用改 Android.mk。 */
typedef void *(*sindbad_anw_from_surface_fn)(JNIEnv *, jobject);

JNIEXPORT jlong JNICALL Java_git_mojo_sdl_HarnessBridge_nativeWindowFromSurface(JNIEnv *env, jclass clazz, jobject surface) {
    static sindbad_anw_from_surface_fn from_surface = NULL;

    if (env == NULL || surface == NULL) {
        return 0;
    }
    if (from_surface == NULL) {
        void *handle = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
        if (handle == NULL) {
            return 0;
        }
        from_surface = (sindbad_anw_from_surface_fn)dlsym(handle, "ANativeWindow_fromSurface");
        if (from_surface == NULL) {
            return 0;
        }
    }
    return (jlong)(intptr_t)from_surface(env, surface);
}

/* Sindbad: call the two injected SDL entry points from native code, with the C
 * prototype the compiler knows, instead of through a raw function pointer in Java.
 * The address comes from the JVM side (its own copy of libSDL3), so this always
 * targets the instance that will run SDL_Init. */
typedef jint (*sindbad_inject_jni_fn)(JavaVM *, jobject, jobject);
typedef jint (*sindbad_inject_window_fn)(void *);

JNIEXPORT jint JNICALL Java_com_sindbad_sdlharness_SdlNative_nativeInjectJni(
        JNIEnv *env, jclass clazz, jlong fn, jlong vm, jlong activityClass, jlong activity) {
    sindbad_inject_jni_fn call = (sindbad_inject_jni_fn)(intptr_t)fn;
    __android_log_print(ANDROID_LOG_INFO, "SDLHARNESS",
                        "[SDLHARNESS] nativeInjectJni fn=%p vm=%p class=%p activity=%p",
                        (void *)call, (void *)(intptr_t)vm, (void *)(intptr_t)activityClass,
                        (void *)(intptr_t)activity);
    if (call == NULL || vm == 0) {
        return -100;
    }
    return call((JavaVM *)(intptr_t)vm, (jobject)(intptr_t)activityClass, (jobject)(intptr_t)activity);
}

JNIEXPORT jint JNICALL Java_com_sindbad_sdlharness_SdlNative_nativeInjectWindow(
        JNIEnv *env, jclass clazz, jlong fn, jlong window) {
    sindbad_inject_window_fn call = (sindbad_inject_window_fn)(intptr_t)fn;
    __android_log_print(ANDROID_LOG_INFO, "SDLHARNESS",
                        "[SDLHARNESS] nativeInjectWindow fn=%p window=%p",
                        (void *)call, (void *)(intptr_t)window);
    if (call == NULL || window == 0) {
        return -100;
    }
    return call((void *)(intptr_t)window);
}

/* Sindbad: GL calls made through pointers from SDL_GL_GetProcAddress. The context
 * is SDL's; only the call needs a C prototype, because a float argument cannot be
 * passed correctly from Java through a raw pointer. */
typedef void (*sindbad_gl_clear_color_fn)(float, float, float, float);
typedef void (*sindbad_gl_clear_fn)(unsigned int);
typedef void (*sindbad_gl_viewport_fn)(int, int, int, int);
typedef const unsigned char *(*sindbad_gl_get_string_fn)(unsigned int);

JNIEXPORT void JNICALL Java_com_sindbad_sdlharness_SdlNative_nativeGlClearColor(
        JNIEnv *env, jclass clazz, jlong fn, jfloat r, jfloat g, jfloat b, jfloat a) {
    sindbad_gl_clear_color_fn call = (sindbad_gl_clear_color_fn)(intptr_t)fn;
    if (call != NULL) call(r, g, b, a);
}

JNIEXPORT void JNICALL Java_com_sindbad_sdlharness_SdlNative_nativeGlClear(
        JNIEnv *env, jclass clazz, jlong fn, jint mask) {
    sindbad_gl_clear_fn call = (sindbad_gl_clear_fn)(intptr_t)fn;
    if (call != NULL) call((unsigned int)mask);
}

JNIEXPORT void JNICALL Java_com_sindbad_sdlharness_SdlNative_nativeGlViewport(
        JNIEnv *env, jclass clazz, jlong fn, jint x, jint y, jint w, jint h) {
    sindbad_gl_viewport_fn call = (sindbad_gl_viewport_fn)(intptr_t)fn;
    if (call != NULL) call(x, y, w, h);
}

JNIEXPORT jstring JNICALL Java_com_sindbad_sdlharness_SdlNative_nativeGlGetString(
        JNIEnv *env, jclass clazz, jlong fn, jint name) {
    sindbad_gl_get_string_fn call = (sindbad_gl_get_string_fn)(intptr_t)fn;
    const unsigned char *value;
    if (call == NULL) return NULL;
    value = call((unsigned int)name);
    if (value == NULL) return NULL;
    return (*env)->NewStringUTF(env, (const char *)value);
}

JNIEXPORT jint JNICALL Java_com_oracle_dalvik_VMLauncher_launchJVM(JNIEnv *env, jclass clazz, jobjectArray argsArray) {
    jint res = 0;

    // Save dalvik JNIEnv pointer for JVM launch thread
    pojav_environ->dalvikJNIEnvPtr_ANDROID = env;

    if (argsArray == NULL)
    {
        LOG_TO_E("Args array null, returning");
        return 0;
    }

    int argc = (*env)->GetArrayLength(env, argsArray);
    char **argv = convert_to_char_array(env, argsArray);
    LOG_TO_D("Done processing args");

    HLOG("JNI launchJVM enter argc=%d", argc);
    res = launchJVM(argc, argv);

    HLOG("launchJVM returned %d", (int) res);
    if ((*env)->ExceptionCheck(env)) {
        HLOG("pending JNI exception after launch, describing it");
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    } else {
        HLOG("no pending JNI exception after launch");
    }

    LOG_TO_D("Going to free args");
    free_char_array(env, argsArray, argv);

    LOG_TO_D("Free done");
    return res;
}

/* Sindbad: the same four values and the same two injected SDL entry points as the harness
 * copies above, for the production game launch. The launcher process computes the pointers
 * and hands them to the game JVM as -Dsindbad.inject.*; the game JVM calls
 * nativeInjectJni/nativeInjectWindow against its own copy of libSDL3. */
JNIEXPORT jlong JNICALL Java_com_movtery_zalithlauncher_game_sdl_SdlPointers_nativeJavaVM(
        JNIEnv *env, jobject thiz) {
    if (sindbad_android_vm == NULL && env != NULL) {
        if ((*env)->GetJavaVM(env, &sindbad_android_vm) != JNI_OK) {
            return 0;
        }
    }
    return (jlong)(intptr_t)sindbad_android_vm;
}

JNIEXPORT jlong JNICALL Java_com_movtery_zalithlauncher_game_sdl_SdlPointers_nativeGlobalRef(
        JNIEnv *env, jobject thiz, jobject object) {
    if (env == NULL || object == NULL) {
        return 0;
    }
    return (jlong)(intptr_t)(*env)->NewGlobalRef(env, object);
}

JNIEXPORT jlong JNICALL Java_com_movtery_zalithlauncher_game_sdl_SdlPointers_nativeWindowFromSurface(
        JNIEnv *env, jobject thiz, jobject surface) {
    static sindbad_anw_from_surface_fn from_surface = NULL;

    if (env == NULL || surface == NULL) {
        return 0;
    }
    if (from_surface == NULL) {
        void *handle = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
        if (handle == NULL) {
            return 0;
        }
        from_surface = (sindbad_anw_from_surface_fn)dlsym(handle, "ANativeWindow_fromSurface");
        if (from_surface == NULL) {
            return 0;
        }
    }
    return (jlong)(intptr_t)from_surface(env, surface);
}

JNIEXPORT jint JNICALL Java_com_movtery_zalithlauncher_game_sdl_SdlPointers_nativeInjectJni(
        JNIEnv *env, jobject thiz, jlong fn, jlong vm, jlong activityClass, jlong activity) {
    sindbad_inject_jni_fn call = (sindbad_inject_jni_fn)(intptr_t)fn;
    __android_log_print(ANDROID_LOG_INFO, "SdlPointers",
                        "nativeInjectJni fn=%p vm=%p class=%p activity=%p",
                        (void *)call, (void *)(intptr_t)vm, (void *)(intptr_t)activityClass,
                        (void *)(intptr_t)activity);
    if (call == NULL || vm == 0) {
        return -100;
    }
    return call((JavaVM *)(intptr_t)vm, (jobject)(intptr_t)activityClass, (jobject)(intptr_t)activity);
}

JNIEXPORT jint JNICALL Java_com_movtery_zalithlauncher_game_sdl_SdlPointers_nativeInjectWindow(
        JNIEnv *env, jobject thiz, jlong fn, jlong window) {
    sindbad_inject_window_fn call = (sindbad_inject_window_fn)(intptr_t)fn;
    __android_log_print(ANDROID_LOG_INFO, "SdlPointers", "nativeInjectWindow fn=%p window=%p",
                        (void *)call, (void *)(intptr_t)window);
    if (call == NULL || window == 0) {
        return -100;
    }
    return call((void *)(intptr_t)window);
}

/* Sindbad: the same two entry points for the merged LWJGL jar's org.lwjgl.sdl.SdlInject. The game
 * JVM cannot load the app module's classes, so SDLInit injects through a class that ships in that
 * jar; the natives still live here, in libpojavexec, which SDLInit loads. */
JNIEXPORT jint JNICALL Java_org_lwjgl_sdl_SdlInject_nativeInjectJni(
        JNIEnv *env, jclass clazz, jlong fn, jlong vm, jlong activityClass, jlong activity) {
    sindbad_inject_jni_fn call = (sindbad_inject_jni_fn)(intptr_t)fn;
    __android_log_print(ANDROID_LOG_INFO, "SdlInject",
                        "nativeInjectJni fn=%p vm=%p class=%p activity=%p",
                        (void *)call, (void *)(intptr_t)vm, (void *)(intptr_t)activityClass,
                        (void *)(intptr_t)activity);
    if (call == NULL || vm == 0) {
        return -100;
    }
    return call((JavaVM *)(intptr_t)vm, (jobject)(intptr_t)activityClass, (jobject)(intptr_t)activity);
}

JNIEXPORT jint JNICALL Java_org_lwjgl_sdl_SdlInject_nativeInjectWindow(
        JNIEnv *env, jclass clazz, jlong fn, jlong window) {
    sindbad_inject_window_fn call = (sindbad_inject_window_fn)(intptr_t)fn;
    __android_log_print(ANDROID_LOG_INFO, "SdlInject", "nativeInjectWindow fn=%p window=%p",
                        (void *)call, (void *)(intptr_t)window);
    if (call == NULL || window == 0) {
        return -100;
    }
    return call((void *)(intptr_t)window);
}

/* Sindbad: call this copy of libSDL3's Java_git_mojo_sdl_SDLActivity_nativeSetupJNI with the
 * activity class global ref we already injected. That function is where MojoSDL registers
 * nativeAddTouch and the rest; JNI_OnLoad never runs for a dlopen-ed library. */
typedef void (*sindbad_setup_jni_fn)(JNIEnv *, jclass);

JNIEXPORT jint JNICALL Java_org_lwjgl_sdl_SdlInject_nativeCallSetupJni(
        JNIEnv *env, jclass clazz, jlong fn, jlong activityClass) {
    sindbad_setup_jni_fn call = (sindbad_setup_jni_fn)(intptr_t)fn;
    __android_log_print(ANDROID_LOG_INFO, "SdlInject",
                        "nativeCallSetupJni fn=%p class=%p", (void *)call, (void *)(intptr_t)activityClass);
    if (call == NULL || activityClass == 0 || env == NULL) {
        return -100;
    }
    /* 不能在调用者的 env 上跑：这次调用来自 SDLInit 的静态初始化块，那一刻线程是
     * _thread_in_vm（hs_err 里写得很清楚：Current thread "Render thread" [_thread_in_vm]，
     * 栈是 libjvm -> libjvm -> Java_git_mojo_sdl_SDLActivity_nativeSetupJNI）。
     * RegisterNatives/FindClass 这类 JNI 函数在这个状态里调用会让 JVM 直接崩。
     * 所以另起一个 native 线程挂上去，在 _thread_in_native 状态下做注册。 */
    JavaVM *jvm = NULL;
    if ((*env)->GetJavaVM(env, &jvm) != JNI_OK || jvm == NULL) {
        return -101;
    }
    JNIEnv *attached = NULL;
    if ((*jvm)->AttachCurrentThread(jvm, &attached, NULL) != JNI_OK || attached == NULL) {
        return -102;
    }
    call(attached, (jclass)(intptr_t)activityClass);
    (*jvm)->DetachCurrentThread(jvm);
    return 0;
}
