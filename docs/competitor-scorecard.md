# Sindbad Launcher competitor scorecard

Measured 25 Dec 2026; the size axis was refreshed 26 Dec 2026 from published release assets. Every number below was read from a release asset, a source file at the pinned tag/commit, or a public issue on that date. Nothing here comes from memory of an earlier report; where memory is the only source it is marked `[S-mem]`.

## Versions pinned for this measurement

| Launcher | Version | Released | Release page |
|---|---|---|---|
| MojoLauncher | justicia-h2 | 2026-12-08 | https://github.com/MojoLauncher/MojoLauncher/releases/tag/justicia-h2 |
| TurtleLauncher (Endiq) | V4 (Turtle Launcher 4) | 2026-10-31 | https://github.com/Endiq-jar/TurtleLauncher/releases/tag/Version4 |
| Fold Craft Launcher | 1.3.5.4 | 2026-12-22 | https://github.com/FCL-Team/FoldCraftLauncher/releases/tag/1.3.5.4 |
| Zalith Launcher 2 | 2.9.3 | 2026-12-12 | https://github.com/ZalithLauncher/ZalithLauncher2/releases/tag/2.9.3 |
| Amethyst (AngelAuraMC) | 1.1.7 | 2026-07-31 | https://github.com/AngelAuraMC/Amethyst-Android/releases/tag/1.1.7 |
| Zalith Launcher 2+ | 2.4.10 Plus 1.3 (build-83) | 2026-07-21 | https://github.com/Star1xr/ZalithLauncher2Plus/releases/tag/build-83 |
| Sindbad (us) | 10.7.0 | 2026-12-26 | 73.7 MB arm64 light asset, one ABI, no JRE `[S2]` |

Size convention: decimal MB = asset bytes / 1,000,000. Values are published release-asset sizes for the selected install APK; Mojo's one APK is multi-ABI, while Sindbad's light APK is arm64-v8a only and has no bundled JRE. First-launch totals are one-time figures. Mojo's modern Java-runtime download is additional and unmeasured.

## The scorecard

