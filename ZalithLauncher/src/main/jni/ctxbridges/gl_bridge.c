#include <EGL/egl.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <string.h>
#include <malloc.h>
#include <stdlib.h>
#include <dlfcn.h>
#include <stdbool.h>
#include <environ/environ.h>
#include <unistd.h>
#include "gl_bridge.h"
#include <mojoexec.h>
void mojoexec_bridge_prepare(void);
int mojoexec_bridge_is_wrapping(void);
#include "egl_loader.h"
#include "logger/logger.h"
#include "../frame_marker.h"
#include "../frame_times.h"

/* EGL 1.5 core plus the KHR spellings LTW parses. egl.h on the NDK does not
 * always carry these, and the values are fixed by the specification. */
#ifndef EGL_CONTEXT_MAJOR_VERSION_KHR
#define EGL_CONTEXT_MAJOR_VERSION_KHR 0x3098
#endif
#ifndef EGL_CONTEXT_MINOR_VERSION_KHR
#define EGL_CONTEXT_MINOR_VERSION_KHR 0x30FB
#endif
#ifndef EGL_CONTEXT_OPENGL_FORWARD_COMPATIBLE
#define EGL_CONTEXT_OPENGL_FORWARD_COMPATIBLE 0x30FD
#endif

//
// Created by maks on 17.09.2022.
//

static const char* g_LogTag = "GLBridge";
static __thread gl_render_window_t* currentBundle;
static EGLDisplay g_EglDisplay;

/*
 * 最后一个真实窗口的尺寸。窗口被系统收走（切到后台、分屏、旋转）时绘制落到 pbuffer 上，
 * 而游戏问"画面多大"这条路是从当前 surface 上查出来的（见 gl4esi_get_display_dimensions）：
 * 落到 1x1 的 pbuffer 上就答 1x1，游戏于是把渲染目标缩到 1x1，回到前台时又通常没有尺寸
 * 变化事件来纠正它。记住窗口最后一次真实的尺寸，窗口不在时按它回答。
 */
static int32_t g_last_drawable_width = 1;
static int32_t g_last_drawable_height = 1;

static EGLBoolean bridge_eglMakeCurrent(EGLDisplay dpy, EGLSurface draw, EGLSurface read, EGLContext ctx) {
    if (sfpew_eglMakeCurrent_p != NULL) return sfpew_eglMakeCurrent_p(dpy, draw, read, ctx);
    return eglMakeCurrent_p(dpy, draw, read, ctx);
}

static EGLBoolean bridge_eglSwapBuffers(EGLDisplay dpy, EGLSurface draw) {
    if (sfpew_eglSwapBuffers_p != NULL) return sfpew_eglSwapBuffers_p(dpy, draw);
    return eglSwapBuffers_p(dpy, draw);
}

static EGLContext bridge_eglCreateContext(EGLDisplay dpy, EGLConfig config, EGLContext share_list,
                                          const EGLint *attrib_list) {
    if (sfpew_eglCreateContext_p != NULL)
        return sfpew_eglCreateContext_p(dpy, config, share_list, attrib_list);
    return eglCreateContext_p(dpy, config, share_list, attrib_list);
}

