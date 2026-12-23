# SDL probe state (branch `sdl-harness`)

Short handoff note. Everything here is debug-only; nothing is published and `release/10.5.0` is untouched.

## What is proven so far

- The in-process JVM start works: our debug Activity starts the launcher's Java 8 JVM, our class runs inside it, and it reaches SDL. (Earlier failures were, in order: a bare `-Xbootclasspath/p` because the cacio component was not unpacked; a harness jar compiled for Java 21 loaded by a Java 8 runtime; missing LWJGL 3.4.3 natives.)
- Stock SDL3 (our LWJGL build) cannot initialise video from a plain Java `main`: with `SDL_SetMainReady()` called it still dies with SIGSEGV inside `libSDL3.so`, because its Android driver needs its own Java host.
- MojoSDL `b997051` + mojoexec `9ec4b83` build cleanly for arm64-v8a and x86_64 with our NDK (see `ci/mojosdl-build.sh`, two build-side adaptations recorded in `NOTICE.md`).
- **Milestone:** with `-Pprobe=true`, MojoSDL's own `org.libsdl.app.SDLActivity` runs in our process: `onCreate`/`onStart`/`onResume`, EGL context created, `SDL`/`libEGL` logs from their code, with our JVM start unchanged. That is the first time their host drove a window in our app.

## What is not proven yet

Whether `SDL_Init(SDL_INIT_VIDEO)` returns 0 and `SDL_CreateWindow` returns a non-zero handle in that configuration. That is the single open question.

## How it is wired

- `-Pprobe=true` (Gradle property, `ZalithLauncher/build.gradle.kts`) adds `src/probe` as a debug java **and** kotlin source dir, and excludes the `src/main` copies of `org/libsdl/app/**`, `org/lwjgl/glfw/CallbackBridge.java` and `ui/control/input/TouchCharInput.java`. With the property unset nothing changes.
- `ZalithLauncher/src/probe/.../ProbeActivity.kt` extends `org.libsdl.app.SDLActivity`, starts the JVM from `surfaceCreated` (fallback: window focus), logs a PROBE BUILD banner, the superclass, `/proc/self/maps`, then runs the harness jar's four steps.
- Probe shims `CallbackBridge.java` and `TouchCharInput.java` in `src/probe` no-op the host input calls; every stub is commented with what it replaces. **Port list:** surface binding + resize forwarding, `onNativeMouse`, `onNativeKeyDown`, `onNativeKeyUp`, `onNativeTextInput`, `enableSDLEditKeyboard`, `disableSDLEditKeyboard`.
- Workflow `.github/workflows/sdl_harness.yml`: `mojosdl_source=source` (default) builds the matched pair, stages `.so` + their `android-project` java + `git.mojo.sdl`, builds with `-Pprobe=true`, runs `ci/sdl-harness.sh` (which prints which SDL is in the APK by JNI symbols and starts `ProbeActivity`).

## Next step

Run the probe on `39cab07` and read the four `[SDLHARNESS]` step lines. If `step=init ok=false`, the SDL error string is the answer. If it crashes, symbolize the offset with `llvm-addr2line -f -C -e` against our unstripped `libSDL3-x86_64.so` from the `mojosdl` build artifact.