| Axis | MojoLauncher | TurtleLauncher | Fold Craft Launcher | Zalith Launcher 2 | Amethyst | Zalith 2+ | Sindbad (us) |
|---|---|---|---|---|---|---|---|
| **1. Highest Minecraft version it actually runs** | 26.4, runs. Claimed in release notes, then observed in a user report of 26.4 launching `[M4][M5]` | 26.4 claimed in its renderer catalog only; no user evidence found `[T2][T6]` **unverified** | 26.4.1 installable and launch bugs fixed in the changelog; user reached world select on a 26.4 snapshot `[F3][F5]` | 26.4, running: a 2.9.3 user plays 26.4 `[Z4]`; its renderer metadata displays a 26.2 cap `[Z2]` | 26.3 snapshots (`26.3-snapshot4+` runs) `[A4][A5]`; 26.4 failed `[A5]` | 26.2 built into its version list `[P3]`; nothing above that evidenced | 26.3 runs: window, GL context and pointer input proven on the CI emulator `[S3]`; 26.4 boot test in flight, not claimed until it boots `[S3]` |
| **2. arm64 download / JRE bundled / bytes to first launch** | 92.0 MB (single APK for all ABIs) / **yes**, Java 8 (29.11 MB of tar.xz); for 1.21.x/26.x the extra runtime download is non-zero but unmeasured `[M1][M6][S2b]` | 253.1 MB / **yes**, Java 8 only `[T1][T3]` | 167.2 MB / **yes**, JRE 8, 17, 21, 25 `[F1][F4]` | 183.8 MB / **yes**, JRE 8, 17, 21, 25 `[Z1][Z3]` | 156.5 MB / **yes**, one JRE component for 4 ABIs `[A1][A3]` | 176.2 MB / **yes**, JRE 8, 17, 21, 25 `[P1][P3b]` | 73.7 MB arm64-v8a only / **no** JRE; one-time bytes through first launch: Java 8 87.7 MB, 17 95.4 MB, 21 97.6 MB, 25 112.1 MB. Offline arm64 APK is 184.4 MB, with four runtimes (97.9 MB) `[S2][S2b]` |
| **3. Renderers shipped / selectable / declared max MC per renderer** | 7: LTW (1.17+), GL4ES (1.21.4 and lower), Zink (all), Legacy Zink (all), Freedreno KGSL (all), Mesa DRM (all), Mesa DRM external (all); ANGLE toggle `[M2][M3]` | 9 plus plugins: GL4ES 1.21.4, NGGL4ES 26.4, MobileGlues (no bound, shaders), NW (no bound), VirGL 26.4, Kopper Zink 26.4, Freedreno 26.4, Panfrost 1.21.4, SFPEW (no bound) `[T2]` | 5 plus plugins: Holy GL4ES 1.21.4, VGPU 1.16.5, Kopper Zink 26.3-snapshot-3 (display 26.2), Krypton Wrapper 26.3-snapshot-3 (display 26.2), MobileGlues (no bound) `[F2]` | 7: GL4ES 1.21.4, Panfrost 1.21.4, NGGL4ES/VirGL/Kopper Zink/Freedreno 26.3-snapshot-3 (display 26.2), MobileGlues min 1.17 without the SFPEW layer `[Z2]` | 6: Holy GL4ES (1.21.4 and below), Krypton Wrapper (all), Kopper Zink (all), Zink (all), SFPEW/MobileGlues (all), LTW (1.17+) `[A2]` | 7, same set as Zalith 2.4.x; only GL4ES and Panfrost declare a max (1.21.4) `[P2]` | Inherits the Zalith 2.9.3 renderer set plus the Horizon Rust engine; per-renderer bounds not re-verified here `[S1]` |
| **4. Features a user would notice** | SDL3 with full gamepad for controller mods, mrpack/CurseForge import, instance system, ANGLE toggle, external Mesa, Legacy Zink for incompatible devices, data migration `[M4]` | Automatic graphics picker driven by a built-in GPU benchmark, renderer and driver plugin system (FCL plugin format), Shizuku, LAN, Discord RPC, music system, screen recording `[T5][T7]` | HMCL-derived core (modpack and mod management), built-in version data, renderer and driver plugins, download sources `[F3][F2]` | PanVK custom Vulkan driver plugin, reworked content manager, backup/restore, skins/capes `[Z6][S-mem]` | LWJGL3ify out of the box, SDL 3.4.12, physical mouse side buttons, iOS sibling `[A4]` | Skin/cape export and import, cape system, in-app renderer benchmark (15 s per renderer, results table) `[S-mem][P6]` | Rust mod fingerprinting, Horizon engine, Pojav/FCL import, full Arabic, 3 GB profile `[S1]` |
| **5. Performance on a low-RAM device** | No measured evidence found | No measured evidence found. Ships a 1-2 s offscreen GPU fill-rate probe that feeds its auto graphics picker; publishes no results `[T10]` | No measured evidence found | No measured evidence found | No measured evidence found | No measured evidence found. Ships a 15 s-per-renderer benchmark overlay that shows results to the user; no published data `[P6]` | 2.32x faster fingerprinting measured on an itel A70 (a launch-path number, not frame rate) `[S-mem]` |
| **6. UI and Arabic** | Classic Android preference screens `[M2]`; Arabic 340/501 strings (67.9%) `[M7]` | Custom MIUIX-style UI, no Compose `[T8]`; **no Arabic** (0 strings, no values-ar) `[T9]` | XML views with viewBinding `[F6]`; **no Arabic** `[F7]` | Jetpack Compose with Material 3 `[Z7]`; Arabic 609/1677 (36.3%), translated on Weblate `[Z8]` | Preference screens `[A6]`; Arabic 325/447 (72.7%), Crowdin `[A7]` | Compose `[P4]`; Arabic 526/1622 (32.4%) `[P5]` | Compose; Arabic complete, 1633 strings, 1023 written by Instinct `[S-mem]` |

## Evidence per cell

### 1. Minecraft version support