bool gl_init() {
    mojoexec_bridge_prepare();
    dlsym_EGL();
    g_EglDisplay = EGL_NO_DISPLAY;

    /*
     * A wrapping EGL (LTW) forwards createContext to the EGL it wraps, so the
     * display has to be valid for the wrapped EGL, not just for the wrapper.
     * Ask the wrapped EGL (the handle mojoexec exposes) for the platform
     * display, as their egl_context.c does, and fall back to the legacy call.
     */
    if (mojoexec_bridge_is_wrapping())
    {
        void* host = mojoexec_acq_egl_handle();
        if (host != NULL)
        {
            typedef EGLDisplay (*get_platform_display_fn)(EGLenum, void*, const EGLint*);
            get_platform_display_fn get_platform_display =
                    (get_platform_display_fn) dlsym(host, "eglGetPlatformDisplayEXT");
            if (get_platform_display != NULL)
            {
                g_EglDisplay = get_platform_display(0x3141 /* EGL_PLATFORM_ANDROID_KHR */,
                                                    EGL_DEFAULT_DISPLAY, NULL);
                __android_log_print(ANDROID_LOG_INFO, "SindbadExec",
                                    "display: host platform(android)=%p", (void*) g_EglDisplay);
            }
        }
    }
    if (g_EglDisplay == EGL_NO_DISPLAY)
    {
        g_EglDisplay = eglGetDisplay_p(EGL_DEFAULT_DISPLAY);
        __android_log_print(ANDROID_LOG_INFO, "SindbadExec",
                            "display: eglGetDisplay=%p", (void*) g_EglDisplay);
    }


    if (g_EglDisplay == EGL_NO_DISPLAY)
    {
        __android_log_print(ANDROID_LOG_ERROR, g_LogTag, "%s",
                            "eglGetDisplay_p(EGL_DEFAULT_DISPLAY) returned EGL_NO_DISPLAY");
        return false;
    }
    /*
     * A wrapping EGL (LTW) keeps its own display state and forwards context
     * creation to the EGL it wraps, which has a display state of its own. Only
     * the wrapper gets initialized by the call above, so the wrapped one answers
     * EGL_NOT_INITIALIZED (0x3000) to every eglCreateContext. Initialize it too.
     */
    {
        void* wrapped = mojoexec_acq_egl_handle();
        if (wrapped != NULL)
        {
            /* dlsym, not eglGetProcAddress: eglGetProcAddress only promises
             * extension functions, and some drivers return junk for a core name
             * (that junk was called and crashed gl_init in run 52056355372). */
            typedef EGLBoolean (*egl_initialize_fn)(EGLDisplay, EGLint*, EGLint*);
            egl_initialize_fn wrapped_initialize =
                    (egl_initialize_fn) dlsym(wrapped, "eglInitialize");
            __android_log_print(ANDROID_LOG_INFO, "SindbadExec",
                                "wrapped EGL handle=%p eglInitialize=%p",
                                wrapped, (void*) wrapped_initialize);
            if (wrapped_initialize != NULL)
            {
                EGLint major = 0, minor = 0;
                EGLBoolean ok = wrapped_initialize(g_EglDisplay, &major, &minor);
                __android_log_print(ANDROID_LOG_INFO, "SindbadExec",
                                    "wrapped EGL initialize ok=%d version=%d.%d err=%04x",
                                    ok, major, minor, ok ? 0 : eglGetError_p());
            }
        }
    }
    if (eglInitialize_p(g_EglDisplay, 0, 0) != EGL_TRUE)
    {
        __android_log_print(ANDROID_LOG_ERROR, g_LogTag, "eglInitialize_p() failed: %04x",
                            eglGetError_p());
        return false;
    }

    return true;
}

gl_render_window_t* gl_get_current() {
    return currentBundle;
}

static void gl4esi_get_display_dimensions(int* width, int* height) {
    if (currentBundle == NULL) goto zero;
    /* 窗口不在（画到 pbuffer 上）时按窗口最后真实的尺寸回答：说 1x1 会让游戏把渲染目标
     * 缩到 1x1，而回到前台时通常没有尺寸变化事件来纠正它。 */
    if (currentBundle->nativeSurface == NULL) {
        *width = g_last_drawable_width;
        *height = g_last_drawable_height;
        return;
    }
    EGLSurface surface = currentBundle->surface;
    EGLBoolean result_width = eglQuerySurface_p(g_EglDisplay, surface, EGL_WIDTH, width);
    EGLBoolean result_height = eglQuerySurface_p(g_EglDisplay, surface, EGL_HEIGHT, height);
    if (!result_width || !result_height) goto zero;
    return;

    zero:
    *width = 0;
    *height = 0;
}

