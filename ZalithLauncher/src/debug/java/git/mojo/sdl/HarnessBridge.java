/*
 * Sindbad Launcher - debug-only bridge into MojoSDL's host.
 *
 * MojoSDL 的 host 类 git.mojo.sdl.SDL 把 setContext 声明成包内可见，
 * 所以这个桥只能放在同一个包里，debug 构建才编译它。
 */
package git.mojo.sdl;

import android.app.Activity;
import android.view.Surface;

public final class HarnessBridge {
    private HarnessBridge() {
    }

    /** Hands our Activity and our Surface to MojoSDL's host. */
    public static void attach(Activity activity, Surface surface) {
        SDL.setContext(activity);
        SDL.setNativeSurface(surface);
    }

    public static void detach() {
        SDL.setNativeSurface(null);
    }

    public static String version() {
        return SDL.nativeGetVersion();
    }
}