- `[M4]` MojoLauncher release "justicia" (2026-10-19) notes: "Added SDL3, including full gamepad support for controller mods" and "Added support for Minecraft 26.3 and 26.4 snapshots". "justicia-h2" (2026-12-08) notes open with "Added support for 26.4". README introduction: "can launch almost all available Minecraft versions ranging from rd-132211 to 26.x snapshots".
- `[M5]` MojoLauncher issue #779 (2026-12-21, open): user reports "Minecraft 26.4 launches in vertical" mode instead of horizontal. The game ran, so 26.4 is proven for this user on justicia-h2.
- `[T2]` Turtle `RendererCatalog.kt` lines 47, 57, 62, 67 set `maxMinecraftVersion = "26.4"` for NGGL4ES, VirGL, Kopper Zink and Freedreno. `[T4]` `AllSettings.kt:155` refers to "the SDL render path (MC 26.3+)". So the code path exists, but nothing observed shows a user running 26.4.
- `[T6]` GitHub search of TurtleLauncher issues for "26.4": 0 results on 2026-12-25 (the repo has 2 open issues total, 27 stars).
- `[F3]` FCL `CHANGELOG.md` line 35 (1.3.5.4, 2026-12-22): built-in version data now includes `26.4` and `26.4.1` series, installable from the version list; lines 114 and 131 describe the JNA fix for 26.4-pre-3 onward; lines 566 and 590 describe the 26.3+ early-window gralloc deadlock fix.
- `[F5]` FCL issue #1940 (2026-10-17, open): "26.4 snapshot4 unable to enter the world, suspected renderer problem" - the game launched. Issues #2067 (2026-12-04) and #2079 (2026-12-06) are rc1 startup crashes on 1.3.5.0, both closed; the JNA fix in the changelog addresses that cause.
- `[Z4]` Zalith issue #2472 (2026-12-20, closed): "I'm playing 26.4 and found something weird the cursor glitch and woobling... 26.3 and below doesn't have that bug. ZL2 Version 2.9.3. Minecraft version 26.4." This is direct evidence that Zalith 2.9.3 runs 26.4.
- `[Z2]` Zalith's own renderer classes still cap: `VirGLRenderer.kt:34` returns `26.3-snapshot-3` (display `26.2`), same in `NGGL4ESRenderer.kt:30`, `KopperZinkRenderer.kt:34`, `FreedrenoRenderer.kt:32`; `GL4ESRenderer.kt:30` and `PanfrostRenderer.kt:32` return `1.21.4`. `assets/game/versions.txt` ends with `26.4`, so 26.4 is installable from the built-in list.
- `[A4]` Amethyst 1.1.7 notes: "26.3-snapshot4+ now runs!" and "SDL bumped to 3.4.12". Known issues in the same notes: MobileGlues and Krypton Wrapper crash on 26.3-snapshot4+.
- `[A5]` Amethyst issues #341 (2026-08-05, open, "Broken rendering in 26.3 snapshot 6 and up") and #368 (2026-09-05, open, "Physical keyboard stops working... on SDL3 versions") show users running 26.3 snapshots. Issue #385 (2026-10-05) is a failed 26.4-snapshot-2 launch (missing `org/lwjgl/sdl/SDL`), so 26.4 is not evidenced.
- `[P3]` Zalith 2+ `assets/game/versions.txt` ends at `26.2`.
- `[S1]` Sindbad: Instinct's code reading of 2026-12-23 concluded 26.2 is the highest runnable version because Sindbad has no in-game SDL layer. Internal, not re-verified in this task.

### 2. Size and JRE