#ifndef EGL_OPENGL_ES3_BIT
#define EGL_OPENGL_ES3_BIT 0x0040
#endif

gl_render_window_t* gl_init_context(gl_render_window_t *share) {
    gl_render_window_t* bundle = malloc(sizeof(gl_render_window_t));
    memset(bundle, 0, sizeof(gl_render_window_t));
    // 请求的版本先读出来：config 和 context 必须是同一个版本，以前 config 死写 ES2
    const char *libgl_es_str = getenv("LIBGL_ES");
    int libgl_es = libgl_es_str != NULL ? (int) strtol(libgl_es_str, NULL, 0) : 2;
    if (libgl_es < 0 || libgl_es > INT16_MAX) libgl_es = 2;
    /* A renderer that asked for a forced GLES context through mojoexec wins
     * over the environment: it needs the context it can actually drive. */
    if (mojoexec_renderspec.force_gles_context) {
        if (mojoexec_renderspec.override_major_version > 0)
            libgl_es = mojoexec_renderspec.override_major_version;
        printf("EGLBridge: mojoexec forces a GLES %d context\n", libgl_es);
    }
    EGLint egl_attributes[] = { EGL_BLUE_SIZE, 8,
                    EGL_GREEN_SIZE, 8,
                    EGL_RED_SIZE, 8,
                    EGL_ALPHA_SIZE, 8,
                    EGL_DEPTH_SIZE, 24,
                    EGL_SURFACE_TYPE,
                    EGL_WINDOW_BIT|EGL_PBUFFER_BIT,
                    EGL_RENDERABLE_TYPE,
                    libgl_es >= 3 ? EGL_OPENGL_ES3_BIT : EGL_OPENGL_ES2_BIT,
                    EGL_NONE
                    };
    EGLint num_configs = 0;

    if (eglChooseConfig_p(g_EglDisplay, egl_attributes, NULL, 0, &num_configs) != EGL_TRUE)
    {
        __android_log_print(ANDROID_LOG_ERROR, g_LogTag, "eglChooseConfig_p() failed: %04x",
                            eglGetError_p());
        free(bundle);
        return NULL;
    }

    if (num_configs == 0)
    {
        __android_log_print(ANDROID_LOG_ERROR, g_LogTag, "%s",
                            "eglChooseConfig_p() found no matching config");
        free(bundle);
        return NULL;
    }

    eglChooseConfig_p(g_EglDisplay, egl_attributes, &bundle->config, 1, &num_configs);
    eglGetConfigAttrib_p(g_EglDisplay, bundle->config, EGL_NATIVE_VISUAL_ID, &bundle->format);

    {
        EGLBoolean bindResult;

        if (!mojoexec_renderspec.force_gles_context &&
            !strncmp(getenv("POJAV_RENDERER"), "opengles3_desktopgl", 19))
        {
            printf("EGLBridge: Binding to OpenGL\n");
            bindResult = eglBindAPI_p(EGL_OPENGL_API);
        } else {
            printf("EGLBridge: Binding to OpenGL ES\n");
            bindResult = eglBindAPI_p(EGL_OPENGL_ES_API);
        }
        if (!bindResult) printf("EGLBridge: bind failed: %p\n", eglGetError_p());
    }

    __android_log_print(ANDROID_LOG_INFO, "SindbadExec",
                        "context: display=%p config=%p es=%d force=%d",
                        (void*) g_EglDisplay, (void*) bundle->config, libgl_es,
                        mojoexec_renderspec.force_gles_context);
    /* A wrapping renderer that asked for a forced GLES context gets the request
     * its own parser expects. LTW reads EGL_CONTEXT_CLIENT_VERSION (0x3098) as
     * EGL_CONTEXT_MAJOR_VERSION (same value) and then refuses any 3.0 request
     * that does not carry the forward-compatible flag, so it never reaches the
     * EGL it wraps. Spell it out for them.
     *
     * Every other renderer keeps exactly the request it got before this change:
     * EGL_CONTEXT_CLIENT_VERSION and nothing else. MobileGlues and the rest must
     * not see a new attribute, so this branch is the only place the wrapper
     * shape is built. */
    EGLint egl_context_attributes[8];
    int attrib_count = 0;
    if (mojoexec_renderspec.force_gles_context && libgl_es >= 3)
    {
        egl_context_attributes[attrib_count++] = EGL_CONTEXT_MAJOR_VERSION_KHR;
        egl_context_attributes[attrib_count++] = libgl_es;
        egl_context_attributes[attrib_count++] = EGL_CONTEXT_MINOR_VERSION_KHR;
        egl_context_attributes[attrib_count++] = 0;
        egl_context_attributes[attrib_count++] = EGL_CONTEXT_OPENGL_FORWARD_COMPATIBLE;
        egl_context_attributes[attrib_count++] = EGL_TRUE;
        egl_context_attributes[attrib_count++] = EGL_NONE;
        __android_log_print(ANDROID_LOG_INFO, "SindbadExec",
                            "context attributes: wrapper major=%d minor=0 fc=1",
                            libgl_es);
    }
    else
    {
        egl_context_attributes[attrib_count++] = EGL_CONTEXT_CLIENT_VERSION;
        egl_context_attributes[attrib_count++] = libgl_es;
        egl_context_attributes[attrib_count++] = EGL_NONE;
    }
    bundle->context = bridge_eglCreateContext(g_EglDisplay, bundle->config, share == NULL ? EGL_NO_CONTEXT : share->context, egl_context_attributes);

    if (bundle->context == EGL_NO_CONTEXT)
    {
        EGLint egl_err = eglGetError_p();
        const char *renderer = getenv("POJAV_RENDERER");
        __android_log_print(ANDROID_LOG_ERROR, g_LogTag, "bridge_eglCreateContext() finished with error: %04x",
                            egl_err);

        /* A renderer that cannot get a context used to end as a black frame with
         * the reason buried in a driver error code. Say what happened, in the
         * log the user copies, and name what they can do about it. */
        LOG_TO_E("RENDERER-CONTEXT-FAILED %s eglCreateContext error=0x%04x (GLES %d)",
                 renderer != NULL ? renderer : "(none)", egl_err, libgl_es);
        if (egl_err == 0x3005) /* EGL_BAD_ATTRIBUTE */
        {
            LOG_TO_E("This renderer asked for an OpenGL ES context with an explicit "
                     "major/minor version (EGL_CONTEXT_MAJOR_VERSION/MINOR_VERSION) and "
                     "this device's EGL refused those attributes. The renderer cannot "
                     "start here. Choose another renderer in the launcher settings.");
        }
        else if (egl_err == 0x3000) /* EGL_NOT_INITIALIZED */
        {
            LOG_TO_E("The EGL display was not initialised when this renderer asked for "
                     "a context. The renderer cannot start here. Choose another renderer "
                     "in the launcher settings.");
        }
        else
        {
            LOG_TO_E("The renderer could not create a graphics context (EGL error "
                     "0x%04x). Choose another renderer in the launcher settings.",
                     egl_err);
        }
        free(bundle);
        return NULL;
    }
    frame_marker_touch("context-created");
    return bundle;
}

