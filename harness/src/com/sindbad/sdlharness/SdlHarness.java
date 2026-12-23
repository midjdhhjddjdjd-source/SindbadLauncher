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

    public static void main(String[] args) {
        int step = 0;
        try {
            log("start java=" + System.getProperty("java.version")
                + " sdl=" + System.getProperty("org.lwjgl.sdl.libname"));

            // 进程里 libSDL3 被映射了几次：两次 dlopen 会得到两个独立的库实例
            try {
                java.util.List<String> maps = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("/proc/self/maps"));
                int count = 0;
                for (String line : maps) {
                    if (line.contains("libSDL3") || line.contains("libmojoexec")) {
                        count++;
                        log("map| " + line);
                    }
                }
                log("maps before init: " + count + " mapping(s)");
            } catch (Throwable t) {
                log("maps read failed: " + t);
            }

            // 从普通 Java main 里驱动 SDL：必须先告诉 SDL 主函数已就绪，否则 SDL_Init 会直接拒绝。
            // 我们的 LWJGL 绑定没有包 SDL_SetMainReady，所以按符号地址直接调用。
            long mainReady = SDL.getLibrary().getFunctionAddress("SDL_SetMainReady");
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
                SDLEvents.SDL_PumpEvents();
                SDL_Event in = SDL_Event.calloc(stack);
                boolean polled = SDLEvents.SDL_PollEvent(in);
                int type = polled ? in.type() : -1;
                log("step=poll_event count=" + polled + " type=" + type);
                if (type != SDLEvents.SDL_EVENT_USER) {
                    log("RESULT FAIL step=poll_event type=" + type);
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
