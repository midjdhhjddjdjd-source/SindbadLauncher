/*
 * 放在 git/mojo/ 而不是 git/mojo/sdl/：ci/mojosdl-probe-host.sh 会 rm -rf 并重写
 * git/mojo/sdl 这个目录来放他们自己的 host 类，我们的桥接文件放在里面会被删掉，
 * SdlHarnessActivity 就会编译不过。包名仍然是 git.mojo.sdl，javac 不要求目录与包名一致。
 */
/*
 * Sindbad Launcher - debug-only bridge into MojoSDL's host.
 *
 * MojoSDL 的 host 类改过名：发布版（MojoSDL b997051）叫 git.mojo.sdl.SDLActivity，
 * main（4c885be）叫 git.mojo.sdl.SDL。用反射兼容两种，避免 debug 构建只认一个版本。
 *
 * 顺序按 MojoSDL 自己的 SDLActivity 来：先 setupAllSubsystems（setContext +
 * nativeGetCompiledSubsystems + 音频/手柄的 nativeSetupJNI），再把 Surface 交过去，
 * 最后通知 onNativeSurfaceCreated / Changed —— 只有这两步会把
 * Android_WindowAvailable 置为 true 并广播 Android_WindowCondition。
 */
package git.mojo.sdl;

import android.app.Activity;
import android.view.Surface;

import java.lang.reflect.Method;

public final class HarnessBridge {
    private HarnessBridge() {
    }

    private static Class<?> hostClass() throws ClassNotFoundException {
        try {
            return Class.forName("git.mojo.sdl.SDLActivity");
        } catch (ClassNotFoundException ignored) {
            return Class.forName("git.mojo.sdl.SDL");
        }
    }

    /** Returns a short description of what was called, for the log. */
    public static String attach(Activity activity, Surface surface) throws Exception {
        StringBuilder done = new StringBuilder();

        try {
            Class<?> subsystem = Class.forName("git.mojo.sdl.SDLSubsystem");
            Method setup = subsystem.getMethod("setupAllSubsystems", Activity.class);
            setup.invoke(null, activity);
            done.append("setupAllSubsystems ");
        } catch (Throwable t) {
            done.append("no-subsystem-setup(").append(t.getClass().getSimpleName()).append(") ");
        }

        Class<?> host = hostClass();
        host.getMethod("setNativeSurface", Surface.class).invoke(null, surface);
        done.append("setNativeSurface ");
        host.getMethod("onNativeSurfaceCreated").invoke(null);
        done.append("onNativeSurfaceCreated ");
        host.getMethod("onNativeSurfaceChanged").invoke(null);
        done.append("onNativeSurfaceChanged");
        return host.getName() + " [" + done + "]";
    }

    public static void detach() {
        try {
            Class<?> host = hostClass();
            host.getMethod("onNativeSurfaceDestroyed").invoke(null);
            host.getMethod("setNativeSurface", Surface.class).invoke(null, (Surface) null);
        } catch (Throwable ignored) {
        }
    }

    /* Sindbad: the raw Android values the in-process game JVM needs, so its own copy of
     * libSDL3 can be given a JavaVM, an activity class and a window (see
     * patches/mojosdl-inject-jni-window.patch). Implemented in jre_launcher.c. */
    public static native long nativeJavaVM();
    public static native long nativeGlobalRef(Object object);
    public static native long nativeWindowFromSurface(android.view.Surface surface);
}