void gl_swap_surface(gl_render_window_t* bundle) {
    // 有新 Surface 待切换，这里直接切换
    if (bundle->newNativeSurface != NULL)
    {
        __android_log_print(ANDROID_LOG_ERROR, g_LogTag, "Switching to new native surface");
        bundle->nativeSurface = bundle->newNativeSurface;
        bundle->newNativeSurface = NULL;
        ANativeWindow_acquire(bundle->nativeSurface);
        ANativeWindow_setBuffersGeometry(bundle->nativeSurface, 0, 0, bundle->format);
        int32_t windowWidth = ANativeWindow_getWidth(bundle->nativeSurface);
        int32_t windowHeight = ANativeWindow_getHeight(bundle->nativeSurface);
        if (windowWidth > 0 && windowHeight > 0) {
            g_last_drawable_width = windowWidth;
            g_last_drawable_height = windowHeight;
        }
        bundle->surface = eglCreateWindowSurface_p(g_EglDisplay, bundle->config, bundle->nativeSurface, NULL);
        __android_log_print(ANDROID_LOG_INFO, g_LogTag,
                            "SURFACE-WINDOW %dx%d surface=%p",
                            g_last_drawable_width, g_last_drawable_height, (void*) bundle->surface);
        return;
    }

    /*
     * In some cases (see MinecraftGLSurface.start(), android kills the surface automatically for
     * us, if we try to release/destroy it, we SIGSEGV. Check if we are -19x-19 or some other
     * invalid value and skip the release because Android decided to handle releasing it for us.
     * This goes against every piece of documentation I have ever seen but who actually reads those?
     *
     * Some drivers take forever to properly destroy the surface, they do it part at a time or
     * some other garbage while SIGSEGVing us if we try releasing while they're in the middle of
     * turning the surface dead. This makes the width and height make it look valid when it actually
     * isn't so we wait for them and hope there is no race condition of both us and Android trying
     * to release the surface. This seems driver dependent as AVD and Waydroid do not need 0.75s
     * to set the bloody height and width to their proper values. They just do it, instantly.
     */
    usleep(750000); // An overkill amount of time to wait for a surface to finish dying
    int32_t nativeWindowWidth = ANativeWindow_getWidth(pojav_environ->pojavWindow);
    int32_t nativeWindowHeight = ANativeWindow_getHeight(pojav_environ->pojavWindow);
    if ((nativeWindowWidth > 0) || (nativeWindowHeight > 0)) {
        __android_log_print(ANDROID_LOG_INFO, g_LogTag, "Native surface dimensions (%d x %d)\n",
                            nativeWindowWidth, nativeWindowHeight);
        if (bundle->nativeSurface != NULL) {
            ANativeWindow_release(bundle->nativeSurface);
        }
        if (bundle->surface != NULL) eglDestroySurface_p(g_EglDisplay, bundle->surface);
    } else {
        __android_log_print(ANDROID_LOG_WARN, g_LogTag,
                            "Native surface dimensions (%d x %d) are invalid! Assuming android has already released window.\n",
                            nativeWindowWidth, nativeWindowHeight);
    }

    // 无新窗口可用，回退到 1x1 pbuffer：后台期间屏幕上什么都不需要，代价也降到最低。
    // 游戏问尺寸时不会拿到这个 1x1，见 gl4esi_get_display_dimensions。
    __android_log_print(ANDROID_LOG_INFO, g_LogTag,
                        "SURFACE-PBUFFER 1x1 (no window), reporting %dx%d to the game",
                        g_last_drawable_width, g_last_drawable_height);
    bundle->nativeSurface = NULL;
    const EGLint pbuffer_attrs[] = {EGL_WIDTH, 1 , EGL_HEIGHT, 1, EGL_NONE};
    bundle->surface = eglCreatePbufferSurface_p(g_EglDisplay, bundle->config, pbuffer_attrs);
}

