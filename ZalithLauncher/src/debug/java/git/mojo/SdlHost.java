/*
 * Sindbad Launcher - debug only. The class SDL sees as its "activity class" when we
 * inject our own JNI state into the game JVM's copy of libSDL3.
 *
 * It lives in git.mojo.sdl because that is the package SDL's Android backend expects,
 * but the file sits one level up: ci/mojosdl-probe-host.sh does rm -rf on
 * git/mojo/sdl and would delete it.
 */
package git.mojo.sdl;

import android.app.Activity;
import android.view.Surface;

public final class SdlHost {
    private SdlHost() {
    }

    private static volatile Activity activity;
    private static volatile Surface surface;

    public static void set(Activity a, Surface s) {
        activity = a;
        surface = s;
    }

    /* SDL asks these two through static method IDs resolved at injection time. */
    public static Activity getContext() {
        return activity;
    }

    public static Surface getNativeSurface() {
        return surface;
    }
}
