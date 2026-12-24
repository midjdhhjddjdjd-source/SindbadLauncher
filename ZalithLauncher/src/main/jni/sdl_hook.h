#ifndef ZALITH_SDL_HOOK_H
#define ZALITH_SDL_HOOK_H

#include <stdbool.h>
#include <stdint.h>

/** 把 SDL 符号的 dlsym 解析结果换成 dlsym 层代理，返回 NULL 表示该符号不拦截 */
void *sdlDlsymProxy(const char *symbol, void *real);

/** 把鼠标移动压进游戏侧 SDL 的事件队列；buttonState 是 SDL 的按钮掩码 */
void sdlHookPushMouseMotion(float x, float y, uint32_t buttonState);

/** 把鼠标按键压进游戏侧 SDL 的事件队列 */
void sdlHookPushMouseButton(int button, bool pressed, float x, float y, uint32_t buttonState);


#endif