void gl_make_current(gl_render_window_t* bundle) {

    if (bundle == NULL)
    {
        if (bridge_eglMakeCurrent(g_EglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT))
        {
            currentBundle = NULL;
        }
        return;
    }

    bool hasSetMainWindow = false;
    if (pojav_environ->mainWindowBundle == NULL)
    {
        pojav_environ->mainWindowBundle = (basic_render_window_t*)bundle;
        __android_log_print(ANDROID_LOG_INFO, g_LogTag, "Main window bundle is now %p", pojav_environ->mainWindowBundle);
        pojav_environ->mainWindowBundle->newNativeSurface = pojav_environ->pojavWindow;
        hasSetMainWindow = true;
    }

    if (bundle->surface == NULL)
        gl_swap_surface(bundle);

    if (bridge_eglMakeCurrent(g_EglDisplay, bundle->surface, bundle->surface, bundle->context))
    {
        currentBundle = bundle;
    } else {
        if (hasSetMainWindow)
        {
            pojav_environ->mainWindowBundle->newNativeSurface = NULL;
            gl_swap_surface((gl_render_window_t*)pojav_environ->mainWindowBundle);
            pojav_environ->mainWindowBundle = NULL;
        }
        __android_log_print(ANDROID_LOG_ERROR, g_LogTag, "eglMakeCurrent returned with error: %04x", eglGetError_p());
    }

}

