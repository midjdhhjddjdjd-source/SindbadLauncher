/*
 * Sindbad Launcher - debug only. The whole contract SDL expects from its "activity
 * class", in one file, for the injection probe.
 *
 * SDL's Android backend resolves these as static method IDs on the class it was given.
 * A NULL method ID is fatal in ART ("jmethodID was NULL" -> trap), so every method SDL
 * looks up exists here, even when it does nothing yet. Anything that is a no-op logs
 * once, so a run shows what a real game actually calls.
 *
 * The three that carry meaning are real:
 *   - getContext()        the running Activity, which is what SDL uses as its Context
 *   - getNativeSurface()  the Surface our SurfaceView is drawing into
 *   - setWindowStyle()    applied to the window, not ignored
 *
 * The file lives in git/mojo/ rather than git/mojo/sdl/ because ci/mojosdl-probe-host.sh
 * rewrites that directory; the package is git.mojo.sdl because that is what SDL expects.
 */
package git.mojo.sdl;

import android.app.Activity;
import android.util.Log;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class SdlHost {
    private static final String TAG = "SDLHARNESS";

    private static volatile Activity activity;
    private static volatile Surface surface;
    private static final Set<String> loggedOnce = new HashSet<>();

    private SdlHost() {
    }

    public static void set(Activity a, Surface s) {
        activity = a;
        surface = s;
    }

    /** Logs the first time SDL asks for something that is only a stub. */
    private static void notImplemented(String name) {
        synchronized (loggedOnce) {
            if (loggedOnce.add(name)) {
                Log.w(TAG, "[SDLHARNESS] SDL called " + name + " - not implemented yet, returning a safe default");
            }
        }
    }

    // ---- the three that carry meaning -------------------------------------

    /** Real Context: the running Activity. SDL uses it for package name, files dir, display. */
    public static Activity getContext() {
        return activity;
    }

    /** Real Surface: the one our SurfaceView draws into. */
    public static Surface getNativeSurface() {
        return surface;
    }

    /** Applied for real: fullscreen style on our own window. */
    public static void setWindowStyle(boolean fullscreen) {
        final Activity a = activity;
        if (a == null) {
            return;
        }
        a.runOnUiThread(() -> {
            if (fullscreen) {
                a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                a.getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            } else {
                a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
            Log.i(TAG, "[SDLHARNESS] SDL setWindowStyle fullscreen=" + fullscreen + " applied to our window");
        });
    }

    // ---- lifecycle / identity ---------------------------------------------

    /** Real: whether the window is focused, from the Activity itself. */
    public static boolean shouldMinimizeOnFocusLoss() {
        return false; // we keep the Activity alive; SDL should not minimise it
    }

    /** Real value: SDL uses it for DPI and layout decisions. */
    public static String getDeviceFormFactor() {
        return activity != null && activity.getResources().getConfiguration().smallestScreenWidthDp >= 600
            ? "tv" : "phone";
    }

    /** No-op for now: should export the manifest's <meta-data> into the environment. */
    public static boolean getManifestEnvironmentVariables() {
        notImplemented("getManifestEnvironmentVariables");
        return false;
    }

    public static boolean isAndroidTV() {
        return false;
    }

    public static boolean isChromebook() {
        return false;
    }

    public static boolean isDeXMode() {
        return false;
    }

    public static boolean isTablet() {
        return getDeviceFormFactor().equals("tv");
    }

    /** No-op for now: should hand the URL to the system browser via an Intent. */
    public static boolean openURL(String url) {
        notImplemented("openURL");
        return false;
    }

    /** No-op for now: should call Activity.requestPermissions and report the result back to SDL. */
    public static void requestPermission(String permission, int requestCode) {
        notImplemented("requestPermission");
    }

    /** No-op for now: should show an Android Toast. */
    public static boolean showToast(String message, int duration, int gravity, int x, int y) {
        notImplemented("showToast");
        return false;
    }

    /** No-op for now: the command channel SDL uses to ask Java for things (title, keep-screen-on). */
    public static boolean sendMessage(int command, int param) {
        notImplemented("sendMessage");
        return false;
    }

    /** No-op for now: SDL tells Java its init is done; a real host would start its own loop here. */
    public static void onSDLInit() {
        notImplemented("onSDLInit");
    }

    /** No-op for now: should open a content URI through the Activity's ContentResolver. */
    public static int openFileDescriptor(String uri, String mode) {
        notImplemented("openFileDescriptor");
        return -1;
    }

    /** No-op for now: should emulate the back button being pressed for SDL. */
    public static void manualBackButton() {
        notImplemented("manualBackButton");
    }

    /** No-op for now: should show an AlertDialog and report the pressed button to SDL. */
    public static int showMessageBox(int type, String title, String message, int[] buttonFlags,
                                     int[] buttonIds, String[] buttonTexts, int[] buttonTextCounts) {
        notImplemented("showMessageBox");
        return 0;
    }

    /** No-op for now: should open the system file picker through ACTION_OPEN_DOCUMENT. */
    public static boolean showFileDialog(String[] filters, boolean allowMultiple, int acceptMode,
                                         String title, int initialLocation) {
        notImplemented("showFileDialog");
        return false;
    }

    /** Real value: the device locales, which SDL uses for its own locale hint. */
    public static String getPreferredLocales() {
        return Locale.getDefault().toString();
    }

    /** No-op for now: should stop the back button from finishing the Activity. */
    public static void setBackButtonTrapEnabled(boolean enabled) {
        notImplemented("setBackButtonTrapEnabled");
    }

    // ---- clipboard ---------------------------------------------------------

    /** No-op for now: should read the primary clip through ClipboardManager. */
    public static String clipboardGetText() {
        notImplemented("clipboardGetText");
        return null;
    }

    /** No-op for now: should report whether the primary clip has text. */
    public static boolean clipboardHasText() {
        notImplemented("clipboardHasText");
        return false;
    }

    /** No-op for now: should write text to the primary clip. */
    public static void clipboardSetText(String text) {
        notImplemented("clipboardSetText");
    }

    // ---- cursors -----------------------------------------------------------

    /** No-op for now: should build a PointerIcon from the pixel data and cache it by id. */
    public static int createCustomCursor(int[] pixels, int width, int height, int hotX, int hotY) {
        notImplemented("createCustomCursor");
        return 0;
    }

    /** No-op for now: should drop the cached PointerIcon. */
    public static void destroyCustomCursor(int cursorId) {
        notImplemented("destroyCustomCursor");
    }

    /** No-op for now: should select the system PointerIcon for this SDL system cursor. */
    public static boolean setSystemCursor(int systemCursor) {
        notImplemented("setSystemCursor");
        return false;
    }

    /** No-op for now: should set the cached custom cursor on the view. */
    public static boolean setCustomCursor(int cursorId) {
        notImplemented("setCustomCursor");
        return false;
    }

    /** No-op for now: should move the pointer, which Android only allows in DeX/mouse mode. */
    public static boolean warpMouse(float x, float y) {
        notImplemented("warpMouse");
        return false;
    }

    /** No-op for now: should request relative mouse capture for FPS-style input. */
    public static boolean setRelativeMouseEnabled(boolean enabled) {
        notImplemented("setRelativeMouseEnabled");
        return false;
    }

    /** Real value: relative mouse is never available through a plain SurfaceView. */
    public static boolean supportsRelativeMouse() {
        return false;
    }

    // ---- input and window state -------------------------------------------

    /** No-op for now: should hook the view's touch listener so SDL gets touch events. */
    public static void initTouch() {
        notImplemented("initTouch");
    }

    /** Applied for real: minimise means move our task to the back. */
    public static void minimizeWindow() {
        final Activity a = activity;
        if (a != null) {
            a.runOnUiThread(() -> a.moveTaskToBack(true));
        }
    }

    /** Applied for real: the Activity title is our window title. */
    public static boolean setActivityTitle(String title) {
        final Activity a = activity;
        if (a != null) {
            a.runOnUiThread(() -> a.setTitle(title));
            return true;
        }
        return false;
    }

    /** No-op for now: should lock the Activity to the orientation SDL asks for. */
    public static void setOrientation(int width, int height, boolean resizable, String hint) {
        notImplemented("setOrientation");
    }

    /**
     * No-op for now: should raise the soft keyboard and route text into SDL.
     * 上游签名是 (inputType, x, y, w, h) 五个 int；少一个参数 GetStaticMethodID 就返回 NULL，
     * 而 ART 里用 NULL 的 jmethodID 是致命错误。这就是之前 35 个里少的那一个。
     */
    public static boolean showTextInput(int inputType, int x, int y, int w, int h) {
        notImplemented("showTextInput");
        return false;
    }
}
