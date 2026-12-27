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

Changes are marked in the git history of this repository. The GPL-3.0 licence
text is in LICENSE; the copyright notices in the source files are kept as they
were.

## Third-party components added by this fork

Every component below is listed with its licence and the revision we pin. Where a
component ships inside the APK, its licence text ships with it.

- SDL2 and SDL3 (https://github.com/libsdl-org/SDL), zlib licence, shipped as
  `libSDL2.so` and `libSDL3.so` from the prebuilt `libs/SDL-release.aar`. That AAR
  carries `assets/licenses/sdl2-compat-zlib-license.txt` and
  `assets/licenses/sdl3-zlib-license.txt`, which merge into the app's assets, and
  the launcher's SDL bridge (`game/sdl/SdlBridge.kt`, the window and input path
  for the 26.3+ game versions) loads them.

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

- MojoLauncher mojoexec (https://github.com/MojoLauncher/mojoexec), MIT, commit
  52e770a6699b44ed708f74316e01fc43a98666da (2026-11-16), the revision our
  `ZalithLauncher/src/main/jni/Android.mk` and
  `.github/workflows/compile_check.yml` both pin. (MojoLauncher's own submodule
  points at 9ec4b836e93900135bad823eaac16ebc81cf6b98, whose tree differs from that
  one only by `README.md`.) The sources are vendored unmodified at
  `ZalithLauncher/src/main/jni/mojoexec/`, without that commit's `README.md` and
  `.gitignore`, and built by our NDK as `libmojoexec.so`; the MIT text ships in
  the app as `assets/licenses/LICENSE-mojoexec`. Our own changes are outside their
  tree, in `ctxbridges/egl_loader.c` (EGL discovery) and `ctxbridges/gl_bridge.c`
  (context spec), plus a build-level `-include stdbool.h` their sources need.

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

## Source

The source for this build is this repository, at the commit the release was built
from.
