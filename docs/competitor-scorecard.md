# Competitor scorecard (working document, feature/surpass)

Sizes are the largest asset in each project's latest public release, read from the GitHub API on
24 Dec 2026. Our own figures are the 10.6.2 assets. Where a cell says "unverified" we have no
measurement or source, and it must not be used as a claim.

| Axis | Sindbad (us) | MojoLauncher | Turtle | Fold Craft Launcher | Zalith 2 | Amethyst |
|---|---|---|---|---|---|---|
| MC version support | 26.3 runs; 26.4 in flight (SDL backend) | 26.4 experimental (per Moza) | claims 26.4 | unverified | declares max 26.3-snapshot-3, displays 26.2 | unverified |
| Size, arm64 download | 112.8 MB, one ABI, no JRE in the APK | 92.0 MB, four ABIs, JRE included | 241 MB, ABI mix unverified | 159.5 MB (arm64) | 175.3 MB (arm64) | 149 MB, ABI mix unverified |
| Licence | GPL-3.0 (ours) | LGPL-3.0 | GPL-3.0 | GPL-3.0 | GPL-3.0 | LGPL-3.0 |
| Renderers / graphics paths | 7: GL4ES, NGGL4ES, MobileGlues, VirGL, Kopper-Zink, Freedreno, Panfrost; GLFW + SDL window paths | PlatformBackend abstraction (GLFW/SDL/AWT) + LTW | catalog copied from Zalith, claims 26.4 per renderer | unverified | same renderer set, no PlatformBackend | GLFW path, Amethyst engine |
| Features | mods, Modrinth/CurseForge/MultiMC packs, Forge/NeoForge/OptiFine installers, multi-account, controller, IME, control layouts, custom renderer plugins | unverified per feature | unverified per feature | broad (long-lived fork) | broad | unverified |
| Low-RAM performance (3 GB) | unmeasured | unmeasured | unmeasured | unmeasured | unmeasured | unmeasured |
| UI | Compose Material 3 | unverified | unverified | Compose | Compose | unverified |


## Size, measured the same way for everyone

Every number here is decimal MB and comes from the release asset itself, read out of the zip
central directory. Nothing is converted or estimated unless it says so.

| Project | Asset | Size | ABIs | JRE in the APK |
|---|---|---|---|---|
| MojoLauncher | MojoLauncher-release.apk | 92.0 MB | arm64, arm, x86, x86_64 | yes, 29.11 MB compressed |
| Sindbad (us) | SindbadLauncher-10.6.2-arm64-v8a-light.apk | 112.8 MB | arm64 | no, fetched on demand |
| Amethyst | Amethyst.apk | 149 MB | unverified | unverified |
| Fold Craft Launcher | FCL-release-1.3.5.4-arm64-v8a.apk | 159.5 MB | arm64 | unverified |
| Zalith Launcher 2 | ZalithLauncher-2.9.3-arm64-v8a.apk | 175.3 MB | arm64 | unverified |
| Turtle | TurtleLauncher-4.apk | 241 MB | unverified | unverified |

Two corrections to what this document said before. Mojo is not "no JVM bundled": their APK carries
a JRE for all four ABIs in `assets/components/jre/bin-{arm64,arm,x86,x86_64}.tar.xz` plus
`universal.tar.xz`, 29.11 MB compressed, and each tarball holds `libjvm.so` and `bin/java`. A check
that looks for `libjvm.so` or `assets/jre` at the top level misses it. And the earlier rows mixed
units: 87.8 was MiB while our 112.8 was decimal MB. In one unit the gap is 20.8 MB.

**We lose size against MojoLauncher, and by more than the old wording implied.** The fair line is
112.8 MB for one ABI with no JRE in the APK, against 92.0 MB for four ABIs with a JRE. Our single
ABI is 20.8 MB heavier than their whole four-ABI download.

Where our bytes go (arm64 light, compressed MB):

