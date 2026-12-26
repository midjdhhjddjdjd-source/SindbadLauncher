# SDL in the game JVM: what actually happens

One line for the future reader: **the game-side `libSDL3.so` must be loaded only by ART's
`System.loadLibrary` in the `:game` process.** Anything that `dlopen()`s the APK copy
first - including our own former `loadSdlApis()` diagnostic - creates that mapping
without `JNI_OnLoad`, so SDL's Android layer never gets a `JavaVM`, and the game dies
with `SDL: Failed, there is no JavaVM` and then a SIGSEGV inside `libSDL3`.

## The arrangement that works

- The launcher process loads `libSDL3` through the Java host (`SdlBridge.setupJNI()`),
  which is where `SDLActivity`, the `Surface` and the `Activity` live.
- The `:game` process gets its own SDL mapping through ART, exactly once, so
  `JNI_OnLoad` runs there and registers `org.libsdl.app` against that process's own
  classloader.
- The hook layer (`sdl_hook.c`, `sdl_dlopen_hook.c`, module `exithook`) is Zalith
  Launcher 2 at a82ffd63, unmodified. It exists to isolate `JNI_OnLoad` for the Dalvik
  VM and to proxy window/init calls; it is not a substitute for the load order above.

## Evidence

- run 51982566498: `SDLDLOPEN` diagnostic shows every `dlopen` of `libSDL3` in the
  `:game` process returning the same handle (one mapping), and zero occurrences of
  "there is no JavaVM".
- run 51986975917: 26.4.1 with the MobileGlues renderer reaches "Setting user", renders
  frames (FPS 49) and stays alive. The remaining defect there is the emulator's GPU
  (`GL_EXT_texture_buffer` unsupported on SwiftShader), not the launcher.
