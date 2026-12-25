# Sindbad automatic graphics picker

A per-launch decision about three settings: the renderer, the Vulkan driver, and the resolution scale. It runs before the game window opens, on every launch, and it only ever writes a field nobody has claimed.

The rules are TurtleLauncher's `GraphicsTuning` (checked line by line against their source on 25 Dec 2026), applied to our renderer set and with two changes listed at the bottom.

## Where it lives

- `game/graphics/GraphicsPolicy.kt` — the rules. Pure: a profile in, a recommendation out. No Android, no settings, no I/O, so the whole rule table is unit tested on the host JVM.
- `game/graphics/GraphicsPolicyLauncher.kt` — the adapter. Reads the device and the settings, calls the rules, writes the result.
- `game/launch/GameLaunchFlow.kt` — one call at the top of the environment check, before the renderer compatibility check.

## What it reads

- GPU family and name (`GpuIdentity`, already cached after one EGL probe).
- Total physical RAM, screen pixels, current refresh rate.
- Vulkan support, from the package manager feature flags (cheap, no native probe).
- Thermal status (API 29+ `currentThermalStatus`; below that, battery temperature at 38 °C, the same line `SessionSampler` uses).
- Power save mode.
- The renderers this build has, each with the answer to "is the target Minecraft version inside its range" — the same two bounds `checkRendererSupport` enforces at launch.
- The last finished session for this version, if it has one: `samples`, `fpsAvg`, `slowSeconds`, `chargingSamples`, `hotSamples` from the launch record.

## Renderer

The GPU family comes first; the first candidate that is installed and inside its version range wins. Anything else leaves the user's renderer alone.

| Family | Order |
| --- | --- |
| Adreno | Freedreno (Vulkan only) → MobileGlues → Kopper Zink |
| Mali | Kopper Zink (Vulkan only) → MobileGlues |
| PowerVR | MobileGlues → Kopper Zink |
| Xclipse | Kopper Zink (Vulkan only) → MobileGlues |
| Other / unknown | Kopper Zink → MobileGlues (Vulkan only); otherwise nothing |

VirGL and Panfrost are never picked: they are debug and reverse-engineering paths, not something to put a player on by default. A plugin renderer is never picked either, because it has no fixed id to put in a table.

## Driver

Built-in Turnip (`default turnip`) when Freedreno is chosen and Vulkan exists. Otherwise the driver is not touched. That is the same string as the setting's default, so in practice this field almost never changes.

## Resolution

Order matters:

1. Power save mode returns 60 % and nothing else is considered.
2. Tier: a stored benchmark score if one exists (under 150 low, under 600 mid, else high), otherwise RAM (under 3072 MB low, under 6144 MB mid, else high; no RAM reading is unknown).
3. Base: low 70 %, mid 85 %, high and unknown 100 %.
4. Screen: 10 points off above 3.7 MP, 5 points off above 2.1 MP.
5. Refresh: 5 points off at 120 Hz or more, and only below the high tier.
6. Severe thermal throttling caps the result at 70 %. Moderate throttling changes nothing.
7. Clamp to 60–100 %.

There is no benchmark in the launcher yet, so step 2 always uses RAM. The score path is implemented and tested so that a probe can be added without touching the rules.

## The session correction (ours, not Turtle's)

If the last finished session of this version was slow by the launcher's own definition (`SessionVerdict`: enough samples, average under 25 fps or a fifth of the time under 20 fps) and was not mostly spent charging or hot, the tier drops one step for the next launch of that version. High becomes mid, mid and unknown become low, low stays low. The next session replaces the evidence, so a good session restores the tier on the launch after it.

## Ownership

A field is only written when it is still at its default, still at the value the launcher itself last wrote, or still the launcher's own pick:

- The renderer counts as the launcher's when the setting was never written, or when it still matches what the first-run recommendation or this policy picked (`RendererAutoFallback.isAutoPicked`).
- The resolution also counts as the launcher's when the low-memory first-run profile wrote its 80 % on a device at or under 3584 MB.
- The driver counts as the launcher's when the setting was never written.

A field the person changed is never written again; the policy drops its own record of that field the first time it sees the change, so it does not come back later. A version that pins a renderer, driver or resolution in its own config skips that field entirely: per-version settings belong to the person.

Renderer, driver and resolution are judged separately, so pinning the driver does not block an automatic renderer.

An automatically picked renderer still goes through the existing 90-second crash fallback: if it dies without a game window, the launcher reverts to Krypton Wrapper and says so.

## Two deliberate differences from Turtle

1. **The result never exceeds the person's own resolution.** Turtle can raise a high-tier device to 100 %. Here the automatic value is capped by the value that was in place before the policy first wrote one, so the policy can only lower what the person chose. It does go back up to that value when the reason for a drop is gone (a launch in power save mode would otherwise leave the device at 60 % for good), but never above it.
2. **The tier is corrected by the last session, not by a probe.** Turtle's probe only runs when the person taps it in Settings, so most people never have a score. Our launch records already say whether the session felt slow, with no new measurement.

## Not done yet

- No benchmark probe, no stored score, and no UI: the decision is logged, not shown in Settings, and there is no one-tap revert. Turning the decision layer off (`decisionLayerEnabled`) turns this off with it.
- Only the global settings are written. A version's own renderer, driver and resolution override them and are never touched.
- Nothing here has been run on a device. The rule table is unit tested; the adapter's device readings are not.
