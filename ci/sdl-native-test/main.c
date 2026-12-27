// 最小原生 SDL3 测试。和真实游戏一样：SDLActivity 加载 libSDL3.so 和我们的 main，
// SDL 由 Android 原生加载器装进默认命名空间。它只做一件事——把收到的鼠标移动写进
// logcat，让 CI 能判断启动器的注入到底有没有到达游戏侧。
#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>
#include <android/log.h>

#define TAG "SDLHARNESS"

int main(int argc, char *argv[]) {
    (void) argc;
    (void) argv;
    __android_log_print(ANDROID_LOG_INFO, TAG, "native test: main entered");
    if (!SDL_Init(SDL_INIT_VIDEO)) {
        __android_log_print(ANDROID_LOG_INFO, TAG, "native test: init failed %s", SDL_GetError());
        return 1;
    }
    SDL_Window *window = SDL_CreateWindow("sindbad-native-test", 320, 240, 0);
    if (window == NULL) {
        __android_log_print(ANDROID_LOG_INFO, TAG, "native test: window failed %s", SDL_GetError());
        return 1;
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "native test: window created id=%u",
                        (unsigned) SDL_GetWindowID(window));

    int motions = 0;
    Uint64 deadline = SDL_GetTicks() + 120000;
    while (SDL_GetTicks() < deadline) {
        SDL_Event event;
        while (SDL_PollEvent(&event)) {
            if (event.type == SDL_EVENT_MOUSE_MOTION) {
                ++motions;
                __android_log_print(ANDROID_LOG_INFO, TAG,
                                    "native test: motion #%d x=%.0f y=%.0f window=%u",
                                    motions, event.motion.x, event.motion.y,
                                    (unsigned) event.motion.windowID);
                if (motions == 1) {
                    __android_log_print(ANDROID_LOG_INFO, TAG, "RESULT OK native motion received");
                }
            }
        }
        SDL_Delay(16);
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "native test: done motions=%d", motions);
    return 0;
}
