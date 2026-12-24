# Competitor scorecard (working document, feature/surpass)

Sizes are the largest asset in each project's latest public release, read from the GitHub API on
24 Dec 2026. Our own figures are the 10.6.2 assets. Where a cell says "unverified" we have no
measurement or source, and it must not be used as a claim.

| Axis | Sindbad (us) | MojoLauncher | Turtle | Fold Craft Launcher | Zalith 2 | Amethyst |
|---|---|---|---|---|---|---|
| MC version support | 26.3 runs; 26.4 in flight (SDL backend) | 26.4 experimental (per Moza) | claims 26.4 | unverified | declares max 26.3-snapshot-3, displays 26.2 | unverified |
| Size, largest asset | 407 MB (all/offline), 112 MB arm64 light | 87 MB | 241 MB | 300 MB | 350 MB | 160 MB |
| Licence | GPL-3.0 (ours) | LGPL-3.0 | GPL-3.0 | GPL-3.0 | GPL-3.0 | LGPL-3.0 |
| Renderers / graphics paths | 7: GL4ES, NGGL4ES, MobileGlues, VirGL, Kopper-Zink, Freedreno, Panfrost; GLFW + SDL window paths | PlatformBackend abstraction (GLFW/SDL/AWT) + LTW | catalog copied from Zalith, claims 26.4 per renderer | unverified | same renderer set, no PlatformBackend | GLFW path, Amethyst engine |
| Features | mods, Modrinth/CurseForge/MultiMC packs, Forge/NeoForge/OptiFine installers, multi-account, controller, IME, control layouts, custom renderer plugins | unverified per feature | unverified per feature | broad (long-lived fork) | broad | unverified |
| Low-RAM performance (3 GB) | unmeasured | unmeasured | unmeasured | unmeasured | unmeasured | unmeasured |
| UI | Compose Material 3 | unverified | unverified | Compose | Compose | unverified |

## Where we already win

- Size: our arm64 light APK (112 MB) is the smallest of the set; the all-in-one offline build is the
  largest, and that is a packaging choice, not a technical limit.
- Renderer breadth: seven renderers including the two Mesa gallium paths, matched only by Zalith.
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
