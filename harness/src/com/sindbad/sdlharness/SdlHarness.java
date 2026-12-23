package com.sindbad.sdlharness;

import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;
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
                int polled = SDLEvents.SDL_PollEvent(in);
                int type = polled > 0 ? in.type() : -1;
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