| Slice | MB | Note |
|---|---|---|
| `lib/arm64-v8a` | 71.26 | 63% of the APK; Mojo's whole arm64 lib dir is 16.12 MB |
| `assets/app_runtime` | 16.76 | LWJGL jars and arm64 natives |
| `assets/horizon` | 8.54 | engine data |
| `classes.dex` | 6.25 | |
| `resources.arsc` | 3.22 | |

The 55 MB gap in native libraries is two different things:

- 39.1 MB is the Rust engine we now ship and Mojo does not ship at all: 30.56 MB
  `libhorizon_android.so` plus 8.54 MB `assets/horizon/engine-data.zip`. That is 35% of our APK
  spent on a capability they do not have.
- About 35 MB is our GL/Vulkan translation stack (three OSMesa builds 13.88, terracotta 3.98,
  zink_dri 3.68, angle 2.34, ng_gl4es 2.28, SimpleFPEWrapper 2.07, mobileglues 2.05,
  vulkan_freedreno 1.98, spirv-cross 1.19, gl4es_114 0.97, shaderconv 0.57) against roughly 13 MB
  for Mojo's equivalent set (gallium_dri 5.15, shaderc 3.05, vulkan_freedreno 2.64,
  spirv-cross 1.22, gl4es_114 0.98). That is about 22 MB of stack difference.

Two candidate savings, and what the repo says about each:

- **The three OSMesa builds are not dead weight.** They are not three builds of one renderer: the
  repo wires each to its own renderer, `FreedrenoRenderer` to `libOSMesa_8.so`,
  `PanfrostRenderer` to `libOSMesa_2300d.so`, `VirGLRenderer` to `libOSMesa_2121.so`, and all three
  are user-selectable renderers in the catalog. Deleting one breaks that renderer. The real fix is
  on-demand download per renderer, which is a feature change, not a deletion, and it cannot be
  claimed as 9 MB until that download path exists. Do not delete any of the three.
- **`assets/app_runtime` cannot all move.** The light build does have an on-demand mechanism:
  `Components.onDemandInLight` with `BUNDLED_RUNTIMES`, which skips unpacking a component at
  install time and downloads it when first needed. But that flag only governs runtime unpacking;
  nothing excludes those assets from the APK, so they still ship. Of the two versions inside it,
  LWJGL 3.3.3 is the one marked on demand (9.33 MB raw) and LWJGL 3.4.3 is not (13.63 MB raw, of
  which 8.87 MB is `lwjgl-vulkan.jar`, which the 26.4 path needs). So the reachable saving is the
  3.3.3 half, roughly 7 MB compressed at the same ratio as the rest of the directory, not 16.76 MB,
  and a move to about 96 MB is not available from this directory.

What is still unverified: the JRE and ABI columns for Amethyst, FCL, Zalith and Turtle, and the
compressed saving from dropping LWJGL 3.3.3, which is an estimate until an APK is built that way.

## Where we already win

- Renderer breadth: seven renderers including the two Mesa gallium paths, matched only by Zalith.
- We do not win size. See the size section above: 112.8 MB for one ABI without a JRE against
  92.0 MB for four ABIs with one.
- Update cadence: we shipped three releases today (10.6.0, 10.6.1, 10.6.2) with CI-proven checks.

## Where we do not win yet

- Version support: 26.4 is the axis that decides the comparison, and it is in flight on the SDL track.
- Performance on a 3 GB device: nobody in this table has a number, and neither do we. That is what
  the Rust engine track exists to fix; until there is a measurement, this axis is a tie by default
  and must not be claimed either way.

## What it takes to win each axis

1. Version support: 26.4 boots on CI with the SDL backend, then renderer ceilings lifted one at a
   time as each renderer is proven with it.
2. Size: keep the light build as the default download and stop shipping the all-in-one as the
   headline asset.
3. Renderers: keep the seven, prove each one on 26.4 before lifting its declared maximum.
4. Performance: measure first (cold start, RSS, chunk build, frame pacing on the itel A70 profile),
   then take the wins the Rust engine track finds.
5. UI: no evidence yet that any competitor beats Compose M3 here; needs a side-by-side pass before
   we claim anything.
