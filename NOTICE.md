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

- MojoSDL (https://github.com/MojoLauncher/MojoSDL), zlib licence, Copyright (C)
  1997-2026 Sam Lantinga and the SDL contributors, built from commit
  4c885be285a358eafd217777a3ec45dd883c3f29. It is a fork of SDL3 adapted for
  running desktop applications on Android; we build it for arm64-v8a and x86_64
  with our own NDK and ship it as `libSDL3.so` in place of the SDL build used
  before. Our build differs from that revision only in build settings: an empty
  `mojoexec` CMake target is injected so their export step succeeds, and nothing
  in their sources is edited. The zlib licence text is in
  `ZalithLauncher/src/main/res/raw/mojosdl_license.txt`. Per its terms, this
  modified build is marked as such here and in the build script, and is not
  presented as the original software.

- mojoexec (https://github.com/MojoLauncher/mojoexec), MIT licence, commit
  52e770a6699b44ed708f74316e01fc43a98666da. MojoSDL needs it at load time; we
  build it for the same ABIs and ship `libmojoexec.so` next to `libSDL3.so`. Our
  build adds `-include stdbool.h` because `driver_helper/fake_dlfcn.c` uses
  `bool` without including `<stdbool.h>`; no source is edited. The MIT licence
  text is in `ZalithLauncher/src/main/res/raw/mojoexec_license.txt`.

## Source

The source for this build is this repository, at the commit the release was built
from.
