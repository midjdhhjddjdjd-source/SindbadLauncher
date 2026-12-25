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
    /** 只有 native shim 载入之后，GL 调用才走得通。 */
    private static boolean shimLoaded = false;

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
                shimLoaded = true;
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

    /** SDL 报告的 GL 属性：上下文是不是按我们要求建起来的，看这里而不是看返回值。 */
    private static void logGlAttributes(long window) {
        int[] attrs = {
            SDLVideo.SDL_GL_CONTEXT_MAJOR_VERSION, SDLVideo.SDL_GL_CONTEXT_MINOR_VERSION,
            SDLVideo.SDL_GL_CONTEXT_PROFILE_MASK, SDLVideo.SDL_GL_RED_SIZE, SDLVideo.SDL_GL_GREEN_SIZE,
            SDLVideo.SDL_GL_BLUE_SIZE, SDLVideo.SDL_GL_ALPHA_SIZE, SDLVideo.SDL_GL_DEPTH_SIZE,
            SDLVideo.SDL_GL_STENCIL_SIZE, SDLVideo.SDL_GL_DOUBLEBUFFER,
        };
        String[] names = {
            "major", "minor", "profile_mask", "red", "green", "blue", "alpha", "depth", "stencil", "doublebuffer",
        };
        try (MemoryStack stack = MemoryStack.stackPush()) {
            java.nio.IntBuffer out = stack.callocInt(1);
            for (int i = 0; i < attrs.length; i++) {
                out.put(0, 0);
                boolean ok = SDLVideo.SDL_GL_GetAttribute(attrs[i], out);
                log("step=gl_attr " + names[i] + " ok=" + ok + " value=" + out.get(0));
            }
        }
    }

    /**
     * GL 入口点由 SDL 交给我们：这是同一个 libSDL3，同一个上下文，只是调用要经过
     * native shim，因为 float 参数没法从 Java 侧直接传给一个裸函数指针。
     * 游戏 JVM 里没有 android.opengl，所以上一版用平台 GLES 类的做法在这里行不通。
     */
    private static long glProc(String name) {
        long address = SDLVideo.SDL_GL_GetProcAddress(name);
        if (address == 0L) {
            throw new IllegalStateException("SDL_GL_GetProcAddress(" + name + ") returned NULL");
        }
        return address;
    }

    private static void requireShim(String what) {
        if (!shimLoaded) {
            throw new IllegalStateException(what + " needs the native shim, which is not loaded");
        }
    }

    private static String glString(long fn, int name) {
        if (fn == 0L) return "no glGetString";
        String value = com.sindbad.sdlharness.SdlNative.nativeGlGetString(fn, name);
        return value == null ? "NULL" : value;
    }

    private static String fmt(float value) {
        return String.format(java.util.Locale.US, "%.2f", value);
    }

    /**
     * 转满整段截图窗口：每帧排空 SDL 事件、清成当前颜色、swap。
     * 颜色随时间变化，这样两张截图颜色不同就说明循环是活的，不是冻住的一帧。
     */
    private static int runGlLoop(long window, int seconds, long fnClearColor, long fnClear, long fnViewport) {
        int frames = 0;
        long end = System.currentTimeMillis() + seconds * 1000L;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            java.nio.IntBuffer widthBuf = stack.callocInt(1);
            java.nio.IntBuffer heightBuf = stack.callocInt(1);
            SDLVideo.SDL_GetWindowSize(window, widthBuf, heightBuf);
            int width = widthBuf.get(0);
            int height = heightBuf.get(0);
            if (width <= 0 || height <= 0) {
                // SDL 还没有窗口尺寸，用 Surface 的实际大小，否则 viewport 是空的
                width = 320;
                height = 640;
                log("step=gl_viewport window size was " + widthBuf.get(0) + "x" + heightBuf.get(0)
                    + ", falling back to surface size " + width + "x" + height);
            }
            log("step=gl_viewport size=" + width + "x" + height);

            SDL_Event event = SDL_Event.calloc(stack);
            while (System.currentTimeMillis() < end) {
                SDLEvents.SDL_PumpEvents();
                while (SDLEvents.SDL_PollEvent(event)) {
                    // 事件必须排空，否则 SDL 的窗口和生命周期逻辑会卡住
                }

                float phase = (frames % 60) / 60.0f;
                float red = 0.05f;
                float green = 0.55f + 0.40f * phase;
                float blue = 0.20f + 0.30f * (1.0f - phase);

                com.sindbad.sdlharness.SdlNative.nativeGlViewport(fnViewport, 0, 0, width, height);
                com.sindbad.sdlharness.SdlNative.nativeGlClearColor(fnClearColor, red, green, blue, 1.0f);
                com.sindbad.sdlharness.SdlNative.nativeGlClear(fnClear, 0x4000 /* GL_COLOR_BUFFER_BIT */);
                boolean swapped = SDLVideo.SDL_GL_SwapWindow(window);
                if (frames % 60 == 0) {
                    log("step=frame #" + frames + " clear=(" + fmt(red) + "," + fmt(green) + "," + fmt(blue)
                        + ") swap=" + swapped);
                }
                frames++;
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return frames;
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
            // SDL 自己给的窗口 id：和启动器那边记下的指针比对，就能判断是不是同一个 SDL 实例
            long winId = SDLVideo.SDL_GetWindowID(window);
            log("step=window_id id=" + winId + " ptr=" + window);

            step = 3;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                SDL_Event out = SDL_Event.calloc(stack);
                out.type(SDLEvents.SDL_EVENT_USER);
                boolean pushed = SDLEvents.SDL_PushEvent(out);
                log("step=push_event ok=" + pushed);
                // 事件内容自检：用 SDL 自己给的窗口 id 压一个鼠标移动，
                // 如果这个能 poll 到，说明事件结构没问题，问题只在启动器拿不到窗口
                SDL_Event selfMouse = SDL_Event.calloc(stack);
                selfMouse.type(SDLEvents.SDL_EVENT_MOUSE_MOTION);
                selfMouse.motion().windowID((int) winId).which(1).state(0);
                boolean selfMousePushed = SDLEvents.SDL_PushEvent(selfMouse);
                log("step=self_push_mouse ok=" + selfMousePushed + " windowID=" + winId);
                // 建窗口本身会先产生窗口事件，所以排空队列直到看到我们自己压的那个
                int type = -1;
                boolean sawUser = false;
                // 指针输入通道：启动器在应用侧把 SDL_EVENT_MOUSE_MOTION 压进队列，
                // 这里等它出现，证明注入窗口的输入路径真的通
                boolean sawMouse = false;
                long mouseDeadline = System.currentTimeMillis() + 60000L;
                //事件对象只分配一次：每轮都 calloc 会把 MemoryStack 用尽（OutOfMemoryError: Out of stack space）
                SDL_Event in = SDL_Event.calloc(stack);
                for (int i = 0; i < 4000; i++) {
                    SDLEvents.SDL_PumpEvents();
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
                        // 我们自己压进去的那个事件；之前这个标记从来没被置位，所以明明收到了也判失败
                        sawUser = true;
                    }
                    if (type == 0x400) {
                        //SDL_EVENT_MOUSE_MOTION
                        sawMouse = true;
                        log("step=mouse_event type=" + type + " seen=true");
                    }
                    if (sawUser && sawMouse) break;
                    if (sawUser && System.currentTimeMillis() > mouseDeadline) break;
                }
                log("step=poll_event sawUserEvent=" + sawUser);
                log("step=mouse_event sawMouseEvent=" + sawMouse);
                if (!sawUser) {
                    log("RESULT FAIL step=poll_event no user event, last type=" + type);
                    return;
                }
            }

            // ---- GL: 上下文由 lwjgl-sdl 建，和 26.3 走的是同一条路 ----
            step = 4;
            long ctx = SDLVideo.SDL_GL_CreateContext(window);
            log("step=gl_context ctx=" + ctx + " error=[" + SDLError.SDL_GetError() + "]");
            if (ctx == 0L) {
                log("RESULT FAIL step=gl_context");
                return;
            }
            boolean current = SDLVideo.SDL_GL_MakeCurrent(window, ctx);
            log("step=gl_make_current ok=" + current + " error=[" + SDLError.SDL_GetError() + "]");
            if (!current) {
                log("RESULT FAIL step=gl_make_current");
                return;
            }
            log("step=gl_swap_interval ok=" + SDLVideo.SDL_GL_SetSwapInterval(1));
            logGlAttributes(window);

            step = 5;
            requireShim("gl");
            long fnClearColor = glProc("glClearColor");
            long fnClear = glProc("glClear");
            long fnViewport = glProc("glViewport");
            long fnGetString = glProc("glGetString");
            log("step=gl_proc clearColor=" + fnClearColor + " clear=" + fnClear
                + " viewport=" + fnViewport + " getString=" + fnGetString);
            log("step=gl_strings version=[" + glString(fnGetString, 0x1F02) + "] renderer=["
                + glString(fnGetString, 0x1F01) + "] vendor=[" + glString(fnGetString, 0x1F00) + "]");

            // ---- 把画面刷成不可能是黑屏的颜色，然后一直转，直到 CI 截完图 ----
            step = 6;
            int seconds = (int) propLong("sindbad.gl.seconds");
            if (seconds <= 0) seconds = 180;
            log("step=gl_loop entering seconds=" + seconds);
            int frames = runGlLoop(window, seconds, fnClearColor, fnClear, fnViewport);
            log("step=gl_loop done frames=" + frames);
            if (frames == 0) {
                log("RESULT FAIL step=gl_loop no frame was drawn");
                return;
            }

            log("RESULT OK window=" + window + " gl_context=" + ctx + " frames=" + frames);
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
