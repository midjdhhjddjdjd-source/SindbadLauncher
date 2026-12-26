/*
 * Sindbad Launcher: the two entry points our MojoSDL patch exports, declared where the game JVM
 * can actually reach them.
 *
 * The game JVM's classpath holds the merged LWJGL jar and the Minecraft jars, not the app's
 * classes, so a helper in com.movtery.* is not loadable there (ClassNotFoundException). This
 * class lives in the merged jar and its natives are exported by libpojavexec, which SDLInit
 * already loads.
 */
package org.lwjgl.sdl;

public final class SdlInject {

    private SdlInject() {
    }

    /** SDL_Android_InjectJNI(JavaVM *, jobject activityClass, jobject activity). */
    public static native int nativeInjectJni(long fn, long vm, long activityClass, long activity);

    /** SDL_Android_InjectWindow(ANativeWindow *). */
    public static native int nativeInjectWindow(long fn, long window);

    /**
     * Calls this copy of libSDL3's Java_git_mojo_sdl_SDLActivity_nativeSetupJNI, which is where
     * MojoSDL registers nativeAddTouch and the rest. JNI_OnLoad would normally do it, but a
     * dlopen-ed library never runs JNI_OnLoad.
     */
    public static native int nativeCallSetupJni(long fn, long clazz);
}
