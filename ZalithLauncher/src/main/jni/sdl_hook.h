/*
 * SDL hook layer for the embedded game JVM.
 *
 * Taken from Zalith Launcher 2, commit a82ffd63 (GPL-3.0, the upstream of this
 * fork) and kept close to it so a future diff against upstream stays readable.
 * Upstream's own reference for this file: AAMC Amethyst-Android 360d708.
 * Local changes, where any, are marked with a comment saying why.
 */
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
