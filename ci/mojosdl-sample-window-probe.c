/* Control probe on top of MojoSDL's own android-project sample.
 *
 * Their sample's main() (android-project/app/jni/src/YourSourceHere.c) only calls
 * SDL_Init and SDL_ShowSimpleMessageBox, and SDL3 has no Android message box, so
 * it cannot show whether a window is created. This file keeps their main() and
 * adds the one call the open question needs: SDL_CreateWindow, logged, held for
 * a few seconds so the emulator can be inspected, then destroyed.
 *
 * This is our addition, not theirs. The unmodified control is sample-pkgfix.
 */
#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>

int main(int argc, char *argv[])
{
    (void)argc;
    (void)argv;

    SDL_Log("PROBE: start");

    if (!SDL_Init(SDL_INIT_EVENTS | SDL_INIT_VIDEO)) {
        SDL_LogError(SDL_LOG_CATEGORY_APPLICATION, "PROBE: SDL_Init failed (%s)", SDL_GetError());
        return 1;
    }
    SDL_Log("PROBE: SDL_Init ok, video driver = %s, revision = %s",
            SDL_GetCurrentVideoDriver() ? SDL_GetCurrentVideoDriver() : "(null)",
            SDL_GetRevision());

    SDL_Window *win = SDL_CreateWindow("Sindbad SDL3 control", 640, 480, 0);
    if (!win) {
        SDL_LogError(SDL_LOG_CATEGORY_APPLICATION, "PROBE: SDL_CreateWindow failed (%s)", SDL_GetError());
        SDL_Quit();
        return 1;
    }
    SDL_Log("PROBE: SDL_CreateWindow ok, window = %p, flags = 0x%llx",
            (void *)win, (unsigned long long)SDL_GetWindowFlags(win));

    SDL_Surface *surface = SDL_GetWindowSurface(win);
    SDL_Log("PROBE: SDL_GetWindowSurface = %p (%s)", (void *)surface,
            surface ? "ok" : SDL_GetError());

    SDL_Log("PROBE: holding the window for 15s");
    SDL_Delay(15000);
    SDL_Log("PROBE: destroying the window");
    SDL_DestroyWindow(win);
    SDL_Quit();
    SDL_Log("PROBE: done");
    return 0;
}