- `[M1]` Mojo `justicia-h2` asset `MojoLauncher-release.apk`, 92.0 MB, single APK, all ABIs; API read 2026-12-25.
- `[M6]` Mojo `app_mojo/build.gradle:301` registers `jreRuntimeDependency 8, "components/jre"` for "full" variants, downloading `jre8-pojav.zip` from `MojoLauncher/android-openjdk-build-multiarch` (line 286). The released APK carries `assets/components/jre/bin-{arm,arm64,x86,x86_64}.tar.xz` (confirmed by Instinct's APK inspection earlier today, same asset).
- `[T1]` Turtle `Version4` asset `TurtleLauncher-4.apk`, 253,076,044 B.
- `[T3]` Turtle repo ships `assets/components/jre8/` (28 MB) with the same `bin-*.tar.xz` + `universal.tar.xz` layout. Only Java 8 is bundled; higher runtimes are not in the repo.
- `[F1]` FCL `1.3.5.4` asset `FCL-release-1.3.5.4-arm64-v8a.apk`, 167,228,104 B (the `-all` APK is 315,211,906 B).
- `[F4]` FCL `FCL/src/main/jreAssets/app_runtime/java/` contains jre8 (26 MB), jre17 (35 MB), jre21 (40 MB), jre25 (47 MB).
- `[Z1]` Zalith `2.9.3` asset `ZalithLauncher-2.9.3-arm64-v8a.apk`, 183,785,364 B (universal `ZalithLauncher-2.9.3.apk` 367,192,487 B).
- `[Z3]` Zalith `assets/runtimes/` contains jre-8 (26 MB), jre-17 (35 MB), jre-21 (40 MB), jre-25 (47 MB), plus jna (3.9 MB).
- `[A1]` Amethyst `1.1.7` asset `Amethyst.apk`, 156,535,672 B.
- `[A3]` Amethyst APK listing (unzipped 2026-12-25): `assets/components/jre/bin-{arm,arm64,x86,x86_64}.tar.xz` (3.1, 4.1, 3.6, 5.2 MB) plus `universal.tar.xz` (9.5 MB) and a `version` file. One JRE, four ABIs; extra runtimes are user-added.
- `[P1]` Zalith 2+ `build-83` asset `ZalithLauncher.2.Plus-2.4.10-arm64-v8a.apk`, 176,225,856 B (universal 377,808,625 B).
- `[P3b]` Zalith 2+ `assets/runtimes/` jre-8 (27 MB), jre-17 (37 MB), jre-21 (45 MB), jre-25 (47 MB).
- `[S2]` Sindbad 10.7.0 arm64-v8a light APK, 73.7 MB, one ABI and no bundled JRE; arm64 offline APK is 184.4 MB with four runtimes (97.9 MB of the file), from the published assets.
- `[S2b]` The shipped 10.7.0 arm64 APK's pinned manifest gave one-time bytes-to-first-launch totals of Java 8 = 87.7 MB, Java 17 = 95.4 MB, Java 21 = 97.6 MB and Java 25 = 112.1 MB. Mojo's APK carries a Java 8 JRE (29.11 MB of tar.xz); for modern versions its runtime download size could not be measured because the paths are in `InternalRuntime`, absent from the public tree, and the probed paths returned 404.

### 3. Renderers

- `[M2]` `app_mojo/src/main/res/values/strings.xml:66-72` gives the selectable list and its declared bounds: "GL4ES (OpenGL ES 2) - 1.21.4 and lower", "LTW (OpenGL ES 3) - 1.17+ only", "Zink (Vulkan) - all versions", "Legacy Zink (Vulkan) - all versions, low performance", "Freedreno (KGSL) - all versions", "Mesa (DRM) - all versions", "Mesa (DRM, external) - all versions". Selection is a list preference (`LauncherPreferenceVideoFragment.java:75-79`).
- `[M3]` `game/renderer/def/Renderers.java:4-10` defines the ids: `opengles3_ltw`, `opengles2`, `vulkan_zink`, `freedreno_kgsl`, `mesa_desktop`, `mesa_desktop_ext`, `vulkan_legacyzink`. ANGLE is a separate provider toggle (`GLESRenderSpec.java:27`).
- `[T2]` Turtle `RendererCatalog.kt:40-78` (table above), with badge and shader support per renderer: MobileGlues RECOMMENDED with shaders; Kopper Zink STABLE with shaders; VirGL EXPERIMENTAL with shaders. `RendererPluginManager.kt:19-26` loads FCL-format renderer plugins, APK renderer plugins and local plugins, plus a separate driver plugin manager.
- `[F2]` FCL `RendererManager.kt:31-98` builds 5 built-in renderers with `maxMCver` / `displayMaxMCver` (GL4ES 1.21.4; VGPU 1.16.5; Zink 26.3-snapshot-3 / display 26.2; NGGL4ES 26.3-snapshot-3 / display 26.2; MobileGlues no bound because the SFPEW layer is always on for it). Plugin renderers are appended at line 111.
- `[Z2]` Zalith per-renderer bounds as listed above; `MobileGluesRenderer.kt:250` sets a 1.17 minimum only when the SFPEW layer is off (`MobileGluesVersionSupportTest.kt:40-46`), and has no maximum (`:49-53`).
- `[A2]` Amethyst `strings.xml:68-73`: Holy GL4ES (1.21.4 and below), Krypton Wrapper (all), Kopper Zink (all), Zink (all), SFPEW/MobileGlues (all), LTW (1.17+), each with a speed label (fast/mid/slow).
- `[P2]` Zalith 2+ has the same 7 renderer classes; only `PanfrostRenderer.kt:30` and `GL4ESRenderer.kt:30` declare `1.21.4`; the rest declare no bound.

### 4. Features

- `[M4]` Mojo justicia notes (2026-10-19): SDL3 with full gamepad support for controller mods, mrpack/CurseForge import (README roadmap marks it done), instance system, ANGLE support without AnglePlugin, LegacyZinkPlugin, VirGL for some Chromebooks, external Mesa, data migration, GTNH Mobile support.
- `[T5]` Turtle `launch/GraphicsTuning.kt:9-40`: "Pure decision logic for the automatic graphics picker" taking GPU name, total RAM, screen pixels, refresh rate, Vulkan presence, Minecraft version, a benchmark score from `feature/benchmark/GraphicsBenchmark`, thermal and power state. `GraphicsTuningTest` covers it on the JVM. No other launcher in this set has an automatic renderer/driver picker (searched each clone for auto-optimizer code, 2026-12-25).
- `[P6]` Zalith 2+ `ui/screens/content/settings/RendererBenchmarkOverlay.kt:57-108`: select renderers, run each for 15 seconds on a GLSurfaceView, then show a results table. It reports numbers to the user but stores no cross-device data.
- `[T7]` Turtle feature scan (2026-12-25): Shizuku in 22 source files, Discord in 58, music in 21, LAN in 17, recording in 37, screenshot in 42, Modrinth in 47, CurseForge in 32.
- `[F3]` FCL is HMCL-core based with built-in version data, modpack and mod management, and download-source selection; `RendererPlugin`/`DriverPlugin` give it a plugin renderer and driver ecosystem.
- `[Z6]` Zalith 2.9.3 notes: "Added support for the PanVK custom Vulkan driver plugin"; content manager backend rework.
- `[A4]` Amethyst: LWJGL3ify out of the box, SDL 3.4.12, physical mouse back/forward buttons.
- `[S-mem]` Zalith backup/restore with skins and capes, and Zalith 2+ skin/cape export and cape system, come from Instinct's December research, not re-verified today.

### 5. Low-RAM performance

No credible measured evidence exists for any launcher on 2026-12-25. What was checked and rejected:

- GitHub issue search per repo for "2GB", "3GB", "low end" returns only anecdotal bug reports (for example Mojo #750, "if you open inventory in 1.21.11 in 4gb ram phone some phones doesn't have this glitch", 2026-11-29), not measurements.
- Web search for launcher FPS comparisons returns YouTube videos and SEO pages (`zalithlauncherapk.net`, `apkcombo.com`), none of which publish a method, device or frame data.
- Turtle's README claims "Unmatched performance", which is marketing, not a measurement.
- Two launchers ship a benchmark of their own, and neither publishes results: Turtle's `GraphicsBenchmark` is a 1-2 second offscreen fill-rate probe used to pick settings `[T10]`; Zalith 2+'s `RendererBenchmarkOverlay` runs each renderer for 15 seconds and shows the user a comparison `[P6]`. Both are tools for the user's own device, not evidence about launchers.

So this axis cannot rank anyone, including Sindbad. The only measured number in the set is Sindbad's own: 2.32x faster mod fingerprinting on an itel A70 (`[S-mem]`, 2026-12-16), which is launch-path work, not frame rate.

### 6. UI and Arabic

- `[M7]` Mojo `values/strings.xml` 501 entries, `values-ar/strings.xml` 340 (67.9%).
- `[T8]` Turtle has no Compose dependency; `ui/miuix/` holds the MIUIX-derived theme and widgets (V4 notes: "Changed UI Style to MIUIX").
- `[T9]` Turtle `values-*` directories: es, ja, night, pt-rBR, ru, zh-rCN, zh-rTW. No `values-ar`.
- `[F6]` FCL uses viewBinding (`FCL/build.gradle`), classic XML layouts.
- `[F7]` FCL `values-*`: de, fa, in, ja, night, pt-rBR, ru, tr, uk, v31, vi, zh, zh-rHK, zh-rTW. No `values-ar`. It does ship Persian, so RTL layouts exist.
- `[Z7]` Zalith README states Jetpack Compose with Material Design 3; `ZalithLauncher/build.gradle.kts:13,304,420` confirm the Compose plugin, `compose = true` and the BOM.
- `[Z8]` Zalith `values/strings.xml` 1677 entries, `values-ar/strings.xml` 609 (36.3%); README points translators to Weblate.
- `[A6]` Amethyst uses Pojav-style preference fragments (`prefs/LauncherPreferenceMiscellaneousFragment.java`).
- `[A7]` Amethyst `values/strings.xml` 447 entries, `values-ar/strings.xml` 325 (72.7%); Crowdin badge in README.
- `[P4]` Zalith 2+ uses Compose (submodules `ColorPicker`, `LayerController`).
- `[P5]` Zalith 2+ `values/strings.xml` 1622 entries, `values-ar/strings.xml` 526 (32.4%).
- Sindbad: Arabic complete at 1633 strings, 1023 written by Instinct `[S-mem]`.

## The three axes where Sindbad is furthest behind

**1. Minecraft version support (biggest gap, and it may be smaller than we think).**
Mojo (26.4, observed launching), Zalith 2.9.3 (26.4, user playing it), FCL (26.4.1 installable, 26.4 launch fixed) and Amethyst (26.3 snapshots) all run versions Sindbad cannot. That is two minor versions of Minecraft that our users cannot install, which is the axis a user feels first. The actionable finding: Zalith 2.9.3, our own base, ships an SDL layer (`game/sdl/SdlBridge.kt`, `SdlTextSender.kt`, `DirectGamepad.kt`) and sets `SDL_OPENGL_LIBRARY` / `SDL_EGL_LIBRARY` in `GameLauncher.kt:482-533`, and its users run 26.4. So 26.3+ support is not an upstream limitation we inherited; it is something to check in our tree and port if missing. That is cheaper than the weeks previously estimated for writing an SDL3 layer from scratch.

**2. Size for what the user gets.**
Sindbad 10.7.0 light is 73.7 MB, an arm64-only APK with no Java runtime. Its one-time bytes through first launch are 87.7 MB for Java 8, 95.4 MB for Java 17, 97.6 MB for Java 21 and 112.1 MB for Java 25. Mojo's 92.0 MB APK is one file for all ABIs and includes Java 8; for 1.21.x and 26.x it downloads additional runtime files, but their size could not be measured, so no total is claimed. Sindbad's arm64 offline APK is 184.4 MB and bundles four runtimes (97.9 MB of the APK).

**3. Features a user would notice.**
Turtle ships an automatic graphics picker that chooses renderer and driver from the device profile and a local fill-rate probe (`GraphicsTuning.kt`, `GraphicsBenchmark.kt`), a renderer and driver plugin system, Shizuku, LAN hosting, Discord RPC, music and screen recording. FCL and Turtle both run FCL-format renderer plugins; Mojo and Amethyst ship SDL3 with working gamepad input for controller mods; Mojo and FCL import modpacks (mrpack/CurseForge); Zalith 2+ has a built-in renderer benchmark. Sindbad's own differentiators (Rust fingerprinting, Horizon engine, full Arabic) are real but none of them is a feature a new user compares on.

Fourth, close behind: renderer breadth. Mojo declares a per-renderer Minecraft version bound in the picker itself and ships a Legacy Zink for devices that cannot run current Zink; Turtle carries 9 renderers plus plugins. Sindbad inherits 7 from Zalith with no plugin ecosystem.

Where Sindbad leads: Arabic (100% against 67.9% at best from a rival, and zero at Turtle and FCL) and size against every fork that bundles four JREs.

## Unverified, and what it would take to settle it

| Item | Status | What would settle it |
|---|---|---|
| Turtle actually running 26.4 | Unverified. Catalog claim only; no issue, no release note | One user report or a maintainer statement |
| FCL running 26.4.1 to a playable world | Partly verified (launch to world select on a snapshot, Oct 17) | A 1.3.5.4 report of 26.4.1 in game |
| Amethyst and 26.4 | Unverified; the one report is a failure | A newer release or a user report; last release is 2026-07-31 |
| Zalith 2+ above 26.2 | Unverified | Its version list stops at 26.2 |
| Which Java major Amethyst bundles | Bundles one JRE component for four ABIs; the major version was not read out of the tarball | Extract `release` from `universal.tar.xz` |
| Low-RAM frame rates for anyone | No credible source exists | A published benchmark with device and method |
| Sindbad max runnable version above 26.3 | 26.3 proven on the CI emulator; 26.4 not yet | A 26.4 boot on the CI emulator `[S3]` |

## What our own tree says about the version gap (checked 2026-12-25)

The actionable finding above holds up when we compare our tree with the base we forked from, at
Zalith Launcher 2.9.3 (`ZalithLauncher/ZalithLauncher2`, tag 2.9.3):

- `game/sdl/SdlBridge.kt`: ours is theirs plus our own additions only (a diagnostics block and the
  `nativePushMouseMotion` / `nativePushMouseButton` externals). The rest is identical.
- `game/sdl/DirectGamepad.kt` and `SdlTextSender.kt`: byte-identical to 2.9.3.
- `game/launch/GameLauncher.kt`: the same `SDL_OPENGL_LIBRARY = renderer.getRendererLibrary()` and
  `SDL_EGL_LIBRARY` wiring, in the same order, including the SFPEW override.
- Per-renderer caps are identical to 2.9.3: Freedreno, Kopper Zink, NGGL4ES and VirGL declare
  `26.3-snapshot-3`; GL4ES and Panfrost declare `1.21.4`; MobileGlues declares no bound.

So the SDL layer is inherited and intact, and the ceiling that stops 26.4 is the renderer metadata
cap, not a missing backend. What we do not yet have is our own boot of 26.4: a user report from
another launcher is not evidence, and no cap moves until we see it boot ourselves.

Two facts that stay ours in this document: full Arabic (1633 strings, against 67.9% at best from a
rival and none at Turtle and FCL), and the fact that no credible low-RAM performance measurement
exists for any launcher. That axis is unranked until somebody produces one, and producing it
ourselves is a legitimate way to win it.

## Source tags

- `[M1]` https://github.com/MojoLauncher/MojoLauncher/releases/tag/justicia-h2 (asset 92,025,005 B), API read 2026-12-25.
- `[M2]` `app_mojo/src/main/res/values/strings.xml:66-72`; `[M3]` `app_mojo/src/main/java/git/artdeell/mojo/game/renderer/def/Renderers.java:4-10`; `app_mojo/src/main/java/git/artdeell/mojo/prefs/screens/LauncherPreferenceVideoFragment.java:75-79`; `game/renderer/impl/GLESRenderSpec.java:27`.
- `[M4]` Release notes for `justicia` (2026-10-19) and `justicia-h2` (2026-12-08); README introduction.
- `[M5]` https://github.com/MojoLauncher/MojoLauncher/issues/779 (2026-12-21).
- `[M6]` `app_mojo/build.gradle:285-302`.
- `[M7]` String counts from the clone, 2026-12-25.
- `[T1]` https://github.com/Endiq-jar/TurtleLauncher/releases/tag/Version4 (asset 253,076,044 B).
- `[T2]` `TurtleLauncher/src/main/java/com/endiq/turtlelauncher/renderer/RendererCatalog.kt:40-78`.
- `[T3]` `TurtleLauncher/src/main/assets/components/jre8/` (28 MB).
- `[T4]` `TurtleLauncher/src/main/java/com/endiq/turtlelauncher/setting/AllSettings.kt:155`.
- `[T5]` `TurtleLauncher/src/main/java/com/endiq/turtlelauncher/launch/GraphicsTuning.kt:9-40`; `[T10]` `TurtleLauncher/src/main/java/com/endiq/turtlelauncher/feature/benchmark/GraphicsBenchmark.kt:12-30` (offscreen EGL fill-rate probe, 1-2 s, feeds the picker).
- `[T6]` GitHub issue search, repo:Endiq-jar/TurtleLauncher, query 26.4, 2026-12-25.
- `[T7]` Keyword file-count scan of the clone, 2026-12-25.
- `[T8]` `ui/miuix/` package; no Compose dependency in `TurtleLauncher/build.gradle.kts`.
- `[T9]` `find ... -type d -name 'values-*'`, 2026-12-25.
- `[F1]` https://github.com/FCL-Team/FoldCraftLauncher/releases/tag/1.3.5.4 (arm64 asset 167,228,104 B).
- `[F2]` `FCL/src/main/java/com/mio/manager/RendererManager.kt:31-111`.
- `[F3]` `CHANGELOG.md` lines 19-35 (26.4/26.4.1 version data), 114-131 (JNA), 566-590 (26.3+ early-window deadlock).
- `[F4]` `FCL/src/main/jreAssets/app_runtime/java/` sizes.
- `[F5]` https://github.com/FCL-Team/FoldCraftLauncher/issues/1940, /2067, /2079.
- `[F6]` `FCL/build.gradle` viewBinding.
- `[F7]` `values-*` directory listing.
- `[Z1]` https://github.com/ZalithLauncher/ZalithLauncher2/releases/tag/2.9.3 (arm64 asset 183,785,364 B).
- `[Z2]` `game/renderer/renderers/{VirGL,NGGL4ES,KopperZink,Freedreno,GL4ES,Panfrost,MobileGlues}Renderer.kt` as cited; `assets/game/versions.txt`.
- `[Z3]` `ZalithLauncher/src/main/assets/runtimes/` sizes.
- `[Z4]` https://github.com/ZalithLauncher/ZalithLauncher2/issues/2472.
- `[Z5]` `game/sdl/SdlBridge.kt`, `SdlTextSender.kt`, `DirectGamepad.kt`; `game/launch/GameLauncher.kt:482-533`.
- `[Z6]` 2.9.3 release notes.
- `[Z7]` `README.md`; `ZalithLauncher/build.gradle.kts:13,304,420`.
- `[Z8]` String counts, 2026-12-25.
- `[A1]` https://github.com/AngelAuraMC/Amethyst-Android/releases/tag/1.1.7 (asset 156,535,672 B).
- `[A2]` `app_pojavlauncher/src/main/res/values/strings.xml:68-73`.
- `[A3]` `unzip -l Amethyst.apk` (downloaded 2026-12-25) filtered to `assets/components/jre/`.
- `[A4]` 1.1.7 release notes.
- `[A5]` https://github.com/AngelAuraMC/Amethyst-Android/issues/341, /368, /385.
- `[A6]` `prefs/LauncherPreferenceMiscellaneousFragment.java`.
- `[S3]` Our own CI: run 51718960481 (window id=2, "push motion window=2 pushed=1", "motion #1 x=111 y=77"), and the 26.4 boot test on feature/sdl-backend, 2026-12-25.
- `[A7]` String counts, 2026-12-25.
- `[P1]` https://github.com/Star1xr/ZalithLauncher2Plus/releases/tag/build-83 (arm64 asset 176,225,856 B).
- `[P2]` `game/renderer/renderers/*.kt` in the Zalith 2+ clone.
- `[P3]` / `[P3b]` `assets/game/versions.txt` tail; `assets/runtimes/` sizes.
- `[P4]` `ColorPicker` and `LayerController` submodule build files; `[P6]` `ui/screens/content/settings/RendererBenchmarkOverlay.kt:57-108`.
- `[P5]` String counts, 2026-12-25.
- `[S1]` Internal: Instinct's Sindbad code reading, 2026-12-23, recorded in the Sindbad launcher development workstream.
- `[S2]` Internal: Instinct's APK size diff, 2026-12-25 03:56.
- `[S-mem]` Internal memory from December research, not re-verified today.