void gl_swap_buffers() {
    /* The launcher cannot see these frames, so judge them here (see
     * frame_marker.c) and leave the verdict where it can read it. */
    if (currentBundle != NULL && currentBundle->surface != NULL)
        frame_marker_on_swap(pojav_environ->savedWidth, pojav_environ->savedHeight);
    /* 量帧间隔用；SINDBAD_FRAME_TIMES 没设就什么都不做 */
    frame_times_on_swap();

    if (currentBundle->state == STATE_RENDERER_NEW_WINDOW)
    {
        bridge_eglMakeCurrent(g_EglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        gl_swap_surface(currentBundle);
        bridge_eglMakeCurrent(g_EglDisplay, currentBundle->surface, currentBundle->surface, currentBundle->context);
        currentBundle->state = STATE_RENDERER_ALIVE;
    }

    if (currentBundle->surface != NULL)
        if (!bridge_eglSwapBuffers(g_EglDisplay, currentBundle->surface) && eglGetError_p() == EGL_BAD_SURFACE)
        {
            bridge_eglMakeCurrent(g_EglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            currentBundle->newNativeSurface = NULL;
            gl_swap_surface(currentBundle);
            bridge_eglMakeCurrent(g_EglDisplay, currentBundle->surface, currentBundle->surface, currentBundle->context);
            // 清理过期状态，避免下一帧重复进入 gl_swap_surface 导致回退到 1×1 pbuffer
            if (currentBundle->nativeSurface != NULL && currentBundle->state == STATE_RENDERER_NEW_WINDOW) {
                currentBundle->state = STATE_RENDERER_ALIVE;
            }
            __android_log_print(ANDROID_LOG_INFO, g_LogTag, "The window has died, awaiting window change");
        }

}

void gl_setup_window() {
    if (pojav_environ->mainWindowBundle != NULL)
    {
        __android_log_print(ANDROID_LOG_INFO, g_LogTag, "Main window bundle is not NULL, changing state");
        pojav_environ->mainWindowBundle->state = STATE_RENDERER_NEW_WINDOW;
        pojav_environ->mainWindowBundle->newNativeSurface = pojav_environ->pojavWindow;
    }
}

void gl_swap_interval(int swapInterval) {
    eglSwapInterval_p(g_EglDisplay, swapInterval);
}

JNIEXPORT void JNICALL
Java_org_lwjgl_opengl_PojavRendererInit_nativeInitGl4esInternals(JNIEnv *env, jclass clazz,
                                                            jobject function_provider) {
    __android_log_print(ANDROID_LOG_INFO, g_LogTag, "GL4ES internals initializing...");
    jclass funcProviderClass = (*env)->GetObjectClass(env, function_provider);
    jmethodID method_getFunctionAddress = (*env)->GetMethodID(env, funcProviderClass, "getFunctionAddress", "(Ljava/lang/CharSequence;)J");
#define GETSYM(N) ((*env)->CallLongMethod(env, function_provider, method_getFunctionAddress, (*env)->NewStringUTF(env, N)));

    void (*set_getmainfbsize)(void (*new_getMainFBSize)(int* width, int* height)) = (void*)GETSYM("set_getmainfbsize");
    if(set_getmainfbsize != NULL) {
        __android_log_print(ANDROID_LOG_INFO, g_LogTag, "GL4ES internals initialized dimension callback");
        set_getmainfbsize(gl4esi_get_display_dimensions);
    }

#undef GETSYM
}

