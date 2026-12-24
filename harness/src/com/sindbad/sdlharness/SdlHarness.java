package com.sindbad.sdlharness;

import org.lwjgl.sdl.SDL;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;

/**
 * Smallest proof that SDL3 can be driven from inside the game JVM:
 * init video, create a window on the launcher's Surface, push and poll one event, quit.
 * Prints one [SDLHARNESS] line per step so the CI log alone says where it stopped.
 */
public final class SdlHarness {
    private static void log(String message) {
        System.out.println("[SDLHARNESS] " + message);
        System.out.flush();
    }

    /**
     * 进程里 libSDL3 被映射成了几个可执行区段：两次 dlopen 会得到两个独立的库实例，
     * 每个实例有自己的 mJavaVM/mActivityClass 静态变量，只有 setupJNI 过的那个是好的。
     * 数不同的 r-xp 基址，比看行数更能说明问题。
     */
    private static void logSdlMaps(String label) {
        try {
            java.util.List<String> maps = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("/proc/self/maps"));
            java.util.Set<String> bases = new java.util.TreeSet<>();
            int lines = 0;
            for (String line : maps) {
                if (!line.contains("libSDL3")) continue;
                lines++;
                log("map " + label + "| " + line);
                String[] parts = line.trim().split("\\s+");
                if (parts.length > 1 && parts[1].equals("r-xp")) {
                    bases.add(parts[0].split("-")[0]);
                }
            }
            log("maps " + label + ": " + lines + " line(s), distinct exec bases=" + bases.size() + " " + bases);
        } catch (Throwable t) {
            log("maps " + label + " failed: " + t);
        }
    }

    private static long propLong(String key) {
        String value = System.getProperty(key);
        if (value == null || value.isEmpty()) return 0L;
        try {
            return Long.decode(value.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 把 ART 给的 JavaVM、activity 类和 ANativeWindow 交给这一份 libSDL3。 */
    private static void injectFromProperties() {
        long vm = propLong("sindbad.inject.vm");
        long clazz = propLong("sindbad.inject.clazz");
        long activity = propLong("sindbad.inject.activity");
        long window = propLong("sindbad.inject.window");
        log("inject values vm=" + vm + " class=" + clazz + " activity=" + activity + " window=" + window);

        long fnJni = SDL.getLibrary().getFunctionAddress("SDL_Android_InjectJNI");
        long fnWin = SDL.getLibrary().getFunctionAddress("SDL_Android_InjectWindow");
        log("inject symbols jni=" + fnJni + " window=" + fnWin);

        if (fnJni == 0L) {
            log("RESULT FAIL inject: SDL_Android_InjectJNI is not exported by this libSDL3");
            return;
        }
        if (vm == 0L || clazz == 0L) {
            log("RESULT FAIL inject: missing vm or class pointer");
            return;
        }
        // 通过我们自己 native 里的 shim 调用：C 原型由编译器保证，Java 只传 long。
        // 直接拿函数地址从 Java 调是上一轮崩在 pc=0x2826 的原因（参数被截断）。
        boolean shim = false;
        String pojavexec = System.getProperty("sindbad.pojavexec");
        if (pojavexec != null && !pojavexec.isEmpty()) {
            try {
                com.sindbad.sdlharness.SdlNative.load(pojavexec);
                shim = true;
                log("inject shim loaded from " + pojavexec);
            } catch (Throwable t) {
                log("inject shim load failed: " + t);
            }
        }

        if (shim) {
            log("SDL_Android_InjectJNI rc=" + com.sindbad.sdlharness.SdlNative.nativeInjectJni(fnJni, vm, clazz, activity));
            if (fnWin != 0L && window != 0L) {
                log("SDL_Android_InjectWindow rc="
                    + com.sindbad.sdlharness.SdlNative.nativeInjectWindow(fnWin, window));
            }
        } else {
            log("RESULT FAIL inject: no native shim (sindbad.pojavexec missing), refusing to call a raw pointer from Java");
            return;
        }

        long fnEnv = SDL.getLibrary().getFunctionAddress("SDL_GetAndroidJNIEnv");
        if (fnEnv != 0L) {
            long env = JNI.invokeP(fnEnv);
            log("SDL_GetAndroidJNIEnv=" + env + (env == 0L ? " (NULL)" : " (non-null)"));
        } else {
            log("SDL_GetAndroidJNIEnv is not exported");
        }
    }

    public static void main(String[] args) {
        int step = 0;
        try {
            log("start java=" + System.getProperty("java.version")
                + " sdl=" + System.getProperty("org.lwjgl.sdl.libname"));

            logSdlMaps("before-load");

            // 先让进程拿到应用自己那份 libSDL3.so：ART 那边的 SDLActivity 已经 dlopen 过它，
            // 并在这个实例上跑过 nativeSetupJNI（mJavaVM、mActivityClass 都在这里）。
            // 只要 LWJGL 之后按路径 dlopen 解析到同一个实例，那张 JNI 表就跟着来。
            try {
                System.loadLibrary("SDL3");
                log("System.loadLibrary(SDL3) ok, java.library.path=" + System.getProperty("java.library.path"));
            } catch (Throwable t) {
                log("System.loadLibrary(SDL3) failed: " + t);
            }
            logSdlMaps("after-load");

            // JVM 自己 dlopen 的那份 libSDL3 从来没有跑过 nativeSetupJNI，缺的就是 JavaVM、
            // activity 类和窗口。三个值由 ART 那边算好，通过 -D 传进来，这里注入。
            injectFromProperties();

            // 从普通 Java main 里驱动 SDL：必须先告诉 SDL 主函数已就绪，否则 SDL_Init 会直接拒绝。
            // 我们的 LWJGL 绑定没有包 SDL_SetMainReady，所以按符号地址直接调用。
            long mainReady = SDL.getLibrary().getFunctionAddress("SDL_SetMainReady");
            logSdlMaps("after-lwjgl-load");
            log("SDL_SetMainReady addr=" + mainReady);
            if (mainReady != 0L) {
                JNI.invokeV(mainReady);
                log("SDL_SetMainReady called");
            }

            step = 1;
            boolean initialised = SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO);
            log("step=init ok=" + initialised + " error=[" + SDLError.SDL_GetError() + "]");
            if (!initialised) {
                log("RESULT FAIL step=init");
                return;
            }

            step = 2;
            log("step=create_window entering");
            long window = SDLVideo.SDL_CreateWindow("sindbad-sdl-harness", 320, 240, SDLVideo.SDL_WINDOW_OPENGL);
            log("step=create_window window=" + window + " error=[" + SDLError.SDL_GetError() + "]");
            if (window == 0L) {
                log("RESULT FAIL step=create_window");
                return;
            }

            step = 3;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                SDL_Event out = SDL_Event.calloc(stack);
                out.type(SDLEvents.SDL_EVENT_USER);
                boolean pushed = SDLEvents.SDL_PushEvent(out);
                log("step=push_event ok=" + pushed);
                // 建窗口本身会先产生窗口事件，所以排空队列直到看到我们自己压的那个
                int type = -1;
                boolean sawUser = false;
                for (int i = 0; i < 200; i++) {
                    SDLEvents.SDL_PumpEvents();
                    SDL_Event in = SDL_Event.calloc(stack);
                    boolean polled = SDLEvents.SDL_PollEvent(in);
                    if (!polled) {
                        try {
                            Thread.sleep(10L);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        continue;
                    }
                    type = in.type();
                    log("step=poll_event #" + i + " type=" + type);
                    if (type == SDLEvents.SDL_EVENT_USER) {
                        sawUser = true;
                        break;
                    }
                }
                log("step=poll_event sawUserEvent=" + sawUser);
                if (!sawUser) {
                    log("RESULT FAIL step=poll_event no user event, last type=" + type);
                    return;
                }
            }

            log("RESULT OK window=" + window);
        } catch (Throwable error) {
            log("RESULT FAIL step=" + step + " " + error);
            error.printStackTrace(System.out);
        } finally {
            try {
                SDLInit.SDL_Quit();
                log("step=quit returned");
            } catch (Throwable error) {
                log("step=quit threw " + error);
            }
        }
    }
}
