/*
 * Sindbad Launcher - debug-only bridge into MojoSDL's host.
 *
 * MojoSDL 的 host 类在仓库里改过名：发布版（MojoSDL b997051）叫 git.mojo.sdl.SDLActivity，
 * main（4c885be）叫 git.mojo.sdl.SDL。两个版本都把 setContext 声明成包内可见，
 * 所以这个桥必须放在同一个包里，并用反射兼容两种类名。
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

    /** Hands our Activity and our Surface to MojoSDL's host. Returns the host class name. */
    public static String attach(Activity activity, Surface surface) throws Exception {
        Class<?> host = hostClass();
        try {
            Method setContext = host.getDeclaredMethod("setContext", Activity.class);
            setContext.setAccessible(true);
            setContext.invoke(null, activity);
        } catch (NoSuchMethodException ignored) {
            // 旧版没有这个方法，直接交给 setNativeSurface
        }
        Method setSurface = host.getMethod("setNativeSurface", Surface.class);
        setSurface.invoke(null, surface);
        return host.getName();
    }

    public static void detach() {
        try {
            Class<?> host = hostClass();
            Method setSurface = host.getMethod("setNativeSurface", Surface.class);
            setSurface.invoke(null, (Surface) null);
        } catch (Exception ignored) {
        }
    }
}
