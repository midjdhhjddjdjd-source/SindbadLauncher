# NOTICE

Sindbad Launcher is a modified fork of **Zalith Launcher 2**
(https://github.com/ZalithLauncher/ZalithLauncher2), which is licensed under the
GNU General Public License, version 3.

This is an unofficial modified version. It is not affiliated with, endorsed by,
or supported by the Zalith Launcher 2 project or its authors.

## What this fork changes

- Arabic UI completion, plus Arabic-first labels for the launcher's own screens.
- A lighter default profile for devices with about 3 GB of RAM (render resolution
  and sustained performance, applied once on first launch).
- 26 fixes across launch, the download engine, game installation, the UI, files
  and settings, plus a Java runtime delete explanation and a fix that reports a
  missing runtime directory instead of passing silently.
- Native mod fingerprints computed in a Rust library (`rust/fmhash`, SHA-1 and
  the CurseForge MurmurHash2), with the original Kotlin implementation kept as a
  fallback, and a parity test in CI.
- Backup and restore of settings, accounts, skins and capes (Settings > Backup).
- Mod scanning opens each archive once instead of several times per scan and no
  longer reads mod icons on the launch path.
- An experimental second engine, Horizon-Android (MIT, see below), available on
  arm64 devices from Settings > Rust engine. The Java launch path is unchanged.

Changes are marked in the git history of this repository. The GPL-3.0 licence
text is in LICENSE; the copyright notices in the source files are kept as they
were.

## Third-party components added by this fork

- Horizon-Android (https://github.com/GoyDevv/Horizon-Android), MIT licence,
  Copyright (c) 2026 Ludovic Marie and the Horizon contributors. Its licence and
  third-party notices ship inside the app under `assets/horizon/`. That engine
  bundles wgpu-hal and naga (MIT or Apache-2.0), and the Monocraft and Pixelify
  Sans fonts (SIL Open Font License 1.1).

- MojoLauncher (https://github.com/MojoLauncher/MojoLauncher), LGPL-3.0, branch
  v3_openjdk, commit 0a8e7042231e4fd45a08fb38d56b48a7655a94c7. The on-demand Java
  runtime refresh rule (a runtime is not re-checked for three days after a
  successful check) and the typed runtime failure states are ported from
  `app_mojo/src/main/java/git/artdeell/mojo/NewJREUtil.java` and
  `RuntimeSelectionException`. The port is rewritten as plain Kotlin in
  `components/jre/RuntimeRefreshPolicy.kt`, keeps our own pinned-manifest digest
  verification instead of their remote signature bundle, and does not call their
  download service. LGPL-3.0 code is combined here under GPL-3.0, which the LGPL
  permits; the ported file keeps a header naming the source, revision and changes.

- LTW, Large Thin Wrapper (https://github.com/MojoLauncher/LTW), LGPL-3.0,
  commit ec0e899247bf79e93159c9e63e01cad2a54449d4. MojoLauncher's desktop OpenGL
  3.3 to OpenGL ES translator, built by `ci/build-ltw.sh` into
  `libltw.so` for every ABI we ship and exposed as the `opengles3_ltw` renderer
  (`LTWRenderer.kt`). It carries its own notice ("Copyright (c) 2025 artDev,
  SerpentSpirale, CADIndie. For use under LGPL-3.0"), and its tree vendors Mesa's
  shader compiler (glsl_optimizer, MIT) and virglrenderer's vgpu_shaderconv (MIT),
  whose notices travel with the built library. LGPL-3.0 code is combined here
  under GPL-3.0, which the LGPL permits; the source of that exact commit is
  fetchable from the URL above, and `ci/build-ltw.sh` pins it.
  We carry one patch against that pinned commit, in
  `ci/ltw-patches/01-es30-subimage-unpack-state.patch`: on a context below OpenGL ES
  3.1, `glTexSubImage2D` did not apply the pixel-store state LTW stores itself, so a
  sub-image upload with a row length or skip offset (how a font atlas is filled)
  reached the driver with the wrong state and text did not draw. The patch file is
  the modified library's source for LGPL-3.0 purposes: it applies to the commit above
  with `git apply` and `ci/build-ltw.sh` applies it on every build.

## MojoSDL, and the modification we make to it

MojoSDL (https://github.com/MojoLauncher/MojoSDL) is a fork of SDL3 under the
zlib licence, used here as the SDL build for the x86_64 SDL work. We build it
from source at a pinned revision and apply one patch of our own,
`patches/mojosdl-inject-jni-window.patch`, applied by `ci/mojosdl-build.sh`:

- `SDL_Android_InjectJNI(JavaVM *, jobject activityClass, jobject activity)` and
  `SDL_Android_InjectWindow(ANativeWindow *)` are added and exported through
  `src/dynapi/SDL_dynapi.sym`.
- Why: Android gives a second, independent copy of a shared library to a
  process that opens it through a different linker namespace. The game JVM loads
  its own copy of libSDL3, so that copy never runs `nativeSetupJNI` and has no
  `JavaVM`, activity class or window. These two entry points let the JVM hand it
  the three values it is missing, so SDL can be driven from the game JVM without
  `SDLActivity` and without their Java classes.

The patch changes no behaviour when the entry points are not called: the
injected window is `NULL` by default, which is the upstream path.


## SDL hook layer

The game JVM cannot host SDL's Java layer: `git/mojo/sdl` and `org/libsdl/app`
are not on its classpath, and the `libSDL3` it opens exports no `JNI_OnLoad`.
`sdl_hook.c`, `sdl_hook.h` and `sdl_dlopen_hook.c` (module `exithook`) come from
Zalith Launcher 2 at commit a82ffd63, GPL-3.0, the upstream of this fork: they
isolate `JNI_OnLoad` so only the Dalvik VM runs it, and proxy the SDL entry
points the game JVM calls into the launcher-side SDL, where `SDLActivity` and
`nativeSetupJNI` work normally. Their reference upstream is AAMC
Amethyst-Android 360d708. Local changes are marked in the files.

- MojoLauncher mojoexec (https://github.com/MojoLauncher/mojoexec), MIT, commit
  9ec4b836e93900135bad823eaac16ebc81cf6b98. Vendored unmodified at
  `ZalithLauncher/src/main/jni/mojoexec/`, built as `libmojoexec.so`; the MIT text
  ships as `assets/licenses/LICENSE-mojoexec`. Our changes are outside their tree,
  in `ctxbridges/egl_loader.c` and `ctxbridges/gl_bridge.c`, plus a build-level
  `-include stdbool.h` and a `paths.h` shim their sources include but never ship.

## Source

The source for this build is this repository, at the commit the release was built
from.
