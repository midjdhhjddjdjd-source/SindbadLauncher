/*
 * IMPORTANT for anyone reading this later: the game-side libSDL3 must be loaded
 * only by ART's System.loadLibrary in the :game process. Anything that dlopen()s
 * the APK copy first - our old loadSdlApis() diagnostic did exactly that - creates
 * the mapping without JNI_OnLoad, so SDL's Java layer never gets a JavaVM and the
 * game dies with "Failed, there is no JavaVM" inside libSDL3. With this file as
 * upstream ships it, there is one mapping, ART registers it, and 26.4.1 runs
 * (run 51986975917).
 */
// SDL JNI_OnLoad isolation for the embedded game JVM.
// Reference: https://github.com/AngelAuraMC/Amethyst-Android/commit/e4c79084d

#include <dlfcn.h>
#include <android/log.h>
#include <unistd.h>
#include <jni.h>
#include <bytehook.h>
#include <stdlib.h>
#include <string.h>

#include "environ/environ.h"
#include "logger/logger.h"
#include "sdl_hook.h"
#include "utils.h"

typedef void *(*dlsym_func_t)(void *handle, const char *symbol);
typedef jint (*jni_on_load_func_t)(JavaVM *vm, void *reserved);

typedef bytehook_stub_t (*bytehook_hook_all_fn)(const char *callee_path_name, const char *symbol,
                                                  void *new_func, bytehook_hooked_t hooked, void *hooked_arg);

static void *sdlHandle;
static jni_on_load_func_t originalSdlJniOnLoad;

static jint isolatedSdlJniOnLoad(JavaVM *vm, void *reserved) {
    if (originalSdlJniOnLoad != NULL && pojav_environ->dalvikJavaVMPtr == vm) {
        return originalSdlJniOnLoad(vm, reserved);
    }
    return JNI_VERSION_1_4;
}

static void *customDlsym(void *handle, const char *symbol) {
    void *result = BYTEHOOK_CALL_PREV(customDlsym, dlsym_func_t, handle, symbol);
    BYTEHOOK_POP_STACK();
    if (sdlHandle == NULL) {
        sdlHandle = dlopen("libSDL3.so", RTLD_LOCAL | RTLD_NOW);
    }
    if (sdlHandle != NULL && handle == sdlHandle && symbol != NULL && strcmp(symbol, "JNI_OnLoad") == 0) {
        originalSdlJniOnLoad = (jni_on_load_func_t) result;
        result = (void *) isolatedSdlJniOnLoad;
    }
    // LWJGL 的 org.lwjgl.sdl 绑定等消费方经 dlsym 解析 SDL 函数指针后直接调用，
    // hook_all 的 GOT 导入补丁拦截不到；在解析出口统一换成 sdl_hook 的 dlsym 层代理
    if (result != NULL && symbol != NULL) {
        void *proxy = sdlDlsymProxy(symbol, result);
        if (proxy != NULL) {
            LOG_TO_I("SDL_Hook: dlsym proxy for %s", symbol);
            result = proxy;
        }
    }
    return result;
}

/*
 * 本地加的诊断（不属于 a82ffd63）：记录 :game 进程里每一次 dlopen("libSDL3...")，
 * 连同调用者所在的库。目的只有一个——看清这份 libSDL3 是谁先打开的、在什么上下文里打开的，
 * 从而判断它为什么没有 JavaVM。只对 libSDL3 打日志，平时没有输出。
 */
typedef void *(*dlopen_func_t)(const char *, int);

static __thread bool inSdlDlopenHook = false;

static void *customDlopen(const char *filename, int flags) {
    void *result = BYTEHOOK_CALL_PREV(customDlopen, dlopen_func_t, filename, flags);
    BYTEHOOK_POP_STACK();
    if (inSdlDlopenHook) return result;
    if (filename != NULL && strstr(filename, "libSDL3") != NULL) {
        inSdlDlopenHook = true;
        Dl_info info;
        void *caller = __builtin_return_address(0);
        const char *lib = "?";
        unsigned long off = 0;
        if (caller != NULL && dladdr(caller, &info) && info.dli_fname != NULL) {
            lib = info.dli_fname;
            off = (unsigned long) ((const char *) caller - (const char *) info.dli_fbase);
        }
        __android_log_print(ANDROID_LOG_INFO, "SDLDLOPEN",
                            "pid=%d dlopen(%s, 0x%x) -> %p caller=%s+0x%lx raw=%p",
                            (int) getpid(), filename, flags, result, lib, off, caller);
        inSdlDlopenHook = false;
    }
    return result;
}

void create_sdl_dlopen_hooks(bytehook_hook_all_fn hookAll) {
    if (hookAll == NULL) return;
    hookAll(NULL, "dlsym", (void *) customDlsym, NULL, NULL);
    hookAll(NULL, "dlopen", (void *) customDlopen, NULL, NULL);
}