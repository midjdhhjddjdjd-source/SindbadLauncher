package com.sindbad.sdlharness;

/**
 * Sindbad: calls the two injected SDL entry points from native code, with the C
 * prototype, instead of through a raw function pointer from Java. The addresses are
 * the ones the JVM resolved in its own copy of libSDL3, so this always targets the
 * instance that will run SDL_Init.
 */
public final class SdlNative {
    private SdlNative() {
    }

    static void load(String path) {
        System.load(path);
    }

    static native int nativeInjectJni(long fn, long vm, long activityClass, long activity);

    static native int nativeInjectWindow(long fn, long window);

    static native void nativeGlClearColor(long fn, float r, float g, float b, float a);

    static native void nativeGlClear(long fn, int mask);

    static native void nativeGlViewport(long fn, int x, int y, int w, int h);

    static native String nativeGlGetString(long fn, int name);
}
